package jp.local.smbvideo.data

import jp.local.smbvideo.domain.*
import jp.local.smbvideo.smb.*
import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.*

class MigrationAndScanTest {
    private val share = SmbShare("nas", "videos", "日本語 folder")
    private val video = VideoAsset("one", "One", share.uri + "one.mp4", "one.mp4", sourceId = share.uri,
        fingerprint = "size-time", sizeBytes = 100, modifiedAtEpochMs = 1)

    private fun fixture(block: suspend (JdbcLibraryStore, String) -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("frameflow-migration-test")
        val path = directory.resolve("library.db").toString()
        try { block(JdbcLibraryStore(path), path) } finally { directory.toFile().deleteRecursively() }
    }
    private fun sql(path: String, block: (java.sql.Statement) -> Unit) {
        DriverManager.getConnection("jdbc:sqlite:$path").use { db -> db.createStatement().use(block) }
    }

    @Test fun upgradesUnversionedLibraryAndPreservesUserData() = fixture { store, path ->
        store.reconcile(share.uri, listOf(video))
        store.setFavorite(video.id, true)
        store.saveProgress(PlaybackProgress(video.id, 10, 100, false, 123))
        val playlist = store.createPlaylist("Keep")
        store.addToPlaylist(playlist.id, video.id)
        // 0.2.0's schema: no user_version, missing column or scan_sources table.
        sql(path) { it.execute("DROP TABLE scan_sources"); it.execute("ALTER TABLE videos DROP COLUMN missing"); it.execute("PRAGMA user_version=0") }
        val upgraded = JdbcLibraryStore(path)
        assertTrue(upgraded.loadVideos().single().favorite)
        assertEquals(10L, upgraded.loadProgress(video.id)?.positionMs)
        assertEquals(listOf(video.id), upgraded.loadPlaylists().single().videoIds)
        assertEquals(share, upgraded.loadSources().single().share)
        JdbcLibraryStore(path) // Idempotent second open.
        sql(path) { s -> s.executeQuery("PRAGMA user_version").use { it.next(); assertEquals(7, it.getInt(1)) } }
    }

    @Test fun upgradesSchemaFiveWithBackupAndPreservesManualGenres() = fixture { store, path ->
        store.saveSource(ScanSource(share))
        store.reconcile(share.uri, listOf(video))
        store.setGenres(video.id, setOf(MediaGenre.EDUCATION))
        store.setFavorite(video.id, true)
        store.saveProgress(PlaybackProgress(video.id, 15, 100, false, 123))
        sql(path) {
            it.execute("DROP TRIGGER invalidate_video_genre")
            it.execute("DROP TABLE genre_inferences")
            it.execute("PRAGMA user_version=5")
        }
        val upgraded = JdbcLibraryStore(path)
        assertEquals(setOf(MediaGenre.EDUCATION), upgraded.loadVideos().single().genres)
        assertTrue(upgraded.loadVideos().single().favorite)
        assertEquals(15L, upgraded.loadProgress(video.id)?.positionMs)
        assertTrue(upgraded.pendingGenreVideos(share.uri, VideoGenreAnalyzer.SIGLIP.version).isEmpty())
        sql(path) { s -> s.executeQuery("PRAGMA user_version").use { it.next(); assertEquals(7, it.getInt(1)) } }
        val backup = File(path).parentFile.listFiles().orEmpty().single { it.name.startsWith("library.db.before-v7-") }
        sql(backup.absolutePath) { s -> s.executeQuery("PRAGMA user_version").use { it.next(); assertEquals(5, it.getInt(1)) } }
        JdbcLibraryStore(path)
        assertEquals(1, File(path).parentFile.listFiles().orEmpty().count { it.name.startsWith("library.db.before-v7-") })
    }

