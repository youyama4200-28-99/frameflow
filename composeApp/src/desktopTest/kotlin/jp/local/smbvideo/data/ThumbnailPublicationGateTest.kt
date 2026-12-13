package jp.local.smbvideo.data

import jp.local.smbvideo.domain.MediaTechnicalMetadata
import jp.local.smbvideo.domain.VideoAsset
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.*

class ThumbnailPublicationGateTest {
    @Test fun disabledOrDeletedCacheRejectsLateVlcResultsAndReenableAllowsThem() = runBlocking {
        val root = Files.createTempDirectory("frameflow-vlc-publication-").toFile()
        try {
            val cache = root.resolve("cache").apply { mkdir() }
            val store = JdbcLibraryStore(root.resolve("db").path, cache)
            val video = VideoAsset("one", "one", "file:///one", "one")
            store.reconcile(video.sourceId, listOf(video))
            val generated = cache.resolve("vlc-${"a".repeat(64)}.jpg")
            generated.writeBytes(ByteArray(9))
            store.setPreference("thumbnails", false)
            store.clearThumbnailCache()
            // A decoder that completes after the deletion cannot resurrect its file or DB reference.
            generated.writeBytes(ByteArray(9))
            store.saveThumbnail(video.id, video.fingerprint, generated.path)
            assertNull(store.loadVideos().single().metadata.thumbnailPath)
            assertFalse(generated.exists())
            val outside = root.resolve("outside.jpg").apply { writeBytes(ByteArray(11)) }
            store.updateMetadata(video.id, 1000, MediaTechnicalMetadata(thumbnailPath = outside.path))
            assertNull(store.loadVideos().single().metadata.thumbnailPath)
            assertTrue(outside.exists())
            store.setPreference("thumbnails", true)
            generated.writeBytes(ByteArray(9))
            store.saveThumbnail(video.id, video.fingerprint, generated.path)
            assertEquals(generated.path, store.loadVideos().single().metadata.thumbnailPath)
            assertEquals(9L, store.loadThumbnailCacheInfo().usedBytes)
            assertEquals(1, store.clearThumbnailCache())
            assertFalse(generated.exists())
            assertTrue(outside.exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun legacyVlcSnapshotIsIncludedInBudgetAndCleanup() = runBlocking {
        val root = Files.createTempDirectory("frameflow-vlc-legacy-").toFile()
        try {
            val cache = root.resolve("cache").apply { mkdir() }
            val legacy = cache.resolve("${"a".repeat(24)}.png").apply { writeBytes(ByteArray(21)) }
            val user = cache.resolve("unrelated.png").apply { writeBytes(ByteArray(8)) }
            val store = JdbcLibraryStore(root.resolve("db").path, cache)
            assertEquals(21L, store.loadThumbnailCacheInfo().usedBytes)
            assertEquals(1, store.clearThumbnailCache())
            assertFalse(legacy.exists()); assertTrue(user.exists())
        } finally { root.deleteRecursively() }
    }
}
