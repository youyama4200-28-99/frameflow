package jp.local.smbvideo.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryViewTest {
    private fun video(id: String) = VideoAsset(id, id, "demo://$id", id)
    private val fresh = video("new").copy(genres = setOf(MediaGenre.MOVIE))
    private val partial = video("partial").copy(favorite = true)
    private val complete = video("complete")
    private val all = listOf(partial, fresh, complete)
    private val progress = mapOf(
        partial.id to PlaybackProgress(partial.id, 20, 100, false, 1),
        complete.id to PlaybackProgress(complete.id, 0, 100, true, 2),
    )

    @Test fun historyAndUnwatchedPartitionTheLibrary() {
        assertEquals(listOf(fresh), LibraryView.UNWATCHED.filterVideos(all, progress))
        assertEquals(listOf(complete, partial), LibraryView.HISTORY.filterVideos(all, progress))
        assertEquals(all, LibraryView.UNWATCHED.filterVideos(all, emptyMap()))
    }

    @Test fun respectsSearchSubsetSourceGenreAndOrder() {
        val other = fresh.copy(id = "other", sourceId = "remote")
        val subset = listOf(other, video("differentGenre"), fresh, fresh.copy(id = "another"))
        assertEquals(listOf(fresh, subset.last()), LibraryView.UNWATCHED.filterVideos(
            subset, progress, MediaGenre.MOVIE, fresh.sourceId,
        ))
        assertEquals(emptyList(), LibraryView.UNWATCHED.filterVideos(listOf(partial), progress))
    }

    @Test fun firstProgressRemovesVideoAndClearingRestoresAll() {
        val updated = progress + (fresh.id to PlaybackProgress(fresh.id, 0, 100, false, 3))
        assertEquals(emptyList(), LibraryView.UNWATCHED.filterVideos(all, updated))
        assertEquals(all, LibraryView.ALL.filterVideos(all, updated))
    }

    @Test fun otherViewsRetainTheirOwnRules() {
        assertEquals(listOf(partial), LibraryView.FAVORITES.filterVideos(all, progress))
        assertEquals(all.reversed(), LibraryView.TODAY.filterVideos(all.reversed(), progress))
        assertEquals(listOf(complete), LibraryView.ALL.filterVideos(all, progress, playlistIds = setOf(complete.id)))
    }
}
