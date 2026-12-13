package jp.local.smbvideo.domain

import kotlin.test.*

class VisualHighlightPlannerTest {
    @Test fun blankOpeningAndClosingDoNotPromoteQuietSectionsOfOneStillScene() {
        val blank = VisualHighlightSample(5_000, 0.0, 0.0, 0.0)
        val first = VisualHighlightSample(40_000, 105.0, 30.0, 0.0, .02, 105.0)
        val middle = first.copy(positionMs = 80_000, changeFromPreviousSample = 0.0)
        val last = middle.copy(positionMs = 120_000)
        val ending = blank.copy(positionMs = 155_000, changeFromPreviousSample = 105.0)
        val samples = listOf(blank, first, middle, last, ending)
        assertTrue(VisualHighlightPlanner.create(160_000, samples).isEmpty())
        assertEquals(listOf(65_000L), VisualHighlightPlanner.create(160_000,
            listOf(blank, first, middle.copy(audioRms = .3), last, ending)).map { it.startMs })
        // A break inside the visible span may separate different scenes.
        assertTrue(VisualHighlightPlanner.create(160_000,
            listOf(first, middle, blank.copy(positionMs = 100_000), last)).isNotEmpty())
    }

    @Test fun quietIntervalsAreExcludedOnlyWhenBothMotionAndSceneChangeAreNegligible() {
        val samples = listOf(20_000L, 60_000L, 100_000L, 140_000L).mapIndexed { index, ms ->
            VisualHighlightSample(ms, 100.0, 30.0, 0.0, if (index == 2) .20 else .02,
                if (index == 0) null else 0.0)
        }
        assertEquals(listOf(85_000L), VisualHighlightPlanner.create(160_000, samples).map { it.startMs })
        assertEquals(3, VisualHighlightPlanner.create(160_000, samples.map { it.copy(changeFromPreviousSample = 15.0) }).size)
    }

    @Test fun skipsBlankFramesAndSelectsSeparatedScenesWithinDuration() {
        val samples = listOf(
            VisualHighlightSample(10_000, 0.0, 20.0, 80.0),
            VisualHighlightSample(40_000, 100.0, 30.0, 10.0),
            VisualHighlightSample(45_000, 100.0, 40.0, 50.0),
            VisualHighlightSample(90_000, 255.0, 10.0, 90.0),
            VisualHighlightSample(130_000, 120.0, 35.0, 40.0),
            VisualHighlightSample(179_000, 110.0, 45.0, 35.0),
        )
        val segments = VisualHighlightPlanner.create(180_000, samples)
        assertEquals(3, segments.size)
        assertTrue(segments.all { it.startMs >= 0 && it.endMs <= 180_000 })
        assertTrue(segments.zipWithNext().all { (a, b) -> a.endMs <= b.startMs })
        assertEquals(30_000L, segments.first().startMs)
        assertTrue(VisualHighlightPlanner.create(180_000, samples.filter { it.brightness == 0.0 }).isEmpty())
    }

    @Test fun shortClipIsBoundedAndAnalyzedCandidatesAreUsedByPlayback() {
        val segments = VisualHighlightPlanner.create(10_000, listOf(VisualHighlightSample(9_000, 100.0, 25.0, 20.0)))
        assertEquals(0L, segments.single().startMs)
        assertEquals(10_000L, segments.single().endMs)
        val video = VideoAsset("one", "One", "demo://one", "one", durationMs = 180_000,
            analyzedHighlights = listOf(HighlightSegment(100_000, 130_000, "Analyzed")))
        assertEquals(video.analyzedHighlights, HighlightPlanner.create(video))
        assertEquals(video.analyzedHighlights.single(), DiscoveryPlanner.highlight(video, 180_000, 3))
    }

    @Test fun usesRelativeAudioPeakWhenVideoCandidatesAreComparable() {
        val samples = listOf(
            VisualHighlightSample(25_000, 110.0, 31.0, 10.0, .10),
            VisualHighlightSample(70_000, 110.0, 30.0, 10.0, .34),
            VisualHighlightSample(115_000, 110.0, 31.0, 10.0, .10),
            VisualHighlightSample(145_000, 0.0, 31.0, 10.0, .90),
        )
        assertEquals(55_000L, VisualHighlightPlanner.create(180_000, samples, 1).single().startMs)
        assertEquals(10_000L, VisualHighlightPlanner.create(180_000, samples.map { it.copy(audioRms = null) }, 1).single().startMs)
    }
}
