package jp.local.smbvideo.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaybackPlanningTest {
    private val videos = (1..8).map {
        VideoAsset(id = "$it", title = "Video $it", uri = "demo://$it", path = "/$it.mp4")
    }

    @Test
    fun shuffleIsDeterministicAndDoesNotLoseItems() {
        val first = ShufflePlanner.order(videos, seed = 42)
        val second = ShufflePlanner.order(videos, seed = 42)

        assertEquals(first, second)
        assertEquals(videos.map { it.id }.toSet(), first.map { it.id }.toSet())
    }

    @Test
    fun highlightsStayInsideDuration() {
        val video = videos.first().copy(durationMs = 10 * 60_000L)
        val segments = HighlightPlanner.create(video, segmentLengthMs = 30_000, maxSegments = 3)

        assertEquals(3, segments.size)
        assertTrue(segments.all { it.startMs >= 0 && it.endMs <= video.durationMs!! })
        assertTrue(segments.zipWithNext().all { (left, right) -> left.endMs <= right.startMs })
    }

    @Test
    fun fallbackMarkersAndPlaybackUseDisjointIntervalsOnShortTimelines() {
        for (duration in listOf(59_999L, 60_000L, 64_973L, 89_999L, 90_000L, 119_999L, 120_000L, Long.MAX_VALUE)) {
            val video = videos.first().copy(durationMs = duration)
            val segments = HighlightPlanner.create(video)
            assertEquals(minOf(3L, duration / 30_000).toInt(), segments.size)
            assertTrue(segments.all { it.startMs >= 0 && it.endMs <= duration && it.endMs - it.startMs == 30_000L })
            assertTrue(segments.zipWithNext().all { (left, right) -> left.endMs <= right.startMs })
            segments.forEachIndexed { i, segment ->
                assertEquals(segment, DiscoveryPlanner.highlight(video, duration, i.toLong()))
            }
        }
    }
}