    @Test fun upgradesSchemaSixWithoutDiscardingDecisionsOrManualOverrides() = fixture { store, path ->
        val abstained = video.copy(id = "abstained", title = "Abstained", uri = share.uri + "abstained.mp4",
            path = "abstained.mp4", fingerprint = "other-file")
        val overridden = video.copy(id = "manual", title = "Manual", uri = share.uri + "manual.mp4",
            path = "manual.mp4", fingerprint = "manual-file")
        val siglip = VideoGenreAnalyzer.SIGLIP.version
        val tinyclip = VideoGenreAnalyzer.TINYCLIP.version
        store.saveSource(ScanSource(share))
        store.reconcile(share.uri, listOf(video, abstained, overridden))
        store.setGenres(overridden.id, setOf(MediaGenre.FAMILY))
        sql(path) { s ->
            s.execute("DROP TRIGGER invalidate_video_genre")
            s.execute("DROP TABLE genre_inferences")
            s.execute(
                """CREATE TABLE genre_inferences (
                    video_id TEXT PRIMARY KEY REFERENCES videos(id) ON DELETE CASCADE ON UPDATE CASCADE,
                    fingerprint TEXT NOT NULL, model_version TEXT NOT NULL, genre TEXT
                )""".trimIndent(),
            )
            s.execute("INSERT INTO genre_inferences VALUES ('one','size-time','$siglip','ANIMATION')")
            s.execute("INSERT INTO genre_inferences VALUES ('abstained','other-file','$siglip',NULL)")
            s.execute("PRAGMA user_version=6")
        }
        val tinyclipStore = JdbcLibraryStore(path, genreModelVersion = tinyclip)
        assertEquals(setOf(MediaGenre.FAMILY), tinyclipStore.loadVideos().first { it.id == overridden.id }.genres)
        assertEquals(setOf(MediaGenre.OTHER), tinyclipStore.loadVideos().first { it.id == video.id }.genres)
        assertEquals(setOf(video.id, abstained.id), tinyclipStore.pendingGenreVideos(share.uri, tinyclip).map { it.id }.toSet())
        assertTrue(tinyclipStore.pendingGenreVideos(share.uri, siglip).isEmpty())
        assertTrue(tinyclipStore.saveGenreInference(video, tinyclip, MediaGenre.SPORTS))
        assertTrue(tinyclipStore.saveGenreInference(abstained, tinyclip, MediaGenre.MUSIC))
        assertEquals(setOf(MediaGenre.SPORTS), tinyclipStore.loadVideos().first { it.id == video.id }.genres)

        val siglipStore = JdbcLibraryStore(path, genreModelVersion = siglip)
        assertEquals(setOf(MediaGenre.ANIMATION), siglipStore.loadVideos().first { it.id == video.id }.genres)
        assertEquals(setOf(MediaGenre.OTHER), siglipStore.loadVideos().first { it.id == abstained.id }.genres)
        assertEquals(setOf(MediaGenre.FAMILY), siglipStore.loadVideos().first { it.id == overridden.id }.genres)
        assertTrue(siglipStore.pendingGenreVideos(share.uri, tinyclip).isEmpty())
        val backup = File(path).parentFile.listFiles().orEmpty().single { it.name.startsWith("library.db.before-v7-") }
        sql(backup.absolutePath) { s -> s.executeQuery("PRAGMA user_version").use { it.next(); assertEquals(6, it.getInt(1)) } }
        sql(path) { s -> s.executeQuery("PRAGMA user_version").use { it.next(); assertEquals(7, it.getInt(1)) } }
    }

    @Test fun adoptingScopedIdsPreservesProgressWhenFoldersOverlap() = fixture { store, _ ->
        val parent = share.copy(folder = "")
        store.saveSource(ScanSource(parent))
        store.saveSource(ScanSource(share))
        store.reconcile(parent.uri, listOf(video))
        store.saveProgress(PlaybackProgress(video.id, 42, 100, false, 123))
        val rescanned = video.copy(id = "scoped-parent", fingerprint = "changed", sizeBytes = 350)
        assertEquals(SyncReport(0, 1, 0, 1), store.reconcile(parent.uri, listOf(rescanned)))
        val nested = rescanned.copy(id = "scoped-child")
        assertEquals(1, store.reconcile(share.uri, listOf(nested)).added)
        assertEquals(2, store.loadVideos().size)
        assertEquals(1, store.removeSource(share.uri))
        assertEquals(video.id, store.loadVideos().single().id)
        assertEquals(42L, store.loadProgress(video.id)?.positionMs)
    }

