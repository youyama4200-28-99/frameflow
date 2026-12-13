package jp.local.smbvideo.data

import jp.local.smbvideo.domain.MediaGenre
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.smb.SmbCredentials
import jp.local.smbvideo.smb.SmbShare
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceGenreClassifierTest {
    private val share = SmbShare("fixture", "share")
    private val otherShare = SmbShare("fixture", "other")
    private val model = VideoGenreAnalyzer.SIGLIP.version

    @Test
    fun onlyUnclassifiedSourceVideosAreEligibleAndManualRulesTakePriority() = fixture { library, _ ->
        val pending = video("a")
        val named = video("b", path = "anime/b.mp4")
        val manual = video("c")
        val folder = video("d", path = "specified/d.mp4")
        val changesDuringInference = video("e", path = "new-rule/e.mp4")
        val empty = video("f").copy(sizeBytes = 0)
        val unrelated = video("x", source = otherShare)
        library.reconcile(share.uri, listOf(pending, named, manual, folder, changesDuringInference, empty))
        library.reconcile(otherShare.uri, listOf(unrelated))
        library.setGenres(manual.id, setOf(MediaGenre.OTHER))
        library.setFolderGenres(folder.id, setOf(MediaGenre.OTHER))

        assertEquals(listOf(pending.id, changesDuringInference.id), library.pendingGenreVideos(share.uri, model).map { it.id })
        library.setFolderGenres(changesDuringInference.id, setOf(MediaGenre.MUSIC))
        assertFalse(library.saveGenreInference(changesDuringInference, model, MediaGenre.SPORTS))
        assertFalse(library.saveGenreInference(manual, model, MediaGenre.SPORTS))
        assertTrue(library.saveGenreInference(pending, model, MediaGenre.SPORTS))
        assertEquals(setOf(MediaGenre.SPORTS), library.loadVideos().first { it.id == pending.id }.genres)
        library.setGenres(pending.id, setOf(MediaGenre.MUSIC))
        assertEquals(setOf(MediaGenre.MUSIC), library.loadVideos().first { it.id == pending.id }.genres)
        library.setGenres(pending.id, null)
        library.setFolderGenres(pending.id, setOf(MediaGenre.OTHER))
        assertEquals(setOf(MediaGenre.OTHER), library.loadVideos().first { it.id == pending.id }.genres)
        assertEquals(listOf(unrelated.id), library.pendingGenreVideos(otherShare.uri, model).map { it.id })
    }

    @Test
    fun decisionsExpireAfterFingerprintChangeAndAbstentionIsScopedToModel() = fixture { library, _ ->
        val classified = video("a")
        val undecided = video("b")
        library.reconcile(share.uri, listOf(classified, undecided))
        assertTrue(library.saveGenreInference(classified, model, MediaGenre.MUSIC))
        assertTrue(library.saveGenreInference(undecided, model, null))
        assertFalse(library.saveGenreInference(undecided, model, MediaGenre.MUSIC))
        assertTrue(library.pendingGenreVideos(share.uri, model).isEmpty())
        assertEquals(listOf("a", "b"), library.pendingGenreVideos(share.uri, "new-model").map { it.id })
        assertEquals(setOf(MediaGenre.OTHER), library.loadVideos().first { it.id == undecided.id }.genres)

        val changed = classified.copy(fingerprint = "new-file", sizeBytes = 200L)
        library.reconcile(share.uri, listOf(changed, undecided))
        assertEquals(setOf(MediaGenre.OTHER), library.loadVideos().first { it.id == changed.id }.genres)
        assertFalse(library.saveGenreInference(classified, model, MediaGenre.MUSIC))
        assertEquals(listOf("a"), library.pendingGenreVideos(share.uri, model).map { it.id })
        library.reconcile(share.uri, listOf(classified, undecided))
        assertEquals(setOf(MediaGenre.OTHER), library.loadVideos().first { it.id == classified.id }.genres)
    }

    @Test
    fun interruptedBatchResumesAfterPersistedDecisions() = fixture { library, path ->
        val first = video("a")
        val second = video("b")
        library.reconcile(share.uri, listOf(first, second))
        val enteredSecond = CompletableDeferred<Unit>()
        val firstPass = SourceGenreClassifier(library, vault, object : VideoGenreAnalyzer {
            override suspend fun analyze(video: VideoAsset, credentials: SmbCredentials?): VideoGenreAnalysis {
                if (video.id == second.id) {
                    enteredSecond.complete(Unit)
                    awaitCancellation()
                }
                return VideoGenreAnalysis(7, MediaGenre.LIVE_ACTION)
            }
        })
        val interrupted = launch { firstPass.classify(share.uri) }
        withTimeout(5_000) { enteredSecond.await() }
        interrupted.cancelAndJoin()

        val calls = mutableListOf<String>()
        val reopened = JdbcLibraryStore(path)
        val resumed = SourceGenreClassifier(reopened, vault, object : VideoGenreAnalyzer {
            override suspend fun analyze(video: VideoAsset, credentials: SmbCredentials?): VideoGenreAnalysis {
                calls += video.id
                return VideoGenreAnalysis(7, null)
            }
        })
        assertEquals(1, resumed.classify(share.uri).undecided)
        assertEquals(listOf(second.id), calls)
        assertEquals(0, resumed.classify(share.uri).total)
        assertEquals(setOf(MediaGenre.LIVE_ACTION), reopened.loadVideos().first { it.id == first.id }.genres)
    }

    @Test
    fun batchUsesActualModelAndKeepsTheOtherModelsAbstention() = fixture { library, path ->
        val clip = video("a")
        library.reconcile(share.uri, listOf(clip))
        assertTrue(library.saveGenreInference(clip, model, null))
        val tinyclip = VideoGenreAnalyzer.TINYCLIP
        val classifier = SourceGenreClassifier(library, vault, object : VideoGenreAnalyzer {
            override val model = tinyclip
            override suspend fun analyze(video: VideoAsset, credentials: SmbCredentials?) =
                VideoGenreAnalysis(7, MediaGenre.SPORTS)
        })
        assertEquals(1, classifier.classify(share.uri).classified)
        assertEquals(0, classifier.classify(share.uri).total)
        assertEquals(setOf(MediaGenre.OTHER), library.loadVideos().single().genres)
        assertEquals(setOf(MediaGenre.SPORTS), JdbcLibraryStore(path, genreModelVersion = tinyclip.version).loadVideos().single().genres)
        assertTrue(library.pendingGenreVideos(share.uri, model).isEmpty())
    }

    @Test
    fun tinyclipScoringUpgradeReopensDecisionsAndPreservesTagsAndThumbnail() = fixture { library, path ->
        val current = VideoGenreAnalyzer.TINYCLIP
        val previous = current.version.substringBeforeLast(':') + ":clip-softmax-v1"
        val suggested = video("a")
        val undecided = video("b")
        val manual = video("c")
        library.reconcile(share.uri, listOf(suggested, undecided, manual))
        assertTrue(library.saveGenreInference(suggested, previous, MediaGenre.GAMING))
        assertTrue(library.saveGenreInference(undecided, previous, null))
        library.setGenres(manual.id, setOf(MediaGenre.MUSIC))
        val thumbnail = java.io.File(path).resolveSibling("mpv-v2-${"a".repeat(64)}.jpg")
        thumbnail.writeBytes(byteArrayOf(1, 2, 3))
        library.saveThumbnail(suggested.id, suggested.fingerprint, thumbnail.path)

        val upgraded = JdbcLibraryStore(path, thumbnail.parentFile, current.version)
        val previousStore = JdbcLibraryStore(path, genreModelVersion = previous)
        assertEquals(setOf(MediaGenre.GAMING), previousStore.loadVideos().first { it.id == suggested.id }.genres)
        assertEquals(setOf(MediaGenre.OTHER), upgraded.loadVideos().first { it.id == suggested.id }.genres)
        assertEquals(listOf(suggested.id, undecided.id), upgraded.pendingGenreVideos(share.uri, current.version).map { it.id })

        val classifier = SourceGenreClassifier(upgraded, vault, object : VideoGenreAnalyzer {
            override val model = current
            override suspend fun analyze(video: VideoAsset, credentials: SmbCredentials?) = VideoGenreAnalysis(7, null)
        })
        assertEquals(2, classifier.classify(share.uri).undecided)
        assertEquals(0, classifier.classify(share.uri).total)
        val videos = upgraded.loadVideos().associateBy { it.id }
        assertEquals(setOf(MediaGenre.MUSIC), videos.getValue(manual.id).genres)
        assertEquals(thumbnail.path, videos.getValue(suggested.id).metadata.thumbnailPath)
        assertEquals(listOf<Byte>(1, 2, 3), thumbnail.readBytes().toList())
        assertEquals(setOf(MediaGenre.GAMING), previousStore.loadVideos().first { it.id == suggested.id }.genres)
    }

    @Test
    fun missingModelReportsSetupInsteadOfAnEmptyBatch() = fixture { library, _ ->
        val classifier = SourceGenreClassifier(library, vault, object : VideoGenreAnalyzer {
            override val model: VideoGenreModel? = null
            override suspend fun analyze(video: VideoAsset, credentials: SmbCredentials?): VideoGenreAnalysis =
                error("A missing runtime must not attempt inference.")
        })
        assertFailsWith<VideoGenreRuntimeMissingException> { classifier.classify(share.uri) }
    }

    @Test
    fun unreadableVideoLeavesLaterVideosAvailableAndOnlyTheFailureIsRetried() = fixture { library, _ ->
        val unreadable = video("a")
        val healthy = video("b")
        library.reconcile(share.uri, listOf(unreadable, healthy))
        val tinyclip = VideoGenreAnalyzer.TINYCLIP
        val calls = mutableListOf<String>()
        val classifier = SourceGenreClassifier(library, vault, object : VideoGenreAnalyzer {
            override val model = tinyclip
            override suspend fun analyze(video: VideoAsset, credentials: SmbCredentials?): VideoGenreAnalysis {
                calls += video.id
                if (video.id == unreadable.id) error("Not enough frames could be decoded.")
                return VideoGenreAnalysis(7, null)
            }
        })

        val first = classifier.classify(share.uri)
        assertEquals(1, first.failed)
        assertEquals(1, first.undecided)
        assertEquals(listOf(unreadable.id, healthy.id), calls)
        assertEquals(listOf(unreadable.id), library.pendingGenreVideos(share.uri, tinyclip.version).map { it.id })

        calls.clear()
        assertEquals(1, classifier.classify(share.uri).failed)
        assertEquals(listOf(unreadable.id), calls)
    }

    @Test
    fun optInAddsAContentGenreOnlyToNameClassifiedLiveActionAndKeepsAbstentions() = fixture { library, _ ->
        val supplement = video("a", "Real/a.mp4")
        val abstained = video("b", "Real/b.mp4")
        val specific = video("c", "Real/anime/c.mp4")
        val manual = video("d", "Real/d.mp4")
        val folder = video("e", "Real/chosen/e.mp4")
        val unrelated = video("x", "Real/x.mp4", otherShare)
        library.reconcile(share.uri, listOf(supplement, abstained, specific, manual, folder))
        library.reconcile(otherShare.uri, listOf(unrelated))
        library.setGenres(manual.id, setOf(MediaGenre.LIVE_ACTION))
        library.setFolderGenres(folder.id, setOf(MediaGenre.LIVE_ACTION))

        val calls = mutableListOf<String>()
        val classifier = SourceGenreClassifier(library, vault, object : VideoGenreAnalyzer {
            override suspend fun analyze(video: VideoAsset, credentials: SmbCredentials?): VideoGenreAnalysis {
                calls += video.id
                return VideoGenreAnalysis(7, if (video.id == supplement.id) MediaGenre.MUSIC else MediaGenre.LIVE_ACTION)
            }
        })
        assertEquals(0, classifier.classify(share.uri).total)
        assertFalse(library.saveGenreInference(supplement, model, MediaGenre.MUSIC))
        val result = classifier.classify(share.uri, includeLiveAction = true)
        assertEquals(1, result.classified)
        assertEquals(1, result.undecided)
        assertEquals(listOf(supplement.id, abstained.id), calls)
        assertEquals(0, classifier.classify(share.uri, includeLiveAction = true).total)
        val byId = library.loadVideos().associateBy { it.id }
        assertEquals(setOf(MediaGenre.LIVE_ACTION, MediaGenre.MUSIC), byId.getValue(supplement.id).genres)
        assertEquals(setOf(MediaGenre.LIVE_ACTION, MediaGenre.ANIMATION), byId.getValue(specific.id).genres)
        for (unchanged in listOf(abstained, manual, folder, unrelated)) {
            assertEquals(setOf(MediaGenre.LIVE_ACTION), byId.getValue(unchanged.id).genres)
        }
        library.setGenres(supplement.id, setOf(MediaGenre.SPORTS))
        assertEquals(setOf(MediaGenre.SPORTS), library.loadVideos().first { it.id == supplement.id }.genres)
    }

    @Test
    fun movingAnUnclassifiedVideoIntoLiveActionDoesNotReuseItsPriorInference() = fixture { library, _ ->
        val original = video("a")
        library.reconcile(share.uri, listOf(original))
        assertTrue(library.saveGenreInference(original, model, MediaGenre.MUSIC))
        val moved = video("moved", "Real/a.mp4").copy(id = original.id, fingerprint = original.fingerprint)
        library.reconcile(share.uri, listOf(moved))
        assertEquals(setOf(MediaGenre.LIVE_ACTION), library.loadVideos().single().genres)
        assertFalse(library.saveGenreInference(original, model, MediaGenre.TRAVEL, includeLiveAction = true))
        assertEquals(listOf(moved.id), library.pendingGenreVideos(share.uri, model, includeLiveAction = true).map { it.id })
        assertTrue(library.saveGenreInference(moved, model, MediaGenre.TRAVEL, includeLiveAction = true))
        assertEquals(setOf(MediaGenre.LIVE_ACTION, MediaGenre.TRAVEL), library.loadVideos().single().genres)
        library.reconcile(share.uri, listOf(original))
        assertEquals(setOf(MediaGenre.MUSIC), library.loadVideos().single().genres)
    }

    private fun video(id: String, path: String = "$id.mp4", source: SmbShare = share) =
        VideoAsset(id, id, source.uri + path, path, sourceId = source.uri, sizeBytes = 100)

    private fun fixture(block: suspend kotlinx.coroutines.CoroutineScope.(JdbcLibraryStore, String) -> Unit) =
        runBlocking {
            val root = Files.createTempDirectory("frameflow-genre-batch-test").toFile()
            val path = root.resolve("library.db").absolutePath
            try {
                val library = JdbcLibraryStore(path)
                library.saveSource(ScanSource(share))
                library.saveSource(ScanSource(otherShare))
                block(library, path)
            } finally { root.deleteRecursively() }
        }

    private val vault = object : CredentialVault {
        override suspend fun save(sourceId: String, credentials: SmbCredentials) = Unit
        override suspend fun load(sourceId: String) = SmbCredentials("fixture", "fixture")
        override suspend fun delete(sourceId: String) = Unit
    }
}
