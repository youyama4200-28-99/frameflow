package jp.local.smbvideo.data

import jp.local.smbvideo.domain.*
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.*

class SettingsAndCleanupTest {
    @Test fun historyDeletionStopsFutureWritesButPreservesLibrary() = runBlocking {
        val root = Files.createTempDirectory("frameflow-settings-test").toFile()
        try {
            val path = root.resolve("db").path
            val store = JdbcLibraryStore(path)
            val video = VideoAsset("one", "One", "demo://one", "one")
            store.reconcile(video.sourceId, listOf(video))
            store.setFavorite(video.id, true)
            val list = store.createPlaylist("Keep")
            store.addToPlaylist(list.id, video.id)
            val progress = PlaybackProgress(video.id, 10, 100, false, 123)
            store.saveProgress(progress)
            store.clearHistoryAndDisableRecording()
            store.saveProgress(progress)
            assertTrue(store.loadAllProgress().isEmpty())
            assertTrue(store.loadVideos().single().favorite)
            assertEquals(listOf(video.id), store.loadPlaylists().single().videoIds)
            val reopened = JdbcLibraryStore(path)
            assertEquals(false, reopened.loadPreferences()["history"])
            reopened.setPreference("history", true)
            reopened.saveProgress(progress)
            assertEquals(10L, reopened.loadProgress(video.id)?.positionMs)
            reopened.setPreference("resume", false)
            assertEquals(false, JdbcLibraryStore(path).loadPreferences()["resume"])
        } finally { root.deleteRecursively() }
    }

    @Test fun thumbnailCleanupCannotDeleteOutsideCacheOrVideoFiles() = runBlocking {
        val root = Files.createTempDirectory("frameflow-cache-test").toFile()
        try {
            val cache = root.resolve("cache").apply { mkdir() }
            val thumbnail = cache.resolve("one.png").apply { writeText("fixture") }
            val unrelated = cache.resolve("unrelated.png").apply { writeText("fixture") }
            val orphan = cache.resolve("mpv-${"a".repeat(64)}.jpg").apply { writeText("fixture") }
            val videoFile = cache.resolve("video.mp4").apply { writeText("fixture") }
            val outside = root.resolve("outside.jpg").apply { writeText("fixture") }
            val store = JdbcLibraryStore(root.resolve("db").path, cache)
            val items = listOf(thumbnail, outside, videoFile).mapIndexed { i, file ->
                VideoAsset("$i", "Video", "demo://$i", "$i", metadata = MediaTechnicalMetadata(thumbnailPath = file.path))
            }
            store.reconcile(items[0].sourceId, items)
            items.forEach { store.updateMetadata(it.id, null, it.metadata) }
            assertEquals(2, store.clearThumbnailCache())
            assertFalse(orphan.exists())
            assertFalse(thumbnail.exists())
            assertTrue(unrelated.exists())
            assertTrue(outside.exists())
            assertTrue(videoFile.exists())
            assertTrue(store.loadVideos().all { it.metadata.thumbnailPath == null })
            store.updateMetadata("0", null, items[0].metadata)
            assertNull(store.loadVideos().first { it.id == "0" }.metadata.thumbnailPath)
        } finally { root.deleteRecursively() }
    }

    @Test fun thumbnailPublicationChecksFingerprintAndPreservesPlaybackMetadata() = runBlocking {
        val root = Files.createTempDirectory("frameflow-cache-publish-test").toFile()
        try {
            val cache = root.resolve("cache").apply { mkdir() }
            val image = cache.resolve("one.jpg").apply { writeText("fixture") }
            val store = JdbcLibraryStore(root.resolve("db").path, cache)
            val video = VideoAsset("one", "One", "demo://one", "one", fingerprint = "new")
            store.reconcile(video.sourceId, listOf(video))
            store.saveThumbnail(video.id, "old", image.path)
            assertNull(store.loadVideos().single().metadata.thumbnailPath)
            store.saveThumbnail(video.id, "new", image.path)
            store.updateMetadata(video.id, 123L, video.metadata.copy(width = 1920, height = 1080))
            val saved = store.loadVideos().single()
            assertEquals(image.path, saved.metadata.thumbnailPath)
            assertEquals(1920, saved.metadata.width)
            assertEquals(123L, saved.durationMs)
        } finally { root.deleteRecursively() }
    }

    @Test fun automaticCleanupRemovesOnlyAgedUnreferencedMpvImages() = runBlocking {
        val root = Files.createTempDirectory("frameflow-thumbnail-prune-").toFile()
        try {
            val cache = root.resolve("cache").apply { mkdir() }
            val referenced = cache.resolve("mpv-v2-${"1".repeat(64)}.jpg").apply { writeText("keep") }
            val orphan = cache.resolve("mpv-v2-${"2".repeat(64)}.jpg").apply { writeText("remove") }
            val recent = cache.resolve("mpv-v2-${"3".repeat(64)}.jpg").apply { writeText("recent") }
            val unrelated = cache.resolve("other.jpg").apply { writeText("user") }
            val outside = root.resolve("mpv-v2-${"4".repeat(64)}.jpg").apply { writeText("outside") }
            val old = System.currentTimeMillis() - 2L * 24 * 60 * 60 * 1000
            listOf(referenced, orphan, unrelated, outside).forEach { assertTrue(it.setLastModified(old)) }
            val store = JdbcLibraryStore(root.resolve("db").path, cache)
            val video = VideoAsset("one", "One", "demo://one", "one")
            store.reconcile(video.sourceId, listOf(video))
            store.saveThumbnail(video.id, video.fingerprint, referenced.path)

            assertEquals(1, store.pruneOrphanThumbnails())
            assertTrue(referenced.exists())
            assertFalse(orphan.exists())
            assertTrue(recent.exists())
            assertTrue(unrelated.exists())
            assertTrue(outside.exists())
            assertEquals(referenced.path, store.loadVideos().single().metadata.thumbnailPath)
        } finally { root.deleteRecursively() }
    }

