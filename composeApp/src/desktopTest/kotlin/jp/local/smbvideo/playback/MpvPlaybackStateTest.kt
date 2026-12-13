package jp.local.smbvideo.playback

import kotlin.test.*

class MpvPlaybackStateTest {
    private fun state() = MpvPlaybackState("movie", 0, 0)

    @Test fun replacementIgnoresPreviousFileUntilOrderedStart() {
        val gate = MpvReplacement()
        listOf(
            """{"event":"property-change","name":"time-pos","data":95}""",
            """{"event":"property-change","name":"eof-reached","data":true}""",
            """{"event":"end-file","reason":"stop"}""",
            """{"event":"playback-restart"}""",
            """{"data":"start-file"}""", "broken",
        ).forEach { assertEquals(MpvReplacement.Action.DROP, gate.accept(it)) }
        assertEquals(MpvReplacement.Action.RESUME, gate.accept("""{"event":"start-file"}"""))
        assertEquals(MpvReplacement.Action.PASS, gate.accept("""{"event":"file-loaded"}"""))
        assertEquals(MpvReplacement.Action.REFRESH, gate.accept("""{"event":"playback-restart"}"""))
    }

    @Test fun replacementDoesNotSwallowCorruptInput() {
        val gate = MpvReplacement()
        gate.accept("""{"event":"start-file"}""")
        val failure = """{"event":"end-file","reason":"error"}"""
        assertEquals(MpvReplacement.Action.PASS, gate.accept(failure))
        assertNotNull(state().apply { accept(failure) }.snapshot.error)
    }

    @Test fun nextVideoKeepsVolumeAndMuteWithoutPreviousFileState() {
        val previous = state()
        previous.accept("""{"event":"property-change","name":"volume","data":35}""")
        previous.accept("""{"event":"property-change","name":"mute","data":true}""")
        previous.accept("""{"event":"property-change","name":"time-pos","data":90}""")
        previous.accept("""{"event":"property-change","name":"aid","data":2}""")
        previous.accept("""{"event":"property-change","name":"sid","data":3}""")
        previous.accept("""{"event":"property-change","name":"video-out-params","data":{"dw":1920,"dh":1080}}""")
        previous.accept("""{"event":"end-file","reason":"eof"}""")
        previous.fail("previous file error")

        val next = MpvPlaybackState("next", 5000, 60000, previous.snapshot)
        assertEquals(35, next.snapshot.volume)
        assertTrue(next.snapshot.muted)
        assertEquals("next", next.snapshot.videoId)
        assertEquals(5000, next.snapshot.positionMs)
        assertEquals(60000, next.snapshot.durationMs)
        assertNull(next.snapshot.error)
        assertFalse(next.snapshot.ended)
        assertFalse(next.loaded)
        assertNull(next.audioId)
        assertNull(next.subtitleId)
        assertNull(next.snapshot.videoAspectRatio)
        assertTrue(next.snapshot.audioTracks.isEmpty())
        next.accept("""{"event":"file-loaded"}""")
        assertTrue(next.snapshot.isPlaying)
    }

    @Test fun zeroVolumeSurvivesMultipleVideoTransitions() {
        val first = MpvPlaybackState("one", 0, 0, PlayerSnapshot(volume = 0, muted = false))
        val second = MpvPlaybackState("two", 0, 0, first.snapshot)
        assertEquals(0, second.snapshot.volume)
        assertFalse(second.snapshot.muted)
        second.accept("""{"event":"property-change","name":"volume","data":62}""")
        val third = MpvPlaybackState("three", 0, 0, second.snapshot)
        assertEquals(62, third.snapshot.volume)
    }

    @Test fun initialVolumeDefaultsAndClampingRemainSafe() {
        assertEquals(100, state().snapshot.volume)
        assertFalse(state().snapshot.muted)
        assertEquals(100, MpvPlaybackState("a", 0, 0, PlayerSnapshot(volume = 150)).snapshot.volume)
        assertEquals(0, MpvPlaybackState("b", 0, 0, PlayerSnapshot(volume = -5)).snapshot.volume)
    }

    @Test fun disabledTracksRestoreWithValidCommandLineOptions() {
        val state = state()
        state.accept("""{"event":"property-change","name":"sid","data":false}""")
        state.accept("""{"event":"property-change","name":"aid","data":2}""")
        assertEquals("no", state.subtitleId)
        assertEquals("2", state.audioId)
        listOf("null", "true", "{}", "-1").forEach { value ->
            state.accept("""{"event":"property-change","name":"sid","data":$value}""")
        }
        assertEquals("no", state.subtitleId)
        state.beginAttempt(paused = true)
        assertEquals("no", state.subtitleId)
        assertEquals("2", state.audioId)
    }

    @Test fun malformedEventsDoNotDiscardLastGoodState() {
        val state = state()
        state.accept("""{"event":"property-change","name":"time-pos","data":12.5}""")
        listOf("not json", "[]", """{"event":{}}""", """{"event":"property-change","name":"time-pos","data":{}}""").forEach(state::accept)
        assertEquals(12500, state.snapshot.positionMs)
        assertNull(state.snapshot.error)
    }

