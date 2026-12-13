package jp.local.smbvideo.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DailyRecommendationsTest {
    private fun video(id: String, genre: MediaGenre = MediaGenre.MOVIE) =
        VideoAsset(id, id, "demo://$id", id, genres = setOf(genre))

    @Test fun emptySmbFilesDoNotEnterRecommendationsOrContinuousPlayback() {
        val empty = video("empty").copy(uri = "SMB://server/share/empty.mp4")
        val scanned = video("scanned").copy(uri = "smb://server/share/video.mp4", sizeBytes = 1)
        val local = video("local").copy(uri = "file:///video.mp4")
        val pool = listOf(empty, scanned, local, scanned)
        assertEquals(listOf(scanned, local), DiscoveryPlanner.candidates(pool))
        assertEquals(setOf(scanned, local), DiscoveryPlanner.daily(pool, emptyMap(), 100).toSet())
        assertTrue(DiscoveryPlanner.daily(listOf(empty), emptyMap(), 100).isEmpty())
    }

    @Test fun sparseLabelsRetainHistoryWeightedChoices() {
        val videos = (0 until 30).map { video("v$it", if (it == 0) MediaGenre.MUSIC else MediaGenre.OTHER) }
        val sorted = videos.sortedBy { it.id }
        val history = mapOf("v2" to PlaybackProgress("v2", 95, 100, true, 123))
        assertEquals(SmartShufflePlanner.order(sorted, history, kotlin.random.Random(24L).nextLong()).take(12), DiscoveryPlanner.daily(videos, history, 24))
    }

    @Test fun sparseLibraryRotatesTheFirstDailyPickAcrossConsecutiveDays() {
        val videos = (1..719).map { video("v$it", MediaGenre.OTHER) }
        val firstPicks = (20_780L until 20_810L).map { day ->
            val picks = DiscoveryPlanner.daily(videos, emptyMap(), day)
            assertEquals(picks, DiscoveryPlanner.daily(videos.reversed(), emptyMap(), day))
            picks.first().id
        }
        assertTrue(firstPicks.distinct().size >= 15, "Different first picks in 30 days: ${firstPicks.distinct().size}")
    }

    @Test fun sourceSelectionRanksLocalCandidatesBeforeTakingTwelve() {
        val first = (1..15).map { video("a$it").copy(sourceId = "first") }
        val second = (1..14).map { video("b$it").copy(sourceId = "second") }
        val day = 100L
        val history = second.associate { it.id to PlaybackProgress(it.id, 100, 100, true, day * 86_400_000L) }
        val all = first + second
        val global = DiscoveryPlanner.daily(all, history, day)
        assertTrue(global.none { it.sourceId == "second" })
        val scoped = DiscoveryPlanner.daily(all, history, day, sourceId = "second")
        assertEquals(12, scoped.size)
        assertEquals(DiscoveryPlanner.daily(second, history, day), scoped)
        assertEquals(global, DiscoveryPlanner.daily(all, history, day, sourceId = null))
        assertTrue(DiscoveryPlanner.daily(all, history, day, sourceId = "missing").isEmpty())
    }

    @Test fun emptySingletonAndColdStartAreValid() {
        assertTrue(DiscoveryPlanner.daily(emptyList(), emptyMap(), 100).isEmpty())
        val only = video("only")
        assertEquals(listOf(only), DiscoveryPlanner.daily(listOf(only, only), emptyMap(), 100))
        val videos = (0 until 20).map { video("v$it") }
        val first = DiscoveryPlanner.daily(videos, emptyMap(), 100)
        assertEquals(12, first.size)
        assertEquals(12, first.map { it.id }.toSet().size)
        assertEquals(first, DiscoveryPlanner.daily(videos.reversed(), emptyMap(), 100))
        assertNotEquals(first, DiscoveryPlanner.daily(videos, emptyMap(), 101))
    }

    @Test fun unseenAndUnfinishedBeatRecentlyCompleted() {
        val unseen = video("unseen")
        val unfinished = video("unfinished")
        val completed = video("completed")
        val progress = mapOf(
            unfinished.id to PlaybackProgress(unfinished.id, 30_000, 100_000, false, 60 * 86_400_000L),
            completed.id to PlaybackProgress(completed.id, 100_000, 100_000, true, 100 * 86_400_000L),
        )
        val result = DiscoveryPlanner.daily(listOf(completed, unfinished, unseen), progress, 100)
        assertEquals(completed, result.last())
        assertTrue(result.indexOf(unseen) < result.indexOf(completed))
        assertTrue(result.indexOf(unfinished) < result.indexOf(completed))
    }

    @Test fun coldStartMixesGenresWhenAlternativesExist() {
        val videos = (0 until 6).map { video("film$it", MediaGenre.MOVIE) } +
            (0 until 6).map { video("music$it", MediaGenre.MUSIC) }
        val result = DiscoveryPlanner.daily(videos, emptyMap(), 200)
        assertEquals(12, result.size)
        assertNotEquals(result[0].genres, result[1].genres)
        assertEquals(setOf(MediaGenre.MOVIE, MediaGenre.MUSIC), result.take(4).flatMap { it.genres }.toSet())
    }
}
