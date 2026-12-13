package jp.local.smbvideo.playback

import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.domain.VisualHighlightSample
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.*

class MpvHighlightAnalyzerTest {
    @Test fun slowSeekKeepsCompletedAudioSamplesAcrossTheTimeline() = runBlocking {
        val samples = (0L..4L).map { VisualHighlightSample(it, 100.0, 40.0, 0.0) }
        val result = sampleHighlightAudio(samples, 200) { sample ->
            if (sample.positionMs == 1L) awaitCancellation()
            sample.positionMs / 10.0
        }
        assertEquals(samples.map { it.positionMs }, result.map { it.positionMs })
        assertEquals(listOf(0.0, null, 0.2, null, 0.4), result.map { it.audioRms })
    }

    @Test fun decodesCandidatesAndRejectsBlankVideo() = runBlocking {
        val mpv = System.getenv("FRAMEFLOW_TEST_MPV")?.let(::File) ?: return@runBlocking
        val analyzer = MpvHighlightAnalyzer({ mpv }, sampleCount = 4)
        val video = VideoAsset("fixture", "Fixture", "av://lavfi:testsrc2=size=160x90:rate=1:duration=20", "fixture", durationMs = 20_000)
        val progress = mutableListOf<Int>()
        val result = analyzer.analyze(video, null) { done, _ -> progress += done }
        assertEquals(listOf(1, 2, 3, 4), progress)
        assertTrue(result.isNotEmpty())
        assertTrue(result.all { it.startMs >= 0 && it.endMs <= 20_000 })
        assertTrue(analyzer.analyze(video.copy(uri = "av://lavfi:color=c=black:size=160x90:rate=1:duration=20"), null).isEmpty())
    }

    @Test fun stationaryPatternWithoutAudioHasNoAnalyzedHighlights() = runBlocking {
        val mpv = System.getenv("FRAMEFLOW_TEST_MPV")?.let(::File) ?: return@runBlocking
        val analyzer = MpvHighlightAnalyzer({ mpv }, sampleCount = 4)
        val source = "av://lavfi:smptebars=size=160x90:rate=2:duration=120"
        val video = VideoAsset("still", "Still", source, "still", durationMs = 120_000)
        assertEquals(emptyList(), analyzer.analyze(video, null))
    }

    @Test fun picksLocalAudioPeakWhenFramesHaveEqualScores() = runBlocking {
        val mpv = System.getenv("FRAMEFLOW_TEST_MPV")?.let(::File) ?: return@runBlocking
        val analyzer = MpvHighlightAnalyzer({ mpv }, sampleCount = 4)
        val source = """av://lavfi:smptebars=size=160x90:rate=2:duration=120[out0];aevalsrc=if(between(t\,48\,50)\,0.5\,0.03)*sin(2*PI*440*t):sample_rate=8000:duration=120[out1]"""
        val video = VideoAsset("fixture", "Fixture", source, "fixture", durationMs = 120_000)

        val result = analyzer.analyze(video, null)

        assertEquals(listOf(33_000L), result.map { it.startMs })
    }
}
