package jp.local.smbvideo.data

import jp.local.smbvideo.domain.MediaGenre
import jp.local.smbvideo.domain.PlaybackProgress
import jp.local.smbvideo.domain.VideoAsset
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JdbcLibraryStoreTest {
    @Test
    fun persistsLibraryHistoryFavoriteAndPlaylist() = runBlocking {
        val directory = Files.createTempDirectory("frameflow-store-test")
        try {
            val store = JdbcLibraryStore(directory.resolve("library.db").toString())
            val source = "smb://nas/videos/"
            val video = VideoAsset(
                id = "original-id",
                title = "Movie",
                uri = "smb://nas/videos/Movie.mkv",
                path = "/Movie.mkv",
                sourceId = source,
                fingerprint = "same-content",
                sizeBytes = 1_000,
                modifiedAtEpochMs = 99,
                genres = setOf(MediaGenre.MOVIE),
            )
            assertEquals(1, store.reconcile(source, listOf(video)).added)
            store.setFavorite(video.id, true)
            store.saveProgress(PlaybackProgress(video.id, 50_000, 100_000, false, 123))
            val playlist = store.createPlaylist("あとで見る")
            store.addToPlaylist(playlist.id, video.id)

            val renamed = video.copy(id = "new-path-id", title = "Renamed", uri = "smb://nas/videos/Renamed.mkv")
            val report = store.reconcile(source, listOf(renamed))
            val loaded = store.loadVideos().single()

            assertEquals(0, report.added)
            assertEquals("original-id", loaded.id)
            assertEquals("Renamed", loaded.title)
            assertTrue(loaded.favorite)
            assertEquals(50_000, store.loadProgress(loaded.id)?.positionMs)
            assertEquals(listOf(loaded.id), store.loadPlaylists().single().videoIds)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}