    @Test fun newFileAtOldPathCannotTakeRenamedFilesHistory() = fixture { store, _ ->
        store.reconcile(share.uri, listOf(video))
        store.saveProgress(PlaybackProgress(video.id, 45, 100, false, 123))
        val renamed = video.copy(id = "new-path-hash", uri = share.uri + "renamed.mp4")
        store.reconcile(share.uri, listOf(renamed))
        val replacement = video.copy(fingerprint = "different-file", sizeBytes = 200)
        val listing = listOf(replacement, renamed)
        assertEquals(SyncReport(1, 0, 0, 2), store.reconcile(share.uri, listing))
        val rows = store.loadVideos().associateBy { it.uri }
        assertEquals(video.id, rows.getValue(renamed.uri).id)
        assertNull(store.loadProgress(rows.getValue(replacement.uri).id))
        assertEquals(45L, store.loadProgress(video.id)?.positionMs)
        assertEquals(SyncReport(0, 0, 0, 2), store.reconcile(share.uri, listing.reversed()))
    }

    @Test fun sameScanRenameAndReplacementKeepBookmarksWithTheRenamedFile() = fixture { store, path ->
        store.reconcile(share.uri, listOf(video))
        store.saveProgress(PlaybackProgress(video.id, 45, 100, false, 123))
        val candidate = HighlightSegment(20, 50, "映像解析の候補 1")
        assertTrue(store.saveAnalyzedHighlights(video.id, video.fingerprint, listOf(candidate)))

        val renamed = video.copy(id = "new-path-hash", path = "renamed.mp4", uri = share.uri + "renamed.mp4")
        val replacement = video.copy(fingerprint = "different-file", sizeBytes = 200)
        val listing = listOf(replacement, renamed)
        assertEquals(SyncReport(1, 1, 0, 2), store.reconcile(share.uri, listing))
        val rows = store.loadVideos().associateBy { it.uri }
        val newOccupant = rows.getValue(replacement.uri)
        val moved = rows.getValue(renamed.uri)
        assertEquals(video.id, moved.id)
        assertEquals(listOf(candidate), moved.analyzedHighlights)
        assertEquals(45L, store.loadProgress(moved.id)?.positionMs)
        assertNotEquals(moved.id, newOccupant.id)
        assertTrue(newOccupant.analyzedHighlights.isEmpty())
        assertNull(store.loadProgress(newOccupant.id))

        val reopened = JdbcLibraryStore(path)
        assertEquals(SyncReport(0, 0, 0, 2), reopened.reconcile(share.uri, listing.reversed()))
        assertEquals(rows, reopened.loadVideos().associateBy { it.uri })
    }

    @Test fun swappedPathsKeepBothIdentitiesAndProgressAcrossRescans() = fixture { store, _ ->
        val other = video.copy(id = "two", path = "two.mp4", uri = share.uri + "two.mp4",
            fingerprint = "other-file", sizeBytes = 200)
        store.reconcile(share.uri, listOf(video, other))
        store.saveProgress(PlaybackProgress(video.id, 10, 100, false, 100))
        store.saveProgress(PlaybackProgress(other.id, 75, 100, false, 200))
        val swapped = listOf(
            video.copy(id = other.id, path = other.path, uri = other.uri),
            other.copy(id = video.id, path = video.path, uri = video.uri),
        )
        assertEquals(SyncReport(0, 2, 0, 2), store.reconcile(share.uri, swapped))
        val rows = store.loadVideos().associateBy { it.uri }
        assertEquals(video.id, rows.getValue(other.uri).id)
        assertEquals(10L, store.loadProgress(rows.getValue(other.uri).id)?.positionMs)
        assertEquals(other.id, rows.getValue(video.uri).id)
        assertEquals(75L, store.loadProgress(rows.getValue(video.uri).id)?.positionMs)
        assertEquals(SyncReport(0, 0, 0, 2), store.reconcile(share.uri, swapped.reversed()))
    }

    @Test fun refusesFutureSchemaWithoutChangingIt() = fixture { store, path ->
        store.reconcile(share.uri, listOf(video))
        sql(path) { it.execute("PRAGMA user_version=999") }
        assertFailsWith<IllegalStateException> { JdbcLibraryStore(path) }
        sql(path) { s -> s.executeQuery("PRAGMA user_version").use { it.next(); assertEquals(999, it.getInt(1)) } }
        assertEquals(video.id, store.loadVideos().single().id)
    }

