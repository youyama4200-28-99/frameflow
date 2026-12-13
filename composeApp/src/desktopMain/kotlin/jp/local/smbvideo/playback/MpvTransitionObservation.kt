package jp.local.smbvideo.playback

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** Tracks a single mpv process on the owner's monotonic clock. Emits no media metadata. */
internal class MpvTransitionObservation(private val report: (String, Long) -> Unit) {
    private var lastPosition: Double? = null
    private var lastAdvanceMs: Long? = null
    private var seeking = false
    private var awaitAdvanceAfterSeek = false
    private var videoOutputSeen = false

    fun accept(line: String, receivedMs: Long) {
        val event = runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return
        fun value(key: String) = event[key] as? JsonPrimitive
        when (value("event")?.contentOrNull) {
            "file-loaded" -> report("file-loaded", receivedMs)
            "seek" -> seekStarted()
            "playback-restart" -> {
                seeking = false
                report("playback-restart", receivedMs)
            }
            "end-file" -> when (value("reason")?.contentOrNull) {
                "eof" -> report("end-eof", receivedMs)
                "error" -> report("end-error", receivedMs)
                "stop" -> report("end-stop", receivedMs)
                else -> report("end-other", receivedMs)
            }
            "property-change" -> when (value("name")?.contentOrNull) {
                "eof-reached" -> if (value("data")?.booleanOrNull == true) report("eof-reached", receivedMs)
                "time-pos" -> value("data")?.doubleOrNull
                    ?.takeIf { it.isFinite() && it >= 0 && !seeking }
                    ?.let { observePosition(it, receivedMs) }
                "video-out-params" -> if (!videoOutputSeen && event["data"] is JsonObject) {
                    videoOutputSeen = true
                    report("video-output-configured", receivedMs)
                }
            }
        }
    }

    private fun observePosition(position: Double, receivedMs: Long) {
        val previous = lastPosition
        lastPosition = position
        // Ignore tiny clock jitter and the first value after start or a seek.
        if (previous == null || position - previous <= 0.001) return
        if (lastAdvanceMs == null) report("first-position-advance", receivedMs)
        if (awaitAdvanceAfterSeek) {
            report("position-advance-after-seek", receivedMs)
            awaitAdvanceAfterSeek = false
        }
        lastAdvanceMs = receivedMs
    }

    fun seekStarted() {
        seeking = true
        awaitAdvanceAfterSeek = true
        lastPosition = null
    }

    fun finish(reason: String, stoppedMs: Long) {
        lastAdvanceMs?.let { report("last-position-advance", it) }
        report(reason, stoppedMs)
    }
}
