package jp.local.smbvideo.playback

import jp.local.smbvideo.domain.MediaTrack
import kotlinx.serialization.json.*

/** One playback session's state; malformed IPC events never tear down the reader. */
internal class MpvPlaybackState(
    videoId: String, positionMs: Long, durationMs: Long, previousPlayback: PlayerSnapshot? = null,
) {
    // Loudness belongs to the player, while progress, errors and track IDs belong
    // to a particular file. Never copy the entire previous snapshot to a new file.
    @Volatile var snapshot = PlayerSnapshot(
        videoId = videoId, positionMs = positionMs, durationMs = durationMs,
        volume = previousPlayback?.volume?.coerceIn(0, 100) ?: 100,
        muted = previousPlayback?.muted ?: false,
    )
        private set
    var loaded = false
        private set
    var audioId: String? = null
        private set
    var subtitleId: String? = null
        private set
    private var paused = false
    private var decodedVideo = false
    private var demuxerError = false
    private var observedDurationMs = 0L
    private var observedPosition = false

    fun fail(message: String) { snapshot = snapshot.copy(error = message, ended = false, isPlaying = false) }
    fun beginAttempt(paused: Boolean) {
        this.paused = paused
        loaded = false
        decodedVideo = false
        demuxerError = false
        observedDurationMs = 0
        observedPosition = false
        snapshot = snapshot.copy(error = null, ended = false, isPlaying = false)
    }

    private fun finishPlayback(emptyVideoAtEof: () -> Boolean) {
        if (snapshot.error != null) return
        if (!decodedVideo && emptyVideoAtEof()) {
            fail("動画のフレームを読み取れませんでした")
        } else if (demuxerError && observedPosition &&
            observedDurationMs - snapshot.positionMs > maxOf(2_000L, observedDurationMs / 20)) {
            fail("動画の読み取りに失敗し、途中で再生が終了しました")
        } else {
            snapshot = snapshot.copy(ended = true, isPlaying = false)
        }
    }

    fun accept(line: String, emptyVideoAtEof: () -> Boolean = { false }): String? = runCatching {
        val event = Json.parseToJsonElement(line) as? JsonObject ?: return null
        fun text(key: String) = (event[key] as? JsonPrimitive)?.contentOrNull
        when (text("event")) {
            "log-message" -> if (text("prefix") == "ffmpeg/demuxer" && text("level") == "error") {
                demuxerError = true
            }
            "client-message" -> return ((event["args"] as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.contentOrNull
            "file-loaded" -> {
                loaded = true
                snapshot = snapshot.copy(error = null, ended = false, isPlaying = !paused)
            }
            "end-file" -> when (text("reason")) {
                "eof" -> finishPlayback(emptyVideoAtEof)
                "error" -> fail("動画を再生できません。接続またはファイルを確認してください")
            }
            "property-change" -> {
                val data = event["data"]
                val scalar = data as? JsonPrimitive
                when (text("name")) {
                    "time-pos" -> scalar?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 }?.let {
                        // IPC may attach after file-loaded. A real position is also proof
                        // that the current file has finished opening.
                        loaded = true
                        observedPosition = true
                        snapshot = snapshot.copy(positionMs = (it * 1000).toLong(),
                            isPlaying = !paused && !snapshot.ended && snapshot.error == null)
                    }
                    "duration" -> scalar?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 }?.let {
                        observedDurationMs = (it * 1000).toLong()
                        snapshot = snapshot.copy(durationMs = observedDurationMs)
                    }
                    "pause" -> scalar?.booleanOrNull?.let {
                        paused = it
                        snapshot = snapshot.copy(isPlaying = loaded && !it && !snapshot.ended && snapshot.error == null)
                    }
                    "volume" -> scalar?.doubleOrNull?.takeIf(Double::isFinite)?.let {
                        snapshot = snapshot.copy(volume = it.toInt().coerceIn(0, 100))
                    }
                    "mute" -> scalar?.booleanOrNull?.let { snapshot = snapshot.copy(muted = it) }
                    "aid" -> trackOption(scalar)?.let { audioId = it }
                    "sid" -> trackOption(scalar)?.let { subtitleId = it }
                    "eof-reached" -> scalar?.booleanOrNull?.let {
                        if (it) finishPlayback(emptyVideoAtEof)
                        else snapshot = snapshot.copy(ended = false, isPlaying = loaded && !paused && snapshot.error == null)
                    }
                    "video-dec-params" -> if (data is JsonObject) decodedVideo = true
                    "video-out-params" -> if (data is JsonObject) {
                        val width = (data["dw"] as? JsonPrimitive)?.intOrNull
                        val height = (data["dh"] as? JsonPrimitive)?.intOrNull
                        val rotation = (data["rotate"] as? JsonPrimitive)?.intOrNull ?: 0
                        videoAspectRatio(width, height, rotation = rotation)?.let {
                            snapshot = snapshot.copy(videoAspectRatio = it)
                        }
                    }
                    "track-list" -> if (data is JsonArray) {
                        val tracks = data.mapNotNull { entry ->
                            val track = entry as? JsonObject ?: return@mapNotNull null
                            fun field(key: String) = (track[key] as? JsonPrimitive)?.contentOrNull
                            val type = field("type")?.takeIf { it == "audio" || it == "sub" } ?: return@mapNotNull null
                            val id = field("id") ?: return@mapNotNull null
                            val language = field("lang")
                            val label = field("title")?.takeIf(String::isNotBlank) ?: language
                                ?: field("codec") ?: "${if (type == "audio") "音声" else "字幕"} $id"
                            type to MediaTrack(id, label, language)
                        }
                        snapshot = snapshot.copy(
                            audioTracks = tracks.filter { it.first == "audio" }.map { it.second },
                            subtitleTracks = tracks.filter { it.first == "sub" }.map { it.second },
                        )
                    }
                }
            }
        }
        null
    }.getOrNull()

    // JSON IPC represents disabled tracks as false; the command-line option
    // requires "no", not "false" (which makes the recovery process fail startup).
    private fun trackOption(value: JsonPrimitive?): String? {
        if (value == JsonPrimitive(false)) return "no"
        return value?.contentOrNull?.takeIf {
            it == "no" || it == "auto" || (it.toLongOrNull()?.let { id -> id > 0 } == true)
        }
    }
}