    @Test fun failedMigrationRollsBackSchemaAndVersion() = fixture { _, path ->
        // Force migration 2 to fail after ALTER TABLE succeeds.
        sql(path) { it.execute("ALTER TABLE videos DROP COLUMN missing"); it.execute("PRAGMA user_version=1") }
        assertFailsWith<java.sql.SQLException> { JdbcLibraryStore(path) }
        sql(path) { s ->
            s.executeQuery("PRAGMA user_version").use { it.next(); assertEquals(1, it.getInt(1)) }
            s.executeQuery("PRAGMA table_info(videos)").use { r -> while (r.next()) assertNotEquals("missing", r.getString("name")) }
        }
    }

    @Test fun unchangedScanDoesNotRewriteAndMissingVideoRetainsHistory() = fixture { store, _ ->
        store.reconcile(share.uri, listOf(video))
        store.setFavorite(video.id, true)
        store.saveProgress(PlaybackProgress(video.id, 20, 100, false, 123))
        val playlist = store.createPlaylist("Keep")
        store.addToPlaylist(playlist.id, video.id)
        assertEquals(SyncReport(0, 0, 0, 1), store.reconcile(share.uri, listOf(video)))
        assertEquals(1, store.reconcile(share.uri, emptyList()).removed)
        assertTrue(store.loadVideos().isEmpty())
        assertEquals(20L, store.loadProgress(video.id)?.positionMs)
        assertEquals(listOf(video.id), store.loadPlaylists().single().videoIds)
        assertEquals(0, store.reconcile(share.uri, emptyList()).removed)
        store.reconcile(share.uri, listOf(video))
        assertTrue(store.loadVideos().single().favorite)
    }

    @Test fun ambiguousFingerprintNeverMergesTwoFiles() = fixture { store, _ ->
        store.reconcile(share.uri, listOf(video))
        store.saveProgress(PlaybackProgress(video.id, 45, 100, false, 123))
        assertTrue(store.saveAnalyzedHighlights(video.id, video.fingerprint, listOf(HighlightSegment(20, 50, "old"))))
        val a = video.copy(id = "a", uri = share.uri + "a.mp4")
        val b = video.copy(id = "b", uri = share.uri + "b.mp4")
        assertEquals(2, store.reconcile(share.uri, listOf(a, b)).added)
        val copies = store.loadVideos()
        assertEquals(setOf("a", "b"), copies.map { it.id }.toSet())
        for (copy in copies) {
            assertNull(store.loadProgress(copy.id))
            assertTrue(copy.analyzedHighlights.isEmpty())
        }
        assertEquals(45L, store.loadProgress(video.id)?.positionMs)
    }

    @Test fun changedFileInvalidatesMetadata() = fixture { store, _ ->
        store.reconcile(share.uri, listOf(video))
        store.updateMetadata(video.id, 999, MediaTechnicalMetadata(width = 320, thumbnailPath = "old.jpg"))
        assertEquals(1, store.reconcile(share.uri, listOf(video.copy(fingerprint = "new", sizeBytes = 200))).updated)
        val changed = store.loadVideos().single()
        assertNull(changed.durationMs)
        assertNull(changed.metadata.thumbnailPath)
    }

    private class Vault : CredentialVault {
        val entries = mutableMapOf<String, SmbCredentials>()
        override suspend fun save(sourceId: String, credentials: SmbCredentials) { entries[sourceId] = credentials }
        override suspend fun load(sourceId: String) = entries[sourceId]
        override suspend fun delete(sourceId: String) { entries.remove(sourceId) }
    }

