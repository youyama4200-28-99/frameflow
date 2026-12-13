package jp.local.smbvideo.playback

import kotlin.test.Test
import kotlin.test.assertEquals

class MpvTransitionObservationTest {
    @Test
    fun reportsOnlyConfirmedProgressAndFixedEvents() {
        val events = mutableListOf<Pair<String, Long>>()
        val observation = MpvTransitionObservation { event, time -> events += event to time }
        observation.accept("""{"event":"file-loaded","path":"private-file"}""", 5)
        observation.accept("""{"event":"property-change","name":"video-out-params","data":null}""", 7)
        observation.accept("""{"event":"property-change","name":"video-out-params","data":{"dw":640}}""", 10)
        observation.accept("""{"event":"property-change","name":"video-out-params","data":{"dw":1280}}""", 11)
        observation.accept(position(5.0), 20)
        observation.accept(position(5.0005), 21)
        observation.accept(position(5.1), 30)
        observation.accept("""{"event":"seek"}""", 40)
        observation.accept(position(50.0), 42)
        observation.accept("""{"event":"playback-restart"}""", 45)
        observation.accept(position(50.0), 48)
        observation.accept(position(50.2), 55)
        observation.accept("""{"event":"property-change","name":"eof-reached","data":false}""", 57)
        observation.accept("""{"event":"property-change","name":"eof-reached","data":true}""", 58)
        observation.accept("""{"event":"end-file","reason":"private-reason"}""", 60)
        observation.finish("stop-request", 65)
        assertEquals(listOf(
            "file-loaded" to 5L, "video-output-configured" to 10L, "first-position-advance" to 30L,
            "playback-restart" to 45L, "position-advance-after-seek" to 55L, "eof-reached" to 58L, "end-other" to 60L,
            "last-position-advance" to 55L, "stop-request" to 65L,
        ), events)
    }

    @Test
    fun isolatedPositionsAndMalformedEventsDoNotEstablishProgress() {
        val events = mutableListOf<String>()
        val observation = MpvTransitionObservation { event, _ -> events += event }
        observation.accept("incomplete", 0)
        observation.accept(position(2.0), 1)
        observation.accept("""{"event":"end-file","reason":"error"}""", 2)
        observation.finish("process-exited", 3)
        assertEquals(listOf("end-error", "process-exited"), events)
    }

    private fun position(seconds: Double) =
        """{"event":"property-change","name":"time-pos","data":$seconds}"""
}
