package jp.local.smbvideo.playback

import android.content.ComponentName
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import jp.local.smbvideo.domain.MediaTrack
import jp.local.smbvideo.domain.HighlightSegment
import jp.local.smbvideo.domain.PlayMode
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.smb.JcifsContextFactory
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
@OptIn(UnstableApi::class)
actual fun PlatformVideoPlayer(
    video: VideoAsset?,
    queue: List<VideoAsset>,
    credentials: SmbCredentials?,
    resumePositionMs: Long,
    command: PlayerCommand?,
    onSnapshot: (PlayerSnapshot) -> Unit,
    modifier: Modifier,
    restartToken: Long,
    onToggleWindowExpanded: () -> Unit,
    onToggleFullscreen: () -> Unit,
    highlights: List<HighlightSegment>,
    isWindowExpanded: Boolean,
    isFullscreen: Boolean,
    backendId: String?,
    onFloatingDrag: (Float, Float) -> Unit,
    discoveryMode: PlayMode,
    discoveryPool: List<VideoAsset>,
) {
    val context = LocalContext.current
    val snapshotCallback by rememberUpdatedState(onSnapshot)
    val currentVideo by rememberUpdatedState(video)
    var preparedInputId by remember { mutableStateOf<String?>(null) }
    var preparedToken by remember { mutableStateOf<Long?>(null) }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var connectionError by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        val future = MediaController.Builder(context,
            SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        var disposed = false
        future.addListener({
            if (!disposed) {
                try { controller = future.get() }
                catch (_: Exception) { connectionError = "再生サービスに接続できません" }
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            controller = null
            MediaController.releaseFuture(future)
        }
    }
    val player = controller
    LaunchedEffect(player, discoveryMode, discoveryPool, restartToken) {
        if (player != null && discoveryMode != PlayMode.STANDARD)
            PlaybackService.updateDiscoveryHighlights(discoveryPool, restartToken)
    }
    LaunchedEffect(player, video?.id, restartToken, discoveryMode) {
        if (player == null || video == null || video.uri.startsWith("demo://")) return@LaunchedEffect
        if (discoveryMode != PlayMode.STANDARD) {
            PlaybackService.startDiscoveryOnce(discoveryMode, discoveryPool, video.id, restartToken)
            preparedInputId = video.id
            preparedToken = restartToken
            return@LaunchedEffect
        }
        // A new Activity starts with generation zero. Let its first snapshot restore
        // the still-running service session before it can replace the playlist.
        if (restartToken == 0L && PlaybackService.discoveryState().first != PlayMode.STANDARD) {
            preparedInputId = video.id
            preparedToken = restartToken
            return@LaunchedEffect
        }
        PlaybackService.stopDiscovery()
        if (player.currentMediaItem?.mediaId == video.id && (preparedToken == null || preparedToken == restartToken)) {
            preparedInputId = video.id
            preparedToken = restartToken
            return@LaunchedEffect
        }
        if (video.uri.startsWith("smb://") && credentials == null) return@LaunchedEffect
        val ordered = queue.filterNot { it.uri.startsWith("demo://") }.toMutableList()
        if (ordered.none { it.id == video.id }) ordered.add(0, video)
        val items = ordered.map {
            MediaItem.Builder().setMediaId(it.id).setUri(it.uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(it.title).build()).build()
        }
        player.setMediaItems(items, ordered.indexOfFirst { it.id == video.id }, resumePositionMs)
        preparedToken = restartToken
        preparedInputId = video.id
        player.prepare()
        player.play()
    }
    LaunchedEffect(player, command?.sequence) {
        if (player == null) return@LaunchedEffect
        if (command == null || PlaybackService.lastUiCommand === command) return@LaunchedEffect
        PlaybackService.lastUiCommand = command
        when (val action = command?.action) {
            is PlayerAction.SetVolume -> player.volume = action.percent.coerceIn(0, 100) / 100f
            PlayerAction.ToggleMute -> player.volume = if (player.volume > 0f) 0f else PlaybackService.lastAudibleVolume
            PlayerAction.PlayPause -> if (player.isPlaying) player.pause() else {
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
            is PlayerAction.SeekBy -> player.seekTo((player.currentPosition + action.deltaMs).coerceAtLeast(0))
            is PlayerAction.SeekTo -> player.seekTo(action.positionMs.coerceAtLeast(0))
            is PlayerAction.SelectAudio -> player.selectTrack(C.TRACK_TYPE_AUDIO, action.trackId)
            is PlayerAction.SelectSubtitle -> if (action.trackId == null) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            } else player.selectTrack(C.TRACK_TYPE_TEXT, action.trackId)
            null -> Unit
        }
    }
    fun publishSnapshot(activePlayer: Player) {
        val tracks = activePlayer.currentTracks.toTrackLists()
        val id = activePlayer.currentMediaItem?.mediaId
        val discovery = PlaybackService.discoveryState()
        val size = activePlayer.videoSize
        if (!id.isNullOrEmpty() && currentVideo != null && currentVideo?.id == preparedInputId) snapshotCallback(PlayerSnapshot(
            positionMs = activePlayer.currentPosition.coerceAtLeast(0),
            durationMs = activePlayer.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0,
            isPlaying = activePlayer.isPlaying, audioTracks = tracks.audio, subtitleTracks = tracks.subtitles,
            error = PlaybackService.failure.value ?: activePlayer.playerError?.let { "再生できません（" + it.errorCodeName + "）" },
            videoId = id, ended = activePlayer.playbackState == Player.STATE_ENDED,
            volume = (activePlayer.volume * 100).roundToInt(), muted = activePlayer.volume == 0f,
            discoveryMode = discovery.first, discoveryPool = discovery.second, discoveryToken = discovery.third,
            videoAspectRatio = videoAspectRatio(size.width, size.height, size.pixelWidthHeightRatio),
        ))
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = publishSnapshot(player)
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    LaunchedEffect(player) {
        if (player == null) return@LaunchedEffect
        while (true) {
            publishSnapshot(player)
            delay(1_000)
        }
    }
    if (player == null || player.currentMediaItem == null && (video == null || video.uri.startsWith("demo://"))) {
        Box(modifier.background(Color(0xFF17233A)), contentAlignment = Alignment.Center) {
            Text(connectionError ?: if (video?.uri?.startsWith("demo://") == true) "SMB共有を接続すると再生できます" else "動画を選択してください")
        }
    } else {
        AndroidView(
            factory = { viewContext ->
                val view = PlaybackService.createVideoView(viewContext) ?: PlayerView(viewContext).apply {
                    this.player = player
                    // Compose owns the only controller. Native controls must stay off in every mode.
                    useController = false
                }
                view.addOnLayoutChangeListener { layout, _, _, _, _, _, _, _, _ ->
                    val bounds = android.graphics.Rect()
                    if (layout.getGlobalVisibleRect(bounds)) (context as? jp.local.smbvideo.MainActivity)?.updatePlayerBounds(bounds)
                }
                view
            },
            update = { if (it is PlayerView) { it.player = player; it.useController = false; it.hideController() } },
            onRelease = { if (it is PlayerView) it.player = null },
            modifier = modifier,
        )
    }
}

actual fun platformPlaybackBackendOptions(): List<PlaybackBackendOption> = listOf(
    PlaybackBackendOption("media3", "Android Media3", true, "Android標準の再生エンジン"),
)

actual fun platformSelectedPlaybackBackend(): String = "media3"
actual fun platformSelectPlaybackBackend(id: String): Boolean = id == "media3"
actual fun platformConfigureMpvRuntime(): Boolean = false

actual fun platformEpochMillis(): Long = System.currentTimeMillis()
actual fun platformDayKey(): Long = java.time.LocalDate.now().toEpochDay()

actual fun Modifier.platformHover(onChange: (Boolean) -> Unit): Modifier = this
actual fun platformNativePlaybackOverlay(): Boolean = false

@OptIn(UnstableApi::class)
private fun androidx.media3.common.Player.selectTrack(type: Int, id: String) {
    val candidate = currentTracks.groups.firstOrNull { group ->
        group.type == type && (0 until group.length).any { index -> "${group.mediaTrackGroup.id}:$index" == id }
    } ?: return
    val index = (0 until candidate.length).first { "${candidate.mediaTrackGroup.id}:$it" == id }
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(type, false)
        .setOverrideForType(androidx.media3.common.TrackSelectionOverride(candidate.mediaTrackGroup, index))
        .build()
}

private data class TrackLists(val audio: List<MediaTrack> = emptyList(), val subtitles: List<MediaTrack> = emptyList())

@OptIn(UnstableApi::class)
private fun Tracks.toTrackLists(): TrackLists {
    val audio = mutableListOf<MediaTrack>()
    val subtitles = mutableListOf<MediaTrack>()
    groups.forEach { group ->
        for (index in 0 until group.length) {
            val format = group.getTrackFormat(index)
            val track = MediaTrack(
                id = "${group.mediaTrackGroup.id}:$index",
                label = format.label ?: format.language ?: format.sampleMimeType.orEmpty().substringAfter('/'),
                language = format.language,
            )
            when (group.type) {
                C.TRACK_TYPE_AUDIO -> audio += track
                C.TRACK_TYPE_TEXT -> subtitles += track
            }
        }
    }
    return TrackLists(audio, subtitles)
}

@OptIn(UnstableApi::class)
internal class SmbDataSource(private val credentials: (String) -> SmbCredentials) : BaseDataSource(true) {
    private var smbContext: jcifs.CIFSContext? = null
    private var uri: Uri? = null
    private var file: SmbFile? = null
    private var randomAccess: SmbRandomAccessFile? = null
    private var remaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        try {
        val smbFile = SmbFile(dataSpec.uri.toString(), JcifsContextFactory.create(credentials(dataSpec.uri.toString())).also { smbContext = it })
        file = smbFile
        val access = SmbRandomAccessFile(smbFile, "r")
        randomAccess = access
        access.seek(dataSpec.position)
        val available = (smbFile.length() - dataSpec.position).coerceAtLeast(0)
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) available else min(available, dataSpec.length)
        file = smbFile
        randomAccess = access
        opened = true
        transferStarted(dataSpec)
        if (available <= 0 && dataSpec.position == 0L) throw java.io.IOException("空の動画ファイルです")
        return remaining
        } catch (error: Exception) { close(); throw error }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val read = randomAccess?.read(buffer, offset, min(length.toLong(), remaining).toInt()) ?: -1
        if (read < 0) return C.RESULT_END_OF_INPUT
        remaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        runCatching { randomAccess?.close() }
        runCatching { file?.close() }
        randomAccess = null
        file = null
        runCatching { smbContext?.close() }
        smbContext = null
        uri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    class Factory(private val credentials: (String) -> SmbCredentials) : androidx.media3.datasource.DataSource.Factory {
        override fun createDataSource(): androidx.media3.datasource.DataSource = SmbDataSource(credentials)
    }
}