    @Test fun editAndRescanRegisteredNasInIsolatedLibrary() = fixture { store, _ ->
        val address = System.getenv("FRAMEFLOW_TEST_NAS_SOURCE")
        org.junit.Assume.assumeTrue("Opt-in registered NAS acceptance", !address.isNullOrBlank())
        val uri = java.net.URI(requireNotNull(address))
        require(uri.scheme == "smb" && uri.userInfo == null)
        val path = uri.path.trim('/').split('/', limit = 2)
        val target = SmbShare(uri.host, path.first(), path.getOrElse(1) { "" })
        val credentials = requireNotNull(jp.local.smbvideo.platform.WindowsCredentialVault().load(target.uri)) {
            "No saved credential for the selected connection"
        }
        // All edits and deletions below are in the fixture's local database and memory-only vault.
        val scanner = DifferentialScanner(store, Vault())
        store.saveSource(ScanSource(share))
        store.reconcile(share.uri, listOf(video))
        store.saveProgress(PlaybackProgress(video.id, 42, 100, false, 123))
        val first = scanner.editSource(share.uri, target, credentials)
        assertTrue(first.total > 0)
        assertEquals(first.total, first.added)
        assertFalse(store.loadSources().single { it.share == share }.autoScan)
        val edited = scanner.editSource(target.uri, target, credentials)
        assertEquals(SyncReport(0, 0, 0, first.total), edited)
        assertEquals(first.total, scanner.forgetSource(target.uri))
        assertEquals(video.id, store.loadVideos().single().id)
        assertEquals(42L, store.loadProgress(video.id)?.positionMs)
        println("NAS_CONNECTION_ACCEPTANCE videos=${first.total} unchanged=${edited.total} retainedHistory=1")
    }
    private class Gateway(val scanBlock: suspend () -> List<VideoAsset>) : RemoteMediaGateway {
        override suspend fun scan(share: SmbShare, credentials: SmbCredentials, maxDepth: Int, onProgress: (ScanProgress) -> Unit) = scanBlock()
    }

    @Test fun failedAndCancelledScansNeverReconcilePartialResults() = fixture { store, _ ->
        store.saveSource(ScanSource(share))
        store.reconcile(share.uri, listOf(video))
        val vault = Vault()
        val credentials = SmbCredentials("user", "secret")
        val failure = DifferentialScanner(store, vault, Gateway { throw SmbAccessException(SmbErrorCode.NETWORK, "NASへ接続できません") })
        assertFailsWith<SmbAccessException> { failure.scan(share, credentials) }
        assertEquals(video.id, store.loadVideos().single().id)
        assertNotNull(store.loadSources().single().lastError)
        val cancel = DifferentialScanner(store, vault, Gateway { throw CancellationException() })
        assertFailsWith<CancellationException> { cancel.scan(share, credentials) }
        assertEquals(video.id, store.loadVideos().single().id)
        val timeout = DifferentialScanner(store, vault, Gateway { delay(500); emptyList() }, timeoutMs = 10)
        assertFailsWith<SmbAccessException> { timeout.scan(share, credentials) }
        assertEquals(video.id, store.loadVideos().single().id)
    }

    @Test fun newFailedOrCancelledConnectionIsNotSavedForAutomaticRetry() = fixture { store, _ ->
        val vault = Vault()
        val credentials = SmbCredentials("user", "not-saved")
        val failed = DifferentialScanner(store, vault, Gateway { throw SmbAccessException(SmbErrorCode.NOT_FOUND, "共有が見つかりません") })
        assertFailsWith<SmbAccessException> { failed.scan(share, credentials) }
        val cancelled = DifferentialScanner(store, vault, Gateway { throw CancellationException() })
        assertFailsWith<CancellationException> { cancelled.scan(share, credentials) }
        val timedOut = DifferentialScanner(store, vault, Gateway { delay(500); emptyList() }, timeoutMs = 10)
        assertFailsWith<SmbAccessException> { timedOut.scan(share, credentials) }
        assertTrue(store.loadSources().isEmpty())
        assertTrue(vault.entries.isEmpty())
        assertTrue(store.loadVideos().isEmpty())
    }

    @Test fun failedReconnectionPreservesWorkingCredentialsAndScanPreference() = fixture { store, _ ->
        val vault = Vault()
        val working = SmbCredentials("user", "working")
        DifferentialScanner(store, vault, Gateway { listOf(video) }, now = { 123L }).scan(share, working)
        store.setAutoScan(false)
        val failed = DifferentialScanner(store, vault, Gateway { throw SmbAccessException(SmbErrorCode.AUTHENTICATION, "認証に失敗しました") })
        assertFailsWith<SmbAccessException> { failed.scan(share, SmbCredentials("user", "mistyped")) }
        assertEquals(working, vault.load(share.uri))
        assertFalse(store.isAutoScanEnabled())
        assertTrue(store.loadSources().single().autoScan)
        assertEquals(123L, store.loadSources().single().lastSuccessMs)
        assertNotNull(store.loadSources().single().lastError)
        assertEquals(video.id, store.loadVideos().single().id)
    }

