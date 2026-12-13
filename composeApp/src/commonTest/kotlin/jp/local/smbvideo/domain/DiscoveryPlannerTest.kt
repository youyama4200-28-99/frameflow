package jp.local.smbvideo.domain

import kotlin.test.*

class DiscoveryPlannerTest {
    private val videos = (0..19).map { VideoAsset("$it", "日本語 $it", "demo://$it", "/実写/$it.mp4", durationMs = 120_000) }
    @Test fun dailyIsStableAndLimited() {
        assertEquals(DiscoveryPlanner.daily(videos, emptyMap(), 20), DiscoveryPlanner.daily(videos.reversed(), emptyMap(), 20))
        assertEquals(12, DiscoveryPlanner.daily(videos, emptyMap(), 20).size)
        assertNotEquals(DiscoveryPlanner.daily(videos, emptyMap(), 20), DiscoveryPlanner.daily(videos, emptyMap(), 21))
    }
    @Test fun nextCycleAvoidsImmediateRepeatAndRetainsAllItems() {
        repeat(20) { seed ->
            val cycle = DiscoveryPlanner.cycle(videos, seed.toLong(), "0")
            assertNotEquals("0", cycle.first().id)
            assertEquals(videos.map { it.id }.toSet(), cycle.map { it.id }.toSet())
        }
    }
    @Test fun singletonAndEmptyCycleAreValid() {
        assertEquals(listOf(videos.first()), DiscoveryPlanner.cycle(listOf(videos.first()), 1, "0"))
        assertTrue(DiscoveryPlanner.cycle(emptyList(), 1, null).isEmpty())
    }
    @Test fun highlightWaitsForDurationAndStaysInBounds() {
        val unknown = videos.first().copy(durationMs = null)
        assertNull(DiscoveryPlanner.highlight(unknown, 0, 1))
        val segment = assertNotNull(DiscoveryPlanner.highlight(unknown, 65_000, 1))
        assertTrue(segment.startMs >= 0 && segment.endMs <= 65_000)
        assertEquals(30_000L, segment.endMs - segment.startMs)
    }
    @Test fun contentCategoriesAvoidEnglishSubstringFalsePositives() {
        assertTrue(MediaGenre.LIVE_ACTION in GenreClassifier.classify("/video/.real/実写.mp4"))
        assertTrue(MediaGenre.GAMING in GenreClassifier.classify("/gaming/実況.mp4"))
        assertFalse(MediaGenre.MUSIC in GenreClassifier.classify("/delivery/clip.mp4"))
    }
    @Test fun staleAnalyzedSegmentFallsBackToThePlayableDuration() {
        val video = videos.first().copy(analyzedHighlights = listOf(HighlightSegment(100_000, 120_000, "saved")))
        val segment = assertNotNull(DiscoveryPlanner.highlight(video, 65_000, 1))
        assertTrue(segment.startMs >= 0 && segment.endMs <= 65_000)
        assertEquals(30_000L, segment.endMs - segment.startMs)
    }
}