    @Test fun repairedImagesCountTowardsQuotaAndOnlyOldOrphansArePruned() = runBlocking {
        val root = Files.createTempDirectory("frameflow-repaired-cache-").toFile()
        try {
            val cache = root.resolve("cache").apply { mkdir() }
            val store = JdbcLibraryStore(root.resolve("db").path, cache)
            val video = VideoAsset("one", "One", "demo://one", "one")
            store.reconcile(video.sourceId, listOf(video))
            val images = listOf("mpv-v3-", "android-v2-", "vlc-v2-").map { prefix ->
                cache.resolve(prefix + "1".repeat(64) + ".jpg").apply {
                    writeBytes(ByteArray(100))
                    assertTrue(setLastModified(System.currentTimeMillis() - 48 * 60 * 60 * 1000L))
                }
            }
            store.saveThumbnail(video.id, video.fingerprint, images.first().path)
            assertEquals(300L, store.loadThumbnailCacheInfo().usedBytes)
            assertEquals(2, store.pruneOrphanThumbnails())
            assertTrue(images.first().exists())
            assertEquals(1, store.clearThumbnailCache())
            assertEquals(0L, store.loadThumbnailCacheInfo().usedBytes)
        } finally { root.deleteRecursively() }
    }

    @Test fun upgradedThumbnailRemovesOnlyUnreferencedLegacyCache() = runBlocking {
        val root = Files.createTempDirectory("frameflow-thumbnail-upgrade-").toFile()
        try {
            val cache = root.resolve("cache").apply { mkdir() }
            val legacy = cache.resolve("mpv-${"0".repeat(64)}.jpg").apply { writeText("old") }
            val upgraded = cache.resolve("mpv-v2-${"0".repeat(64)}.jpg").apply { writeText("new") }
            val store = JdbcLibraryStore(root.resolve("db").path, cache)
            val video = VideoAsset("one", "One", "demo://one", "one")
            store.reconcile(video.sourceId, listOf(video))
            store.saveThumbnail(video.id, video.fingerprint, legacy.path)
            store.saveThumbnail(video.id, video.fingerprint, upgraded.path)
            assertEquals(upgraded.path, store.loadVideos().single().metadata.thumbnailPath)
            assertFalse(legacy.exists())
            assertTrue(upgraded.exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun migratesV3WithBackupAndPreservesVideo() = runBlocking {
        val root = Files.createTempDirectory("frameflow-v4-test").toFile()
        try {
            val path = root.resolve("db").path
            val store = JdbcLibraryStore(path)
            val video = VideoAsset("a", "A", "demo://a", "a")
            store.reconcile(video.sourceId, listOf(video))
            DriverManager.getConnection("jdbc:sqlite:$path").use { db -> db.createStatement().use {
                it.execute("DROP TABLE app_preferences")
                it.execute("PRAGMA user_version=3")
            } }
            val migrated = JdbcLibraryStore(path)
            assertEquals(video.id, migrated.loadVideos().single().id)
            assertTrue(migrated.loadPreferences().isEmpty())
            assertTrue(root.listFiles()!!.any { it.name.startsWith("db.before-v7-") })
        } finally { root.deleteRecursively() }
    }

    @Test fun cacheLimitSurvivesMigrationAndDoesNotRemoveImages() = runBlocking {
        val root = Files.createTempDirectory("frameflow-cache-limit-").toFile()
        try {
            val cache = root.resolve("cache").apply { mkdir() }
            val image = cache.resolve("mpv-v2-${"f".repeat(64)}.jpg").apply { writeBytes(ByteArray(100)) }
            cache.resolve("unrelated.jpg").writeBytes(ByteArray(200))
            val path = root.resolve("db").path
            val store = JdbcLibraryStore(path, cache)
            store.setPreference("history", false)
            val video = VideoAsset("one", "One", "demo://one", "one")
            store.reconcile(video.sourceId, listOf(video))
            DriverManager.getConnection("jdbc:sqlite:$path").use { db -> db.createStatement().use {
                it.execute("DROP TABLE numeric_preferences")
                it.execute("PRAGMA user_version=4")
            } }
            val migrated = JdbcLibraryStore(path, cache)
            assertEquals(256, migrated.loadThumbnailCacheInfo().limitMiB)
            migrated.setThumbnailCacheLimit(64)
            val reopened = JdbcLibraryStore(path, cache)
            assertEquals(ThumbnailCacheInfo(100, 1, 64), reopened.loadThumbnailCacheInfo())
            assertEquals(false, reopened.loadPreferences()["history"])
            assertEquals(video.id, reopened.loadVideos().single().id)
            assertTrue(image.exists())
            assertFailsWith<IllegalArgumentException> { reopened.setThumbnailCacheLimit(-1) }
            assertEquals(64, reopened.loadThumbnailCacheInfo().limitMiB)
        } finally { root.deleteRecursively() }
    }
}