    @Test fun manualRefreshOnlyScansTheChosenSourceWithSavedCredentials() = fixture { store, _ ->
        val other = share.copy(folder = "other")
        val saved = SmbCredentials("user", "fixture")
        val vault = Vault()
        val calls = mutableListOf<String>()
        store.saveSource(ScanSource(share, autoScan = false))
        store.saveSource(ScanSource(other))
        store.setAutoScan(false)
        vault.save(share.uri, saved)
        val gateway = object : RemoteMediaGateway {
            override suspend fun scan(share: SmbShare, credentials: SmbCredentials, maxDepth: Int,
                onProgress: (ScanProgress) -> Unit): List<VideoAsset> {
                calls += share.uri
                assertEquals(saved, credentials)
                return listOf(video)
            }
        }
        val scanner = DifferentialScanner(store, vault, gateway)
        assertEquals(1, scanner.refresh(share.uri).added)
        assertFalse(store.loadSources().single { it.share == share }.autoScan)
        assertFailsWith<SmbAccessException> { scanner.refresh(other.uri) }
        assertFailsWith<IllegalStateException> { scanner.refresh("missing") }
        assertEquals(listOf(share.uri), calls)
        assertEquals(video.id, store.loadVideos().single().id)
        assertEquals(mapOf(share.uri to saved), vault.entries)
    }

    @Test fun scheduledScansRespectIntervalAndDisableSetting() = fixture { store, _ ->
        var time = 1_000L
        var calls = 0
        val scanner = DifferentialScanner(store, Vault(), Gateway { calls++; listOf(video) }, now = { time })
        scanner.scan(share, SmbCredentials("u", "p"))
        scanner.scanDue()
        assertEquals(1, calls)
        time += 3_600_000
        scanner.scanDue()
        assertEquals(2, calls)
        store.setAutoScan(false)
        time += 3_600_000
        scanner.scanDue()
        assertEquals(2, calls)
        assertNull(store.loadSources().single().lastError)
    }

    @Test fun scheduledRetryRecoversOnlyTheFailedConnectionAndKeepsHistory() = fixture { store, _ ->
        val secondShare = share.copy(folder = "other")
        val secondVideo = video.copy(id = "two", uri = secondShare.uri + video.path, sourceId = secondShare.uri)
        val added = secondVideo.copy(id = "new", uri = secondShare.uri + "new.mp4", path = "new.mp4")
        val recovered = video.copy(id = "recovered", uri = share.uri + "recovered.mp4", path = "recovered.mp4")
        val credentials = SmbCredentials("fixture", "fixture-only")
        val calls = mutableListOf<String>()
        var clock = 1_000L
        var firstError: SmbErrorCode? = null
        var newFilesAvailable = false
        val gateway = object : RemoteMediaGateway {
            override suspend fun scan(share: SmbShare, credentials: SmbCredentials, maxDepth: Int,
                onProgress: (ScanProgress) -> Unit): List<VideoAsset> {
                calls += share.uri
                if (share == secondShare) return if (newFilesAvailable) listOf(secondVideo, added) else listOf(secondVideo)
                firstError?.let { throw SmbAccessException(it, "fixture failure") }
                return if (newFilesAvailable) listOf(video, recovered) else listOf(video)
            }
        }
        val vault = Vault()
        val scanner = DifferentialScanner(store, vault, gateway, now = { clock })
        scanner.scan(share, credentials)
        scanner.scan(secondShare, credentials)
        store.saveProgress(PlaybackProgress(video.id, 42, 100, false, clock))

        val firstSuccessfulScan = clock
        clock += 3_600_000
        firstError = SmbErrorCode.NETWORK
        newFilesAvailable = true
        calls.clear()
        assertTrue(scanner.scanDue())
        assertEquals(listOf(share.uri, secondShare.uri).sorted(), calls.sorted())
        val firstPass = store.loadSources().associateBy { it.share }
        assertEquals(firstSuccessfulScan, firstPass.getValue(share).lastSuccessMs)
        assertNotNull(firstPass.getValue(share).lastError)
        assertEquals(clock, firstPass.getValue(secondShare).lastSuccessMs)
        assertNull(firstPass.getValue(secondShare).lastError)
        assertEquals(setOf(video.id, secondVideo.id, added.id), store.loadVideos().map { it.id }.toSet())
        assertEquals(42L, store.loadProgress(video.id)?.positionMs)

        firstError = null
        calls.clear()
        assertFalse(scanner.scanDue())
        assertEquals(listOf(share.uri), calls)
        val renewed = store.loadSources().single { it.share == share }
        assertEquals(clock, renewed.lastSuccessMs)
        assertNull(renewed.lastError)
        assertEquals(setOf(video.id, secondVideo.id, added.id, recovered.id), store.loadVideos().map { it.id }.toSet())
        assertEquals(42L, store.loadProgress(video.id)?.positionMs)
        assertEquals(credentials, vault.load(share.uri))

        clock += 3_600_000
        firstError = SmbErrorCode.PERMISSION
        assertFalse(scanner.scanDue())
        assertNotNull(store.loadSources().single { it.share == share }.lastError)
        assertEquals(42L, store.loadProgress(video.id)?.positionMs)
    }

