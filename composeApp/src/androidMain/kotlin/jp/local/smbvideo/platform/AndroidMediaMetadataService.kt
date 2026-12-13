package jp.local.smbvideo.platform

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import jp.local.smbvideo.smb.SmbCredentials
import jp.local.smbvideo.domain.isBlankThumbnailFrame
import java.io.File
import java.io.RandomAccessFile
import java.net.URI

internal object MediaMetadataProtocol {
    const val IDENTIFY = 1
    const val IDENTITY = 2
    const val INSPECT = 3
    const val RESULT = 4
    const val PROGRESS = 5
    const val ANALYSIS_TIMEOUT_MS = 90_000L
    const val REQUEST_TIMEOUT_MS = 20_000L
    const val WATCHDOG_TIMEOUT_MS = 25_000L
}

/** Runs only in :media_metadata. The main app and playback do not load this decoder. */
class AndroidMediaMetadataService : Service() {
    private var busy = false
    private val handler = Handler(Looper.getMainLooper()) { message ->
        handleRequest(message)
        true
    }
    private val endpoint = Messenger(handler)

    override fun onBind(intent: Intent): IBinder = endpoint.binder

    private fun handleRequest(message: Message) {
        val reply = message.replyTo ?: return
        when (message.what) {
            MediaMetadataProtocol.IDENTIFY ->
                respond(reply, Message.obtain(null, MediaMetadataProtocol.IDENTITY, Process.myPid(), 0))
            MediaMetadataProtocol.INSPECT -> {
                if (busy) {
                    respond(reply, Message.obtain(null, MediaMetadataProtocol.RESULT))
                    return
                }
                busy = true
                val request = Bundle(message.data)
                // Also exits when the client dies while the native decoder is stuck.
                val watchdog = Runnable { Process.killProcess(Process.myPid()) }
                val analyzing = request.getBoolean("highlights")
                handler.postDelayed(watchdog, if (analyzing) MediaMetadataProtocol.ANALYSIS_TIMEOUT_MS + 5_000L
                    else MediaMetadataProtocol.WATCHDOG_TIMEOUT_MS)
                Thread({
                    val result = try {
                        if (analyzing) openSource(request).use { source ->
                            analyzeHighlightFrames(source, request.getBoolean("keyframesOnly")) { index, total ->
                                respond(reply, Message.obtain(null, MediaMetadataProtocol.PROGRESS, index, total))
                            }
                        } else readMetadata(request)
                    } catch (_: Exception) {
                        Bundle()
                    }
                    handler.post {
                        handler.removeCallbacks(watchdog)
                        busy = false
                        respond(reply, Message.obtain(null, MediaMetadataProtocol.RESULT).apply { data = result })
                    }
                }, "frameflow-media-metadata").start()
            }
        }
    }

    private fun respond(client: Messenger, message: Message) {
        try { client.send(message) } catch (_: RemoteException) { /* Client no longer needs the result. */ }
    }

    private fun openSource(request: Bundle): MediaDataSource {
        val uri = requireNotNull(request.getString("uri"))
        return if (uri.startsWith("smb://", true)) {
            SmbRandomMediaDataSource(uri, SmbCredentials(
                requireNotNull(request.getString("user")),
                requireNotNull(request.getString("password")),
                requireNotNull(request.getString("domain")),
            ))
        } else {
            val fileUri = URI(uri)
            require(fileUri.scheme.equals("file", true))
            LocalMetadataSource(File(fileUri))
        }
    }

    private fun readMetadata(request: Bundle): Bundle {
        val temporaryName = requireNotNull(request.getString("thumbnail"))
        require(temporaryName.startsWith("pending-android-thumb-") && temporaryName == File(temporaryName).name)
        val result = openSource(request).use { source ->
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(source)
                Bundle().apply {
                    putBoolean("ok", true)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                        ?.let { putLong("duration", it) }
                    val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()?.takeIf { it > 0 }
                    val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()?.takeIf { it > 0 }
                    width?.let { putInt("width", it) }
                    height?.let { putInt("height", it) }
                    putString("mime", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.take(128))
                    if (request.getBoolean("captureThumbnail") && Build.VERSION.SDK_INT >= 27 && width != null && height != null) {
                        try {
                            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                            val (targetWidth, targetHeight) = thumbnailSize(width, height, rotation)
                            val opening = retriever.getScaledFrameAtTime(
                                1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, targetWidth, targetHeight,
                            )
                            opening?.let { first ->
                                var frame: Bitmap = first
                                try {
                                    if (isBlankThumbnailFrame(frame.width, frame.height, frame::getPixel) && getLong("duration") > 1_000) {
                                        val duration = getLong("duration")
                                        val atThreeQuarters = duration / 4 * 3 + duration % 4 * 3 / 4
                                        val candidates = listOf(minOf(3_000L, duration - 1), minOf(atThreeQuarters, duration - 1))
                                            .filter { it != 1_000L }.distinct()
                                        for (timeMs in candidates) {
                                            val later = try {
                                                retriever.getScaledFrameAtTime(timeMs * 1_000, MediaMetadataRetriever.OPTION_CLOSEST,
                                                    targetWidth, targetHeight)
                                            } catch (_: RuntimeException) { null }
                                            if (later != null && later !== frame) {
                                                if (isBlankThumbnailFrame(later.width, later.height, later::getPixel)) later.recycle()
                                                else { frame.recycle(); frame = later; break }
                                            }
                                        }
                                    }
                                    putBoolean("hasThumbnail", File(cacheDir, temporaryName).outputStream().use {
                                        frame.compress(Bitmap.CompressFormat.JPEG, 90, it)
                                    })
                                } finally { frame.recycle() }
                            }
                        } catch (_: Exception) { /* Metadata remains useful if preview decoding fails. */ }
                    }
                }
            } finally { retriever.release() }
        }
        try {
            openSource(request).use { source -> readTracks(source, result) }
        } catch (_: Exception) { /* Tracks are optional. */ }
        return result
    }

    private fun readTracks(source: MediaDataSource, result: Bundle) {
        val audio = arrayListOf<Bundle>()
        val subtitles = arrayListOf<Bundle>()
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(source)
            for (index in 0 until extractor.trackCount.coerceAtMost(128)) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                val target = when {
                    mime.startsWith("audio/") -> audio
                    mime.startsWith("text/") || mime.contains("subtitle") -> subtitles
                    else -> continue
                }
                target += Bundle().apply {
                    putString("id", index.toString())
                    putString("label", mime.substringAfter('/').take(128))
                    putString("language", format.getString(MediaFormat.KEY_LANGUAGE)?.take(128))
                }
            }
            result.putParcelableArrayList("audio", audio)
            result.putParcelableArrayList("subtitles", subtitles)
        } finally { extractor.release() }
    }
}

internal fun thumbnailSize(width: Int, height: Int, rotation: Int): Pair<Int, Int> {
    require(width > 0 && height > 0)
    val displayWidth = if (rotation % 180 == 0) width else height
    val displayHeight = if (rotation % 180 == 0) height else width
    val scale = minOf(1.0, 640.0 / maxOf(displayWidth, displayHeight))
    return kotlin.math.round(displayWidth * scale).toInt().coerceAtLeast(1) to
        kotlin.math.round(displayHeight * scale).toInt().coerceAtLeast(1)
}

private class LocalMetadataSource(file: File) : MediaDataSource() {
    private val input = RandomAccessFile(file, "r")

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        input.seek(position)
        return input.read(buffer, offset, size)
    }

    override fun getSize(): Long = input.length()
    override fun close() = input.close()
}
