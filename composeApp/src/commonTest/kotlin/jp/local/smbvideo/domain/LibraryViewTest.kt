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

    @Test fun watchStatusUsesSavedCompletionAndStrictPositionBounds() {
        val firstMillisecond = video("firstMillisecond")
        val nearEnd = video("nearEnd").copy(watchedFraction = 1f)
        val atStart = video("atStart")
        val beforeStart = video("beforeStart")
        val atEnd = video("atEnd")
        val afterEnd = video("afterEnd")
        val unknownDuration = video("unknownDuration").copy(durationMs = 100)
        val negativeDuration = video("negativeDuration")
        val completedWithPosition = video("completedWithPosition")
        val completedWithUnknownDuration = video("completedWithUnknownDuration")
        val missingRecord = video("missingRecord").copy(watchedFraction = 1f)
        val records = listOf(
            PlaybackProgress(firstMillisecond.id, 1, 100, false, 1),
            PlaybackProgress(nearEnd.id, 99, 100, false, 1),
            PlaybackProgress(atStart.id, 0, 100, false, 1),
            PlaybackProgress(beforeStart.id, -1, 100, false, 1),
            PlaybackProgress(atEnd.id, 100, 100, false, 1),
            PlaybackProgress(afterEnd.id, 101, 100, false, 1),
            PlaybackProgress(unknownDuration.id, 10, 0, false, 1),
            PlaybackProgress(negativeDuration.id, 10, -1, false, 1),
            PlaybackProgress(complete.id, 0, 100, true, 1),
            PlaybackProgress(completedWithPosition.id, 20, 100, true, 1),
            PlaybackProgress(completedWithUnknownDuration.id, 0, 0, true, 1),
        ).associateBy { it.videoId }
        val withHistory = listOf(
            firstMillisecond, nearEnd, atStart, beforeStart, atEnd, afterEnd,
            unknownDuration, negativeDuration, complete, completedWithPosition, completedWithUnknownDuration,
        )
        val candidates = withHistory + missingRecord
        assertEquals(listOf(firstMillisecond, nearEnd), LibraryView.IN_PROGRESS.filterVideos(candidates, records))
        assertEquals(
            listOf(complete, completedWithPosition, completedWithUnknownDuration),
            LibraryView.COMPLETED.filterVideos(candidates, records),
        )
        assertEquals(withHistory, LibraryView.HISTORY.filterVideos(candidates, records))
        assertEquals(listOf(missingRecord), LibraryView.UNWATCHED.filterVideos(candidates, records))
    }

    @Test fun watchStatusOrdersNewestFirstAndPreservesCandidateOrderForTies() {
        val oldest = video("oldest")
        val firstTie = video("z")
        val newest = video("newest")
        val secondTie = video("a")
        val candidates = listOf(oldest, firstTie, newest, secondTie)
        for ((view, completed) in listOf(LibraryView.IN_PROGRESS to false, LibraryView.COMPLETED to true)) {
            val records = listOf(
                PlaybackProgress(secondTie.id, 20, 100, completed, 2),
                PlaybackProgress(newest.id, 20, 100, completed, 3),
                PlaybackProgress(firstTie.id, 20, 100, completed, 2),
                PlaybackProgress(oldest.id, 20, 100, completed, 1),
            ).associateBy { it.videoId }
            assertEquals(listOf(newest, firstTie, secondTie, oldest), view.filterVideos(candidates, records), view.name)
        }
    }

    @Test fun watchStatusIntersectsSearchCandidatesWithGenreSourceAndPlaylist() {
        val match = video("match").copy(genres = setOf(MediaGenre.MOVIE))
        val wrongGenre = match.copy(id = "wrongGenre", genres = setOf(MediaGenre.DRAMA))
        val wrongSource = match.copy(id = "wrongSource", sourceId = "remote")
        val outsidePlaylist = match.copy(id = "outsidePlaylist")
        val outsideResults = match.copy(id = "outsideResults")
        val candidates = listOf(wrongGenre, wrongSource, outsidePlaylist, match)
        val playlistIds = setOf(match.id, wrongGenre.id, wrongSource.id, outsideResults.id)
        for ((view, completed) in listOf(LibraryView.IN_PROGRESS to false, LibraryView.COMPLETED to true)) {
            val records = (candidates + outsideResults).associate { video ->
                video.id to PlaybackProgress(video.id, 20, 100, completed, 1)
            }
            assertEquals(
                listOf(match),
                view.filterVideos(candidates, records, MediaGenre.MOVIE, match.sourceId, playlistIds),
                view.name,
            )
        }
    }

    @Test fun watchStatusReflectsProgressUpdatesAndHistoryRemoval() {
        val candidates = listOf(partial)
        val finished = progress + (partial.id to PlaybackProgress(partial.id, 0, 100, true, 3))
        val replayed = finished + (partial.id to PlaybackProgress(partial.id, 35, 100, false, 4))
        val cleared = replayed - partial.id
        assertEquals(candidates, LibraryView.IN_PROGRESS.filterVideos(candidates, progress))
        assertEquals(emptyList(), LibraryView.COMPLETED.filterVideos(candidates, progress))
        assertEquals(emptyList(), LibraryView.IN_PROGRESS.filterVideos(candidates, finished))
        assertEquals(candidates, LibraryView.COMPLETED.filterVideos(candidates, finished))
        assertEquals(candidates, LibraryView.IN_PROGRESS.filterVideos(candidates, replayed))
        assertEquals(emptyList(), LibraryView.COMPLETED.filterVideos(candidates, replayed))
        assertEquals(emptyList(), LibraryView.IN_PROGRESS.filterVideos(candidates, cleared))
        assertEquals(emptyList(), LibraryView.COMPLETED.filterVideos(candidates, cleared))
        assertEquals(emptyList(), LibraryView.HISTORY.filterVideos(candidates, cleared))
        assertEquals(candidates, LibraryView.UNWATCHED.filterVideos(candidates, cleared))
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