    @Test fun offlineShareReopensAfterTimeoutAndPermissionDenialWithoutLosingProgress() = fixture { store, path ->
        val vault = Vault()
        val credentials = SmbCredentials("fixture", "fixture-only")
        val bookmark = PlaybackProgress(video.id, 42_000, 120_000, false, 1_000)
        var clock = 1_000L
        DifferentialScanner(store, vault, Gateway { listOf(video) }, now = { clock }).scan(share, credentials)
        store.saveProgress(bookmark)
        clock += 3_600_000

        val offline = DifferentialScanner(store, vault, Gateway { awaitCancellation() },
            now = { clock }, timeoutMs = 50)
        assertTrue(offline.scanDue())
        assertEquals("スキャンがタイムアウトしました", store.loadSources().single().lastError)

        val reopened = JdbcLibraryStore(path)
        val denied = DifferentialScanner(reopened, vault, Gateway {
            throw SmbAccessException(SmbErrorCode.PERMISSION, "アクセスが拒否されました")
        }, now = { clock })
        assertFalse(denied.scanDue())
        val failed = reopened.loadSources().single()
        assertEquals("アクセスが拒否されました", failed.lastError)
        assertEquals(1_000L, failed.lastSuccessMs)
        assertEquals(bookmark, reopened.loadProgress(video.id))
        assertEquals(video.id, reopened.loadVideos().single().id)

        val extra = video.copy(id = "new", uri = share.uri + "new.mp4", path = "new.mp4", fingerprint = "new")
        val restored = DifferentialScanner(reopened, vault, Gateway { listOf(video, extra) }, now = { clock })
        assertFalse(restored.scanDue())
        val healthy = reopened.loadSources().single()
        assertNull(healthy.lastError)
        assertEquals(clock, healthy.lastSuccessMs)
        assertEquals(setOf(video.id, extra.id), reopened.loadVideos().map { it.id }.toSet())
        assertEquals(bookmark, reopened.loadProgress(video.id))
        assertEquals(credentials, vault.load(share.uri))
    }

    @Test fun masterSwitchNeverReenablesIndividuallyPausedSources() = fixture { store, path ->
        val paused = share.copy(folder = "paused")
        store.saveSource(ScanSource(paused, autoScan = false))
        val vault = Vault()
        var calls = 0
        var time = 1_000L
        val scanner = DifferentialScanner(store, vault, Gateway { calls++; listOf(video) }, now = { time })
        scanner.scan(share, SmbCredentials("u", "p"))
        vault.save(paused.uri, SmbCredentials("u", "p"))
        store.setAutoScan(false)
        time += 3_600_000L
        scanner.scanDue()
        assertEquals(1, calls)
        assertFalse(JdbcLibraryStore(path).isAutoScanEnabled())
        store.setAutoScan(true)
        scanner.scanDue()
        assertEquals(2, calls)
        assertFalse(store.loadSources().single { it.share == paused }.autoScan)
        assertTrue(JdbcLibraryStore(path).isAutoScanEnabled())
    }

