package jp.local.smbvideo.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import jp.local.smbvideo.data.InspectedMedia
import jp.local.smbvideo.data.HighlightAnalyzer
import jp.local.smbvideo.domain.HighlightSegment
import jp.local.smbvideo.data.MediaInspector
import jp.local.smbvideo.domain.MediaTechnicalMetadata
import jp.local.smbvideo.domain.MediaTrack
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

internal class MediaMetadataTimeout : IOException("Video metadata decoding timed out")
internal class MediaMetadataWorkerDisconnected : IOException("Video metadata process stopped")
internal class HighlightDecodeFailure(val stage: String, val decoderType: String) : IOException("Highlight decoding failed")

internal class AndroidMediaInspector(
    context: Context,
    private val timeoutMs: Long = MediaMetadataProtocol.REQUEST_TIMEOUT_MS,
) : MediaInspector, HighlightAnalyzer {
    private val app = context.applicationContext

    override suspend fun inspect(video: VideoAsset, credentials: SmbCredentials?): InspectedMedia =
        inspectInternal(video, credentials, null)

    internal suspend fun captureThumbnail(video: VideoAsset, credentials: SmbCredentials?, destination: File): Boolean =
        inspectInternal(video, credentials, destination).metadata.thumbnailPath != null

    override suspend fun analyze(video: VideoAsset, credentials: SmbCredentials?,
        onProgress: (Int, Int) -> Unit): List<HighlightSegment> = activeInspection.withLock {
        val data = sourceRequest(video, credentials).apply { putBoolean("highlights", true) }
        var reported = 0
        val progress: (Int, Int) -> Unit = { index, count ->
            if (index > reported) { reported = index; onProgress(index, count) }
        }
        val result = withTimeout(MediaMetadataProtocol.ANALYSIS_TIMEOUT_MS) {
            try {
                request(data, MediaMetadataProtocol.ANALYSIS_TIMEOUT_MS, progress)
            } catch (_: MediaMetadataWorkerDisconnected) {
                // Android can reclaim the worker under memory pressure. Rebind once
                // and request fewer frames within the original deadline.
                data.putBoolean("keyframesOnly", true)
                request(data, MediaMetadataProtocol.ANALYSIS_TIMEOUT_MS, progress)
            }
        }
        if (!result.getBoolean("ok")) throw HighlightDecodeFailure(
            result.getString("stage") ?: "open", result.getString("type") ?: "unknown")
        val starts = requireNotNull(result.getLongArray("starts"))
        val ends = requireNotNull(result.getLongArray("ends"))
        starts.indices.map { HighlightSegment(starts[it], ends[it], "映像解析の候補 ${it + 1}") }
    }

    private fun sourceRequest(video: VideoAsset, credentials: SmbCredentials?) = Bundle().apply {
        putString("uri", video.uri)
        credentials?.let {
            putString("user", it.username)
            putString("password", it.password)
            putString("domain", it.domain)
        }
    }

    private suspend fun inspectInternal(video: VideoAsset, credentials: SmbCredentials?, destination: File?): InspectedMedia =
        activeInspection.withLock {
            withContext(Dispatchers.IO) {
                val smb = video.uri.startsWith("smb://", true)
                if ((smb && credentials == null) || (!smb && !video.uri.startsWith("file:", true))) {
                    return@withContext InspectedMedia()
                }
                val staging = File.createTempFile("pending-android-thumb-", ".jpg", app.cacheDir)
                try {
                    val result = request(sourceRequest(video, credentials).apply {
                        putString("thumbnail", staging.name)
                        putBoolean("captureThumbnail", destination != null)
                    })
                    if (!result.getBoolean("ok")) throw IOException("Video metadata could not be decoded")
                    val thumbnail = if (destination != null && result.getBoolean("hasThumbnail") && staging.length() > 0L) {
                        staging.copyTo(destination, overwrite = true)
                        destination.absolutePath
                    } else null
                    InspectedMedia(
                        result.getLong("duration").takeIf { it > 0 },
                        MediaTechnicalMetadata(
                            width = result.getInt("width").takeIf { it > 0 },
                            height = result.getInt("height").takeIf { it > 0 },
                            videoCodec = result.getString("mime"),
                            audioTracks = result.readTracks("audio"),
                            subtitleTracks = result.readTracks("subtitles"),
                            thumbnailPath = thumbnail,
                        ),
                    )
                } finally {
                    // The decoder never publishes its own output. A partial file stays private.
                    staging.delete()
                }
            }
        }

    private suspend fun request(data: Bundle, deadlineMs: Long = timeoutMs,
        onProgress: (Int, Int) -> Unit = { _, _ -> }): Bundle = withContext(Dispatchers.Main.immediate) {
        val identity = CompletableDeferred<Int>()
        val result = CompletableDeferred<Bundle>()
        val disconnected = CompletableDeferred<Unit>()
        var closing = false
        val replies = Messenger(Handler(Looper.getMainLooper()) { message ->
            when (message.what) {
                MediaMetadataProtocol.IDENTITY -> identity.complete(message.arg1)
                MediaMetadataProtocol.RESULT -> result.complete(message.data)
                MediaMetadataProtocol.PROGRESS -> if (!closing && !result.isCompleted) onProgress(message.arg1, message.arg2)
            }
            true
        })
        var binder: IBinder? = null
        var workerPid = 0
        var started = false
        var replied = false
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                if (closing) return
                binder = service
                try {
                    Messenger(service).send(Message.obtain(null, MediaMetadataProtocol.IDENTIFY).apply {
                        replyTo = replies
                    })
                } catch (_: RemoteException) {
                    fail()
                }
            }

            override fun onServiceDisconnected(name: ComponentName) = fail()
            override fun onBindingDied(name: ComponentName) = fail()
            override fun onNullBinding(name: ComponentName) = fail()

            private fun fail() {
                binder = null
                disconnected.complete(Unit)
                identity.completeExceptionally(MediaMetadataWorkerDisconnected())
                result.completeExceptionally(MediaMetadataWorkerDisconnected())
            }
        }
        try {
            check(app.bindService(
                Intent(app, AndroidMediaMetadataService::class.java), connection, Context.BIND_AUTO_CREATE,
            )) { "Could not bind video metadata process" }
            withTimeoutOrNull(deadlineMs) {
                workerPid = identity.await()
                check(workerPid > 0 && workerPid != Process.myPid()) { "Metadata decoder must be in its own process" }
                val worker = binder ?: throw MediaMetadataWorkerDisconnected()
                try {
                    Messenger(worker).send(Message.obtain(null, MediaMetadataProtocol.INSPECT).apply {
                        replyTo = replies
                        this.data = data
                    })
                } catch (_: RemoteException) {
                    throw MediaMetadataWorkerDisconnected()
                }
                started = true
                result.await().also { replied = true }
            } ?: throw MediaMetadataTimeout()
        } finally {
            closing = true
            try {
                if (started && !replied && binder?.isBinderAlive == true) {
                    Process.killProcess(workerPid)
                    // Do not release the inspection lock until the old connection has shut down.
                    withContext(NonCancellable) { withTimeoutOrNull(1_500) { disconnected.await() } }
                }
            } finally {
                runCatching { app.unbindService(connection) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun Bundle.readTracks(key: String): List<MediaTrack> =
        getParcelableArrayList<Bundle>(key).orEmpty().mapNotNull {
            val id = it.getString("id") ?: return@mapNotNull null
            val label = it.getString("label") ?: return@mapNotNull null
            MediaTrack(id, label, it.getString("language"))
        }

    private companion object {
        val activeInspection = Mutex()
    }
}