    @Test fun tracksPreserveJapaneseAndEscapedNames() {
        val state = state()
        state.accept("""{"event":"property-change","name":"track-list","data":[{"type":"audio","id":1,"title":"日本語 \"主音声\"","lang":"ja"},{"type":"sub","id":2,"lang":"en"},{"type":"video","id":3},null]}""")
        assertEquals("日本語 \"主音声\"", state.snapshot.audioTracks.single().label)
        assertEquals("ja", state.snapshot.audioTracks.single().language)
        assertEquals("2", state.snapshot.subtitleTracks.single().id)
    }

    @Test fun displayRatioUsesAspectCorrectedDimensionsAndRotation() {
        val state = state()
        state.accept("""{"event":"property-change","name":"video-out-params","data":{"w":720,"h":576,"dw":1024,"dh":576}}""")
        assertEquals(16f / 9f, state.snapshot.videoAspectRatio)
        state.accept("""{"event":"property-change","name":"video-out-params","data":{"dw":1920,"dh":1080,"rotate":90}}""")
        assertEquals(9f / 16f, state.snapshot.videoAspectRatio)
        state.accept("""{"event":"property-change","name":"video-out-params","data":{"dw":1920,"dh":0}}""")
        assertEquals(9f / 16f, state.snapshot.videoAspectRatio)
    }

    @Test fun bufferingIsNotPlayingAndEofCanResumeAfterSeek() {
        val state = state()
        state.accept("""{"event":"property-change","name":"pause","data":false}""")
        assertFalse(state.snapshot.isPlaying)
        state.accept("""{"event":"file-loaded"}""")
        assertTrue(state.snapshot.isPlaying)
        state.accept("""{"event":"property-change","name":"eof-reached","data":true}""")
        assertTrue(state.snapshot.ended)
        assertFalse(state.snapshot.isPlaying)
        state.accept("""{"event":"property-change","name":"eof-reached","data":false}""")
        assertTrue(state.snapshot.isPlaying)
    }

    @Test fun decodeErrorIsNotSuccessfulCompletion() {
        val state = state()
        state.accept("""{"event":"end-file","reason":"error"}""")
        assertNotNull(state.snapshot.error)
        assertFalse(state.snapshot.ended)
        state.accept("""{"event":"property-change","name":"pause","data":false}""")
        assertFalse(state.snapshot.isPlaying)
    }

    @Test fun emptyVideoEofRemainsAnErrorAcrossBothEofEvents() {
        val state = state()
        state.accept("""{"event":"file-loaded"}""")
        state.accept("""{"event":"property-change","name":"eof-reached","data":true}""") { true }
        state.accept("""{"event":"end-file","reason":"eof"}""")
        assertNotNull(state.snapshot.error)
        assertFalse(state.snapshot.ended)
    }

    @Test fun shortReadRequiresDemuxerErrorAndEarlyEndInTheSameAttempt() {
        val state = state()
        fun finish(positionMs: Long) {
            state.accept("""{"event":"property-change","name":"duration","data":122.599}""")
            state.accept("""{"event":"property-change","name":"time-pos","data":${positionMs / 1000.0}}""")
            state.accept("""{"event":"property-change","name":"eof-reached","data":true}""")
        }
        val readError = """{"event":"log-message","prefix":"ffmpeg/demuxer","level":"error"}"""
        state.accept(readError)
        finish(15_215)
        assertNotNull(state.snapshot.error)
        assertFalse(state.snapshot.ended)

        state.beginAttempt(false)
        finish(15_215)
        assertTrue(state.snapshot.ended)
        state.beginAttempt(false)
        state.accept(readError)
        finish(122_511)
        assertTrue(state.snapshot.ended)
        assertNull(state.snapshot.error)
    }

    @Test fun decodedFrameAtZeroIsEnoughForNormalCompletion() {
        val state = state()
        state.accept("""{"event":"property-change","name":"video-dec-params","data":{"w":64,"h":64}}""")
        state.accept("""{"event":"property-change","name":"video-dec-params"}""")
        state.accept("""{"event":"end-file","reason":"eof"}""") { true }
        assertTrue(state.snapshot.ended)
        assertNull(state.snapshot.error)
        state.beginAttempt(false)
        state.accept("""{"event":"end-file","reason":"eof"}""") { true }
        assertNotNull(state.snapshot.error)
    }

    @Test fun restartRetainsPositionAndVolumeButWaitsForNewFileLoaded() {
        val state = state()
        state.accept("""{"event":"file-loaded"}""")
        state.accept("""{"event":"property-change","name":"time-pos","data":40}""")
        state.accept("""{"event":"property-change","name":"volume","data":30}""")
        state.beginAttempt(paused = true)
        assertFalse(state.loaded)
        assertFalse(state.snapshot.isPlaying)
        assertEquals(40000, state.snapshot.positionMs)
        assertEquals(30, state.snapshot.volume)
        state.accept("""{"event":"file-loaded"}""")
        assertFalse(state.snapshot.isPlaying)
    }
}