    @Test fun masterSwitchOffSurvivesAddingAndManuallyScanningSources() = fixture { store, _ ->
        assertTrue(store.isAutoScanEnabled())
        store.saveSource(ScanSource(share, autoScan = false))
        assertFalse(store.isAutoScanEnabled()) // Legacy all-disabled state is preserved.
        store.setAutoScan(false)
        val scanner = DifferentialScanner(store, Vault(), Gateway { listOf(video) })
        scanner.scan(share, SmbCredentials("u", "p"))
        assertFalse(store.isAutoScanEnabled())
        assertFalse(store.loadSources().single().autoScan)
        store.saveSource(ScanSource(share.copy(folder = "new")))
        assertFalse(store.isAutoScanEnabled())
    }

    @Test fun perSourceToggleChangesOnlySelectedConnection() = fixture { store, path ->
        val second = share.copy(folder = "second")
        store.saveSource(ScanSource(share, autoScan = false))
        store.saveSource(ScanSource(second, autoScan = true))
        store.reconcile(share.uri, listOf(video))
        assertFalse(store.setSourceAutoScan("smb://missing/share/", true))
        assertTrue(store.setSourceAutoScan(share.uri, true))
        assertTrue(store.setSourceAutoScan(second.uri, false))
        val reloaded = JdbcLibraryStore(path)
        assertTrue(reloaded.loadSources().single { it.share == share }.autoScan)
        assertFalse(reloaded.loadSources().single { it.share == second }.autoScan)
        assertEquals(video.id, reloaded.loadVideos().single().id)
    }

    @Test fun editingConnectionKeepsOriginalUntilNewConnectionSucceeds() = fixture { store, _ ->
        val vault = Vault()
        val originalCredentials = SmbCredentials("original", "secret")
        store.saveSource(ScanSource(share))
        store.reconcile(share.uri, listOf(video))
        vault.save(share.uri, originalCredentials)
        val target = share.copy(folder = "replacement")
        val failed = DifferentialScanner(store, vault, Gateway { throw SmbAccessException(SmbErrorCode.NETWORK, "Unavailable") })
        assertFailsWith<SmbAccessException> { failed.editSource(share.uri, target, SmbCredentials("new", "bad")) }
        assertTrue(store.loadSources().single().autoScan)
        assertEquals(originalCredentials, vault.load(share.uri))
        assertNull(vault.load(target.uri))
        val changed = video.copy(id = "replacement", sourceId = target.uri, uri = target.uri + "one.mp4")
        val scanner = DifferentialScanner(store, vault, Gateway { listOf(changed) })
        scanner.editSource(share.uri, target, originalCredentials)
        assertFalse(store.loadSources().single { it.share == share }.autoScan)
        assertTrue(store.loadSources().single { it.share == target }.autoScan)
        assertEquals(setOf(video.id, changed.id), store.loadVideos().map { it.id }.toSet())
        assertFailsWith<IllegalArgumentException> { scanner.editSource(share.uri, target, originalCredentials) }
    }

    @Test fun forgettingSourceSerializesWithScanAndKeepsOtherLibraryRecords() = fixture { store, _ ->
        val vault = Vault()
        store.saveSource(ScanSource(share))
        vault.save(share.uri, SmbCredentials("u", "p"))
        store.reconcile(share.uri, listOf(video))
        store.saveProgress(PlaybackProgress(video.id, 50, 100, false, 1))
        val second = share.copy(folder = "second")
        val kept = video.copy(id = "kept", sourceId = second.uri)
        store.saveSource(ScanSource(second))
        store.reconcile(second.uri, listOf(kept))
        val playlist = store.createPlaylist("Keep")
        store.addToPlaylist(playlist.id, video.id)
        store.addToPlaylist(playlist.id, kept.id)
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val scanner = DifferentialScanner(store, vault, Gateway { started.complete(Unit); finish.await(); listOf(video) })
        coroutineScope {
            val scan = async { scanner.scan(share, SmbCredentials("u", "p")) }
            started.await()
            val forget = async { scanner.forgetSource(share.uri) }
            yield()
            assertFalse(forget.isCompleted)
            finish.complete(Unit)
            scan.await()
            assertEquals(1, forget.await())
        }
        assertEquals(listOf(second), store.loadSources().map { it.share })
        assertEquals(listOf(kept.id), store.loadVideos().map { it.id })
        assertNull(store.loadProgress(video.id))
        assertNull(vault.load(share.uri))
        assertEquals(listOf(kept.id), store.loadPlaylists().single().videoIds)
    }
}
