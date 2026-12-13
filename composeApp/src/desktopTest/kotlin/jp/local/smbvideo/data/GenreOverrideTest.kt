package jp.local.smbvideo.data

import jp.local.smbvideo.domain.*
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.*

class GenreOverrideTest {
    @Test fun pluralFolderNamesApplyOnReloadAndDoNotQueueClassifiedVideos() = runBlocking {
        val directory = Files.createTempDirectory("frameflow-plural-genres").toFile()
        try {
            val path = directory.resolve("library.db").path
            val store = JdbcLibraryStore(path)
            val lesson = VideoAsset("lesson", "clip", "demo://lesson", "Tutorials/a.mp4", sourceId = "nas", sizeBytes = 100)
            val edited = lesson.copy(id = "edited", uri = "demo://edited", path = "Tutorials/b.mp4")
            val unknown = lesson.copy(id = "unknown", uri = "demo://unknown", path = "Inbox/c.mp4")
            store.reconcile("nas", listOf(lesson, edited, unknown))
            store.setGenres(edited.id, setOf(MediaGenre.FAMILY))
            val reopened = JdbcLibraryStore(path)
            val byId = reopened.loadVideos().associate { it.id to it.genres }
            assertEquals(setOf(MediaGenre.EDUCATION), byId[lesson.id])
            assertEquals(setOf(MediaGenre.FAMILY), byId[edited.id])
            assertEquals(listOf(unknown.id), reopened.pendingGenreVideos("nas", "test-model", false).map { it.id })
        } finally { directory.deleteRecursively() }
    }

    @Test fun realMediaWithoutGenreInNameIsEligibleForContentClassificationAfterReload() = runBlocking {
        val directory = Files.createTempDirectory("frameflow-real-genre").toFile()
        try {
            val path = directory.resolve("library.db").path
            val video = VideoAsset("rm", "clip", "demo://rm", "/Inbox/clip.real", sourceId = "nas", sizeBytes = 123)
            JdbcLibraryStore(path).reconcile("nas", listOf(video))
            val reopened = JdbcLibraryStore(path, genreModelVersion = "test-model")
            assertEquals(setOf(MediaGenre.OTHER), reopened.loadVideos().single().genres)
            val pending = reopened.pendingGenreVideos("nas", "test-model", false).single()
            assertTrue(reopened.saveGenreInference(pending, "test-model", MediaGenre.EDUCATION, false))
            assertEquals(setOf(MediaGenre.EDUCATION), reopened.loadVideos().single().genres)
        } finally { directory.deleteRecursively() }
    }

    @Test fun folderCorrectionAppliesToNewVideosButRespectsOverridesAndSourceBoundaries() = runBlocking {
        val root = Files.createTempDirectory("frameflow-folder-genres").toFile()
        try {
            val path = root.resolve("db").path
            val store = JdbcLibraryStore(path)
            val video = VideoAsset("a", "Clip", "demo://a", "Video/Real/a.mp4", sourceId = "first")
            val sibling = video.copy(id = "b", uri = "demo://b", path = "Video/Real/nested/b.mp4")
            val similar = video.copy(id = "c", uri = "demo://c", path = "Video/Realistic/c.mp4")
            val other = video.copy(id = "d", sourceId = "second")
            store.reconcile("first", listOf(video, sibling, similar))
            store.reconcile("second", listOf(other))
            store.setGenres(sibling.id, setOf(MediaGenre.FAMILY))
            store.setFolderGenres(video.id, setOf(MediaGenre.EDUCATION))
            val newcomer = video.copy(id = "e", uri = "demo://e", path = "Video/Real/e.mp4")
            store.reconcile("first", listOf(video, sibling, similar, newcomer))
            val reopened = JdbcLibraryStore(path)
            val genres = reopened.loadVideos().associate { it.id to it.genres }
            assertEquals(setOf(MediaGenre.EDUCATION), genres[video.id])
            assertEquals(setOf(MediaGenre.EDUCATION), genres[newcomer.id])
            assertEquals(setOf(MediaGenre.FAMILY), genres[sibling.id])
            assertEquals(setOf(MediaGenre.OTHER), genres[similar.id])
            assertEquals(setOf(MediaGenre.LIVE_ACTION), genres[other.id])
            reopened.setGenres(sibling.id, null)
            reopened.setFolderGenres(sibling.id, setOf(MediaGenre.TRAVEL))
            assertEquals(setOf(MediaGenre.TRAVEL), reopened.loadVideos().first { it.id == sibling.id }.genres)
            reopened.setFolderGenres(sibling.id, null)
            assertEquals(setOf(MediaGenre.EDUCATION), reopened.loadVideos().first { it.id == sibling.id }.genres)
        } finally { root.deleteRecursively() }
    }
    @Test fun japaneseRoundtripAndManualGenreSurviveRescan() = runBlocking {
        val directory = Files.createTempDirectory("frameflow-genre-test")
        try {
            val store = JdbcLibraryStore(directory.resolve("library.db").toString())
            val video = VideoAsset("1", "日本語の動画 + テスト", "smb://host/share/日本語.mp4", "/.real/日本語.mp4")
            store.reconcile(video.sourceId, listOf(video))
            assertEquals(video.title, store.loadVideos().single().title)
            store.setGenres(video.id, setOf(MediaGenre.EDUCATION))
            store.reconcile(video.sourceId, listOf(video.copy(fingerprint = "changed")))
            assertEquals(setOf(MediaGenre.EDUCATION), store.loadVideos().single().genres)
            store.setGenres(video.id, null)
            assertTrue(MediaGenre.LIVE_ACTION in store.loadVideos().single().genres)
        } finally { directory.toFile().deleteRecursively() }
    }
}
