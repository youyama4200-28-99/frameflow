package jp.local.smbvideo.data

import jp.local.smbvideo.domain.*
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.*

class AnalyzedHighlightsTest {
    @Test fun resultsSurviveRestartAndRescanButNeverApplyToChangedMedia() = runBlocking {
        val root = Files.createTempDirectory("frameflow-highlight-store").toFile()
        try {
            val path = root.resolve("db").path
            val store = JdbcLibraryStore(path)
            val video = VideoAsset("a", "A", "demo://a", "a", fingerprint = "original", durationMs = 100_000)
            val segments = listOf(HighlightSegment(20_000, 50_000, "Candidate"))
            store.reconcile(video.sourceId, listOf(video))
            assertTrue(store.saveAnalyzedHighlights(video.id, video.fingerprint, segments))
            store.reconcile(video.sourceId, listOf(video))
            val reopened = JdbcLibraryStore(path)
            assertEquals(20_000L, reopened.loadVideos().single().analyzedHighlights.single().startMs)
            reopened.reconcile(video.sourceId, listOf(video.copy(fingerprint = "changed")))
            assertFalse(reopened.saveAnalyzedHighlights(video.id, "original", segments))
            assertTrue(reopened.loadVideos().single().analyzedHighlights.isEmpty())
            reopened.reconcile(video.sourceId, emptyList())
            assertFalse(reopened.saveAnalyzedHighlights(video.id, "changed", segments))
        } finally { root.deleteRecursively() }
    }
}
