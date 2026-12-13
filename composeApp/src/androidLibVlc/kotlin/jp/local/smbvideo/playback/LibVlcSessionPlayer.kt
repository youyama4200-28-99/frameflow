package jp.local.smbvideo.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import jp.local.smbvideo.smb.SmbCredentials
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.util.UUID
import java.util.concurrent.Executors

/** Experimental service player. All Media3 and LibVLC calls are confined to the main looper. */
@UnstableApi
internal fun createLibVlcPlayer(context: Context, credentials: (String) -> SmbCredentials): Player? =
    runCatching { LibVlcSessionPlayer(context.applicationContext, credentials) }.getOrNull()

@UnstableApi
internal fun createLibVlcVideoView(player: Player, context: Context): View? =
    (player as? LibVlcSessionPlayer)?.createVideoView(context)

@UnstableApi
private class LibVlcSessionPlayer(
    private val context: Context,
    private val credentials: (String) -> SmbCredentials,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private data class Entry(val uid: String, val item: MediaItem)
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val lib = LibVLC(context, arrayListOf("--no-video-title-show"))
    private val vlc = MediaPlayer(lib)
    private var proxy: SmbPlaybackProxy? = null
    private var entries = mutableListOf<Entry>()
    private var index = 0
    private var ready = false
    private var play = false
    private var state = Player.STATE_IDLE
    private var failure: PlaybackException? = null
    private var position = 0L
    private var duration = C.TIME_UNSET
    private var videoSize = VideoSize.UNKNOWN
    private var pendingSeek = C.TIME_UNSET
    private var output: Any? = null
    private var videoLayout: VLCVideoLayout? = null
    private var vol = 1f
    @Volatile private var generation = 0L
    @Volatile private var released = false
    private val commands = Player.Commands.Builder().addAll(
        Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP, Player.COMMAND_RELEASE,
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE,
        Player.COMMAND_GET_METADATA, Player.COMMAND_GET_VOLUME, Player.COMMAND_SET_VOLUME,
        Player.COMMAND_SET_VIDEO_SURFACE, Player.COMMAND_SET_MEDIA_ITEM,
        Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
    ).build()

    override fun getState(): State {
        val list = entries.mapIndexed { i, entry ->
            MediaItemData.Builder(entry.uid).setMediaItem(entry.item).setIsSeekable(true)
                .setDurationUs(if (i == index && duration != C.TIME_UNSET) duration * 1000 else C.TIME_UNSET).build()
        }
        return State.Builder().setAvailableCommands(commands).setPlaylist(list)
            .setCurrentMediaItemIndex(if (list.isEmpty()) C.INDEX_UNSET else index)
            .setPlayWhenReady(play, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(state).setPlayerError(failure).setVolume(vol).setVideoSize(videoSize)
            .setContentPositionMs(PositionSupplier { if (ready && state == Player.STATE_READY) vlc.time.coerceAtLeast(0) else position })
            .build()
    }

    private fun done(): ListenableFuture<*> = Futures.immediateVoidFuture()
    private fun update() { if (!released) invalidateState() }
    private fun closeMedia() {
        generation++
        runCatching { vlc.setEventListener(null) }
        runCatching { vlc.stop() }
        runCatching { vlc.media = null }
        val oldProxy = proxy
        proxy = null
        runCatching { oldProxy?.close() }
        ready = false
    }
    private fun reportFailure(message: String) {
        closeMedia()
        failure = PlaybackException(message, null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        play = false; ready = false; state = Player.STATE_IDLE
        update()
    }
    private fun openCurrent(start: Long) {
        closeMedia()
        position = start.coerceAtLeast(0); duration = C.TIME_UNSET; videoSize = VideoSize.UNKNOWN; failure = null
        if (entries.isEmpty()) { state = Player.STATE_IDLE; update(); return }
        state = Player.STATE_BUFFERING
        pendingSeek = position
        val item = entries[index].item
        val uri = item.localConfiguration?.uri
        if (uri == null) { reportFailure("Media URI is missing"); return }
        val token = generation
        update()
        if (uri.scheme.equals("smb", true)) {
            io.execute {
                if (released || generation != token) return@execute
                val result = runCatching { SmbPlaybackProxy.open(context, uri.toString()) { credentials(uri.toString()) } }
                main.post {
                    if (released || generation != token) { runCatching { result.getOrNull()?.close() }; return@post }
                    result.fold({ p ->
                        proxy = p
                        runCatching { startMedia(Media(lib, p.descriptor.fileDescriptor), token) }
                            .onFailure { reportFailure("Could not open media") }
                    },
                        { reportFailure("Could not open media") })
                }
            }
        } else if (uri.scheme.equals("file", true) || uri.scheme.equals("content", true)) {
            val vlcUri = if (uri.scheme.equals("file", true)) {
                android.net.Uri.fromFile(java.io.File(requireNotNull(uri.path)))
            } else uri
            runCatching { startMedia(Media(lib, vlcUri), token) }.onFailure { reportFailure("Could not open media") }
        } else {
            reportFailure("Unsupported media URI")
        }
    }
    private fun startMedia(media: Media, token: Long) {
        vlc.setEventListener { event ->
            main.post {
                if (released || token != generation) return@post
                when (event.type) {
                    MediaPlayer.Event.Playing -> {
                        ready = true; state = Player.STATE_READY
                        if (pendingSeek != C.TIME_UNSET) { vlc.setTime(pendingSeek); pendingSeek = C.TIME_UNSET }
                        if (!play) vlc.pause()
                    }
                    MediaPlayer.Event.TimeChanged -> {
                        position = event.timeChanged.coerceAtLeast(0)
                        if (videoSize == VideoSize.UNKNOWN) readVideoSize()
                    }
                    MediaPlayer.Event.Vout -> readVideoSize()
                    MediaPlayer.Event.LengthChanged -> duration = event.lengthChanged.takeIf { it > 0 } ?: C.TIME_UNSET
                    MediaPlayer.Event.EncounteredError -> { reportFailure("Playback failed"); return@post }
                    MediaPlayer.Event.EndReached -> {
                        if (proxy?.readFailed == true) { reportFailure("Media read failed"); return@post }
                        if (index + 1 < entries.size) { index++; openCurrent(0); return@post }
                        state = Player.STATE_ENDED; ready = false
                    }
                }
                update()
            }
        }
        try { vlc.media = media } finally { media.release() }
        vlc.play()
    }
    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        play = playWhenReady
        if (state == Player.STATE_ENDED && play) openCurrent(0)
        else if (ready) { if (play) vlc.play() else vlc.pause() }
        update(); return done()
    }
    override fun handlePrepare(): ListenableFuture<*> { if (state == Player.STATE_IDLE && entries.isNotEmpty()) openCurrent(position); return done() }
    override fun handleStop(): ListenableFuture<*> { closeMedia(); state = Player.STATE_IDLE; position = 0; failure = null; update(); return done() }
    override fun handleRelease(): ListenableFuture<*> {
        closeMedia(); released = true; io.shutdown()
        runCatching { detachVideoOutput() }
        runCatching { vlc.release() }
        runCatching { lib.release() }
        return done()
    }
    override fun handleSetVolume(volume: Float): ListenableFuture<*> { vol = volume; vlc.volume = (volume * 100).toInt(); update(); return done() }
    override fun handleSetMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        closeMedia(); entries = mediaItems.map { Entry(UUID.randomUUID().toString(), it) }.toMutableList()
        index = if (entries.isEmpty()) 0 else startIndex.takeIf { it in entries.indices } ?: 0
        position = startPositionMs.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0
        duration = C.TIME_UNSET; state = Player.STATE_IDLE; failure = null; update(); return done()
    }
    override fun handleAddMediaItems(index: Int, mediaItems: List<MediaItem>): ListenableFuture<*> {
        entries.addAll(index, mediaItems.map { Entry(UUID.randomUUID().toString(), it) })
        if (entries.size > mediaItems.size && index <= this.index) this.index += mediaItems.size
        update(); return done()
    }
    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        val wasCurrent = index in fromIndex until toIndex
        entries.subList(fromIndex, toIndex).clear()
        if (entries.isEmpty()) { closeMedia(); index = 0; state = Player.STATE_IDLE; position = 0 }
        else if (wasCurrent) { index = fromIndex.coerceAtMost(entries.lastIndex); if (state != Player.STATE_IDLE) openCurrent(0) else position = 0 }
        else if (index >= toIndex) index -= toIndex - fromIndex
        update(); return done()
    }
    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (entries.isEmpty()) return done()
        val destination = mediaItemIndex.coerceIn(entries.indices)
        val target = if (positionMs == C.TIME_UNSET) 0 else positionMs.coerceAtLeast(0)
        if (destination != index) { index = destination; openCurrent(target) }
        else if (ready) { position = target; vlc.setTime(target) } else { position = target; pendingSeek = target }
        update(); return done()
    }
    override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> {
        if (videoLayout != null || videoOutput is Surface && !videoOutput.isValid) return done()
        val vout = vlc.getVLCVout()
        if (vout.areViewsAttached()) vout.detachViews()
        when (videoOutput) {
            is Surface -> vout.setVideoSurface(videoOutput, null)
            is SurfaceHolder -> vout.setVideoSurface(videoOutput.surface, videoOutput)
            is SurfaceView -> vout.setVideoView(videoOutput)
            is TextureView -> vout.setVideoView(videoOutput)
            else -> return done()
        }
        output = videoOutput
        vout.attachViews { _, _, _, visibleWidth, visibleHeight, sarNum, sarDen ->
            main.post {
                if (!released && output === videoOutput && visibleWidth > 0 && visibleHeight > 0) {
                    val ratio = if (sarNum > 0 && sarDen > 0) sarNum.toFloat() / sarDen else 1f
                    videoSize = VideoSize(visibleWidth, visibleHeight, ratio)
                    update()
                }
            }
        }
        return done()
    }
    override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> {
        if (videoLayout == null && (videoOutput == null || output === videoOutput)) detachVideoOutput()
        return done()
    }

    fun createVideoView(context: Context): View = VLCVideoLayout(context).apply {
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                if (released) return
                detachVideoOutput()
                videoLayout = this@apply
                vlc.attachViews(this@apply, null, false, false)
            }

            override fun onViewDetachedFromWindow(view: View) {
                if (!released && videoLayout === this@apply) detachVideoOutput()
            }
        })
    }

    private fun detachVideoOutput() {
        if (videoLayout != null) vlc.detachViews() else vlc.getVLCVout().detachViews()
        videoLayout = null
        output = null
    }

    private fun readVideoSize() {
        val track = vlc.currentVideoTrack ?: return
        if (track.width <= 0 || track.height <= 0) return
        val ratio = if (track.sarNum > 0 && track.sarDen > 0) track.sarNum.toFloat() / track.sarDen else 1f
        videoSize = VideoSize(track.width, track.height, ratio)
    }
}
