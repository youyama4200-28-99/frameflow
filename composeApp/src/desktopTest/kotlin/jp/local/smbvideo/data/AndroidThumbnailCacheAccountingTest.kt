package jp.local.smbvideo.data

import jp.local.smbvideo.domain.MediaTechnicalMetadata
import jp.local.smbvideo.domain.VideoAsset
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.*

class AndroidThumbnailCacheAccountingTest {
    @Test fun androidAndLegacyImagesAreCountedAndCleanedWithinCacheOnly() = runBlocking {
        val root = Files.createTempDirectory("android-thumbnail-cache-").toFile()
        try {
            val cache = root.resolve("cache").apply { mkdir() }
            val legacy = cache.resolve("thumb_${"1".repeat(24)}.jpg").apply { writeBytes(ByteArray(7)) }
            val modern = cache.resolve("android-${"2".repeat(64)}.jpg").apply { writeBytes(ByteArray(11)) }
            val orphan = cache.resolve("android-${"3".repeat(64)}.jpg").apply { writeBytes(ByteArray(13)) }
            val legacyOrphan = cache.resolve("thumb_${"5".repeat(24)}.jpg").apply { writeBytes(ByteArray(5)) }
            val unrelated = cache.resolve("thumb_other.jpg").apply { writeBytes(ByteArray(17)) }
            val outside = root.resolve("android-${"4".repeat(64)}.jpg").apply { writeBytes(ByteArray(19)) }
            val store = JdbcLibraryStore(root.resolve("db").path, cache)
            val video = VideoAsset("one", "One", "demo://one", "one", metadata = MediaTechnicalMetadata(thumbnailPath = legacy.path))
            store.reconcile(video.sourceId, listOf(video))
            store.updateMetadata(video.id, null, video.metadata)
            assertEquals(36L, store.loadThumbnailCacheInfo().usedBytes)
            assertEquals(4, store.loadThumbnailCacheInfo().imageCount)
            assertTrue(orphan.setLastModified(System.currentTimeMillis() - 2L * 24 * 60 * 60 * 1000))
            assertTrue(legacyOrphan.setLastModified(System.currentTimeMillis() - 2L * 24 * 60 * 60 * 1000))
            assertEquals(2, store.pruneOrphanThumbnails())
            assertFalse(orphan.exists())
            assertFalse(legacyOrphan.exists())
            assertEquals(2, store.clearThumbnailCache())
            assertFalse(legacy.exists()); assertFalse(modern.exists())
            assertTrue(unrelated.exists()); assertTrue(outside.exists())
            assertNull(store.loadVideos().single().metadata.thumbnailPath)
            assertEquals(0L, store.loadThumbnailCacheInfo().usedBytes)
        } finally { root.deleteRecursively() }
    }
}
