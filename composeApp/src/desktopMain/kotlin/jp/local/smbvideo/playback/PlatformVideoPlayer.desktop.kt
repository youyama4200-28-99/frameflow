package jp.local.smbvideo.playback

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.domain.MediaTrack
import jp.local.smbvideo.domain.HighlightSegment
import jp.local.smbvideo.domain.PlayMode
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.component.CallbackMediaPlayerComponent
import java.util.concurrent.atomic.AtomicBoolean
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter

@Composable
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
    when (DesktopPlaybackBackend.fromId(backendId ?: platformSelectedPlaybackBackend())) {
        DesktopPlaybackBackend.MPV -> MpvVideoPlayer(
            video = video,
            queue = queue,
            credentials = credentials,
            resumePositionMs = resumePositionMs,
            command = command,
            onSnapshot = onSnapshot,
            modifier = modifier,
            restartToken = restartToken,
            onToggleWindowExpanded = onToggleWindowExpanded,
            onToggleFullscreen = onToggleFullscreen,
            highlights = highlights,
            isWindowExpanded = isWindowExpanded,
            isFullscreen = isFullscreen,
            onFloatingDrag = onFloatingDrag,
        )
        DesktopPlaybackBackend.VLC -> VlcVideoPlayer(
            video = video,
            queue = queue,
            credentials = credentials,
            resumePositionMs = resumePositionMs,
            command = command,
            onSnapshot = onSnapshot,
            modifier = modifier,
            restartToken = restartToken,
            onToggleWindowExpanded = onToggleWindowExpanded,
            onToggleFullscreen = onToggleFullscreen,
            highlights = highlights,
            isWindowExpanded = isWindowExpanded,
            isFullscreen = isFullscreen,
            onFloatingDrag = onFloatingDrag,
        )
    }
}

@Composable
private fun VlcVideoPlayer(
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
    onFloatingDrag: (Float, Float) -> Unit,
) {
    val snapshotCallback by rememberUpdatedState(onSnapshot)
    val windowExpandCallback by rememberUpdatedState(onToggleWindowExpanded)
    val fullscreenCallback by rememberUpdatedState(onToggleFullscreen)
    val currentWindowExpanded by rememberUpdatedState(isWindowExpanded)
    val currentFullscreen by rememberUpdatedState(isFullscreen)
    val currentDrag by rememberUpdatedState(onFloatingDrag)
    val componentResult = remember { runCatching {
        check(NativeDiscovery().discover()) { "VLC 3.xが見つかりません" }
        FrameflowCallbackPlayerComponent("--avcodec-hw=none", "--no-video-title-show")
    } }
    val component = componentResult.getOrNull()
    if (component == null) {
        Box(modifier.background(Color(0xFF17233A)), contentAlignment = Alignment.Center) {
            Text("Windowsでの再生には64-bit版 VLC 3.x が必要です")
        }
        return
    }
    val header = LocalFloatingActions.current
    val compact = jp.local.smbvideo.LocalCompactControl.current
    SideEffect {
        component.compact = compact
        component.floatingDragEnabled = header != null
        component.header = header
    }

    val worker = remember(component) { PlayerWorker() }
    val mediaInput = remember(component) { DesktopMediaInput() }
    val finished = remember(component) { AtomicBoolean(false) }
    val failed = remember(component) { AtomicBoolean(false) }
    val inputScope = androidx.compose.runtime.rememberCoroutineScope()
    val currentHighlights by rememberUpdatedState(highlights)
    DisposableEffect(component) {
        component.floatingDrag = { x, y -> currentDrag(x, y) }
        val surface = component.keyboardTarget()
        // The video component owns mouse focus; route only its keys, never text-field keys.
        fun dispatch(action: (MediaPlayer) -> Unit) {
            inputScope.launch {
                runCatching { worker.call { action(component.mediaPlayer()) } }
            }
        }
        component.controlAction = { action, value -> when (action) {
            NativeControl.PLAY_PAUSE -> dispatch { it.controls().pause() }
            NativeControl.SEEK_BACK -> dispatch { it.controls().setTime((it.status().time() - 10_000).coerceAtLeast(0)) }
            NativeControl.SEEK_FORWARD -> dispatch { it.controls().setTime((it.status().time() + 10_000).coerceAtMost(it.status().length().coerceAtLeast(0))) }
            NativeControl.SEEK_PERCENT -> dispatch { it.controls().setTime((it.status().length().coerceAtLeast(0) * value / 1000L)) }
            NativeControl.SET_VOLUME -> dispatch { it.audio().setVolume(value.coerceIn(0, 100)); it.audio().setMute(false) }
            NativeControl.MUTE -> dispatch { it.audio().setMute(!it.audio().isMute) }
            NativeControl.WINDOW_EXPAND -> inputScope.launch { windowExpandCallback() }
            NativeControl.FULLSCREEN -> inputScope.launch { fullscreenCallback() }
        }
        }
        val keys = object : java.awt.event.KeyAdapter() {
            override fun keyPressed(event: java.awt.event.KeyEvent) {
                if (component.header.handleShortcut(event)) return
                if (event.isControlDown || event.isAltDown || event.isMetaDown) return
                when (event.keyCode) {
                    java.awt.event.KeyEvent.VK_SPACE, java.awt.event.KeyEvent.VK_K -> dispatch { it.controls().pause() }
                    java.awt.event.KeyEvent.VK_LEFT -> dispatch { it.controls().setTime((it.status().time() - 5000).coerceAtLeast(0)) }
                    java.awt.event.KeyEvent.VK_RIGHT -> dispatch { it.controls().setTime((it.status().time() + 5000).coerceAtMost(it.status().length().coerceAtLeast(0))) }
                    java.awt.event.KeyEvent.VK_UP -> dispatch { it.audio().setVolume((it.audio().volume() + 5).coerceIn(0, 100)); it.audio().setMute(false) }
                    java.awt.event.KeyEvent.VK_DOWN -> dispatch { it.audio().setVolume((it.audio().volume() - 5).coerceIn(0, 100)) }
                    java.awt.event.KeyEvent.VK_M -> dispatch { it.audio().setMute(!it.audio().isMute) }
                    java.awt.event.KeyEvent.VK_S -> component.header?.toggleFavorite?.invoke() ?: return
                    java.awt.event.KeyEvent.VK_F10 -> if (event.isShiftDown) component.header?.menu?.invoke() ?: return else return
                    java.awt.event.KeyEvent.VK_CONTEXT_MENU -> component.header?.menu?.invoke() ?: return
                    java.awt.event.KeyEvent.VK_F -> fullscreenCallback()
                    java.awt.event.KeyEvent.VK_ESCAPE -> when {
                        currentFullscreen -> fullscreenCallback()
                        currentWindowExpanded -> windowExpandCallback()
                        else -> return
                    }
                    else -> return
                }
                event.consume()
            }
        }
        surface.addKeyListener(keys)
        onDispose { component.stopInputTimers(); component.controlAction = null; component.floatingDrag = null; surface.removeKeyListener(keys) }
    }
    DisposableEffect(component) {
        // Native callbacks must never call back into VLC (including stop or status).
        // ENDED can become STOPPED between samples, so retain the event until next play.
        val listener = object : MediaPlayerEventAdapter() {
            override fun finished(mediaPlayer: MediaPlayer) { finished.set(true) }
            override fun error(mediaPlayer: MediaPlayer) { failed.set(true) }
        }
        component.mediaPlayer().events().addMediaPlayerEventListener(listener)
        onDispose { worker.close {
            try {
                component.mediaPlayer().controls().stop()
                component.mediaPlayer().events().removeMediaPlayerEventListener(listener)
                component.release()
            } finally { mediaInput.close() }
        } }
    }
    val repaintRepair = remember(component) { VideoSurfaceRepaint(component) }
    DisposableEffect(repaintRepair) { onDispose { repaintRepair.close() } }
    // A native child keeps VLC's lightweight callback surface above the fullscreen Skia canvas.
    val nativePanel = remember(component) {
        java.awt.Panel(java.awt.BorderLayout()).apply {
            background = java.awt.Color.BLACK
            add(component, java.awt.BorderLayout.CENTER)
        }
    }
    FloatingVideoClip(nativePanel, header != null)
    SwingPanel(factory = {
        javax.swing.JPanel(java.awt.BorderLayout()).apply {
            background = java.awt.Color.BLACK
            isOpaque = true
            isDoubleBuffered = false
            add(nativePanel, java.awt.BorderLayout.CENTER)
        }
    }, background = Color.Black, modifier = modifier, update = {
        repaintRepair.changed()
        component.repaintOverlay()
    })
    // Keep a single native player while credentials are loading or the queue advances.
    // Recreating factories on the UI thread while an old factory releases can freeze the UI.
    if (video == null || video.uri.startsWith("demo://")) {
        return
    }
    var playbackError by remember(video.id, restartToken) { mutableStateOf<String?>(null) }
    var retryKey by remember { mutableStateOf(0) }
    var latestSnapshot by remember(video.id, retryKey, restartToken) {
        mutableStateOf(PlayerSnapshot(
            videoId = video.id,
            positionMs = resumePositionMs,
            desktopGeneration = restartToken,
        ))
    }
    var waitingSince by remember(video.id, retryKey, restartToken) { mutableStateOf(System.nanoTime()) }
    var prepared by remember(video.id, retryKey, restartToken) { mutableStateOf(false) }

    // Publish independently of native calls: even a stuck open/stop must not hide the timeout.
    LaunchedEffect(latestSnapshot, playbackError) {
        snapshotCallback(latestSnapshot.copy(error = playbackError))
    }
    LaunchedEffect(video.id, retryKey, restartToken) {
        while (true) {
            delay(250)
            if (playbackError != null) continue
            if (System.nanoTime() - waitingSince > 45_000_000_000L) {
                playbackError = "45秒間プレイヤーから応答がありません。再試行または別の動画を選択してください"
                try { worker.call { component.mediaPlayer().controls().stop() } }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* Keep the original timeout visible. */ }
                break
            }
        }
    }

    LaunchedEffect(video.uri, credentials, retryKey, restartToken) {
        playbackError = null
        prepared = false
        waitingSince = System.nanoTime()
        try {
        // SwingPanel mounts asynchronously. VLC cannot attach to an unrealized AWT surface.
        var attempts = 0
        while (!component.isDisplayable && attempts++ < 100) delay(50)
        if (!component.isDisplayable) {
            playbackError = "映像表示領域を準備できませんでした。再生ボタンで再試行してください"
            return@LaunchedEffect
        }
        val started = try { worker.call {
            val player = component.mediaPlayer()
            player.controls().stop()
            mediaInput.close()
            finished.set(false)
            failed.set(false)
            val options = if (resumePositionMs > 0) {
                arrayOf(":avcodec-hw=none", ":codec=avcodec", ":start-time=${resumePositionMs / 1000.0}")
            } else arrayOf(":avcodec-hw=none", ":codec=avcodec")
            if (video.uri.startsWith("smb://", ignoreCase = true)) {
                val input = SmbCallbackMedia(video.uri, credentials ?: SmbCredentials("", ""))
                mediaInput.media = input
                player.media().play(input, *options)
            } else player.media().play(video.uri, *options)
        } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { false }
        if (!started) { playbackError = "再生を開始できません。接続または動画を確認してください"; return@LaunchedEffect }
        val resumed = awaitVlcInitialResume(
            resumePositionMs,
            readPosition = {
                worker.call {
                    val status = component.mediaPlayer().status()
                    val state = status.state().name
                    if (isVlcPresentationState(state)) {
                        status.time().takeIf { it >= 0 }?.let { VlcResumeSample(it, state == "PLAYING") }
                    } else null
                }
            },
        )
        if (!resumed) {
            playbackError = "保存した位置から再生できません。再試行または別の動画を選択してください"
            worker.call { component.mediaPlayer().controls().stop() }
            return@LaunchedEffect
        }
        // Polling can publish history only after the initial seek is confirmed.
        prepared = true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { playbackError = "再生の準備に失敗しました。再試行してください" }
    }

    LaunchedEffect(command?.sequence) {
        if (command?.action == PlayerAction.PlayPause && playbackError != null) {
            retryKey++
            return@LaunchedEffect
        }
        if (!prepared) return@LaunchedEffect
        try { worker.call {
        when (val action = command?.action) {
            is PlayerAction.SetVolume -> { component.mediaPlayer().audio().setVolume(action.percent.coerceIn(0, 100)); component.mediaPlayer().audio().setMute(false) }
            PlayerAction.ToggleMute -> component.mediaPlayer().audio().setMute(!component.mediaPlayer().audio().isMute)
            PlayerAction.PlayPause -> component.mediaPlayer().controls().pause()
            is PlayerAction.SeekBy -> component.mediaPlayer().controls().setTime(
                (component.mediaPlayer().status().time() + action.deltaMs).coerceAtLeast(0),
            )
            is PlayerAction.SeekTo -> component.mediaPlayer().controls().setTime(action.positionMs)
            is PlayerAction.SelectAudio -> component.mediaPlayer().audio().setTrack(action.trackId.toInt())
            is PlayerAction.SelectSubtitle -> component.mediaPlayer().subpictures().setTrack(action.trackId?.toInt() ?: -1)
            null -> Unit
        }
        } } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { playbackError = "再生操作に失敗しました。再試行してください" }
    }

    LaunchedEffect(component, video.id, retryKey, restartToken) {
        while (true) {
            if (!prepared) { delay(100); continue }
            try {
            val sample = worker.call {
            val player = component.mediaPlayer()
            val state = player.status().state().name
            val ended = finished.get() || state == "ENDED"
            val position = if (ended || !isVlcPresentationState(state)) latestSnapshot.positionMs
                else player.status().time().takeIf { it >= 0 } ?: latestSnapshot.positionMs
            val duration = if (ended) latestSnapshot.durationMs else player.status().length().coerceAtLeast(0)
            val videoSize = player.video().videoDimension()
            Triple(state, mediaInput.media?.error,
                PlayerSnapshot(
                    positionMs = position,
                    durationMs = duration,
                    isPlaying = player.status().isPlaying,
                    audioTracks = player.audio().trackDescriptions().map { track ->
                        MediaTrack(track.id().toString(), track.description())
                    },
                    subtitleTracks = player.subpictures().trackDescriptions().filter { it.id() >= 0 }.map { track ->
                        MediaTrack(track.id().toString(), track.description())
                    },
                    videoId = video.id,
                    desktopGeneration = restartToken,
                    ended = ended,
                    volume = player.audio().volume().coerceIn(0, 100),
                    muted = player.audio().isMute,
                    videoAspectRatio = videoAspectRatio(videoSize?.width, videoSize?.height) ?: latestSnapshot.videoAspectRatio,
                ))
            }
            if (sample.first in setOf("PLAYING", "PAUSED", "ENDED") || sample.third.ended) waitingSince = System.nanoTime()
            if (sample.first == "ERROR" || failed.get()) playbackError = "動画を再生できません。別の動画を選ぶか再生ボタンで再試行してください"
            sample.second?.let { playbackError = it }
            latestSnapshot = sample.third
            component.overlayState = NativeOverlayState(
                positionMs = sample.third.positionMs,
                durationMs = sample.third.durationMs,
                isPlaying = sample.third.isPlaying,
                volume = sample.third.volume,
                muted = sample.third.muted,
                highlightFractions = currentHighlights.mapNotNull { segment ->
                    sample.third.durationMs.takeIf { it > 0 }?.let { duration ->
                        (segment.startMs.toFloat() / duration).coerceIn(0f, 1f) to
                            (segment.endMs.toFloat() / duration).coerceIn(0f, 1f)
                    }
                },
            )
            component.repaintOverlay()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { playbackError = "プレイヤーの状態取得に失敗しました。再試行してください"; break }
            delay(1_000)
        }
    }

}

internal suspend fun awaitVlcInitialResume(
    positionMs: Long,
    readPosition: suspend () -> VlcResumeSample?,
    timeoutMs: Long = 10_000,
): Boolean {
    if (positionMs <= 0) return true
    return withTimeoutOrNull(timeoutMs) {
        val earliest = (positionMs - 1_000).coerceAtLeast(0)
        // Opening can briefly expose zero or echo the requested time. Confirm
        // that the first working playback clock stays near or beyond the target.
        var stableSamples = 0
        var firstPosition = 0L
        var previousPosition = 0L
        while (true) {
            val sample = readPosition()
            if (sample == null || sample.positionMs < earliest || sample.positionMs < previousPosition) {
                stableSamples = 0
                previousPosition = 0
            } else {
                if (stableSamples == 0) firstPosition = sample.positionMs
                previousPosition = sample.positionMs
                stableSamples++
                if (stableSamples >= 3 && (!sample.playing || sample.positionMs > firstPosition)) {
                    break
                }
            }
            delay(200)
        }
        true
    } ?: false
}

internal data class VlcResumeSample(val positionMs: Long, val playing: Boolean)

private fun isVlcPresentationState(state: String): Boolean = state == "PLAYING" || state == "PAUSED"

actual fun platformEpochMillis(): Long = System.currentTimeMillis()
actual fun platformDayKey(): Long = java.time.LocalDate.now().toEpochDay()

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
actual fun Modifier.platformHover(onChange: (Boolean) -> Unit): Modifier =
    onPointerEvent(PointerEventType.Enter) { onChange(true) }
        .onPointerEvent(PointerEventType.Exit) { onChange(false) }

actual fun platformNativePlaybackOverlay(): Boolean = true

private enum class NativeControl { PLAY_PAUSE, SEEK_BACK, SEEK_FORWARD, SEEK_PERCENT, SET_VOLUME, MUTE, WINDOW_EXPAND, FULLSCREEN }
private enum class NativeRegion { NONE, FAVORITE, MENU, PREVIOUS, NEXT, BACK, PLAY, FORWARD, SEEK, VOLUME, VOLUME_SLIDER, COMPACT, WINDOW_EXPAND, FULLSCREEN }

private data class NativeOverlayState(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val isPlaying: Boolean = false,
    val volume: Int = 100,
    val muted: Boolean = false,
    val highlightFractions: List<Pair<Float, Float>> = emptyList(),
)

/** Callback rendering paints controls after each decoded frame without a heavyweight overlay. */
private class FrameflowCallbackPlayerComponent(vararg args: String) : CallbackMediaPlayerComponent(*args) {
    init {
        background = java.awt.Color.BLACK
        videoSurfaceComponent().background = java.awt.Color.BLACK
    }

    @Volatile var overlayState = NativeOverlayState()
    @Volatile var controlAction: ((NativeControl, Int) -> Unit)? = null
    @Volatile var floatingDrag: ((Float, Float) -> Unit)? = null
    @Volatile var floatingDragEnabled = false
    var compact: jp.local.smbvideo.CompactControl? = null
    var header: FloatingActions? = null
        set(value) {
            val changed = field?.title != value?.title || field?.favorite != value?.favorite
            field = value
            if (changed && value != null) showControls(-1, -1)
        }
    private val plate = java.awt.Color(20, 27, 36)
    private fun iconColor(region: NativeRegion) = if (hover == region) mint else java.awt.Color.WHITE
    private val mint = java.awt.Color(83, 214, 199)
    private val panelDrag = FloatingDragTracker()
    private val corner = FloatingResizeCorner()
    private var panelDragCandidate = false
    private var panelDragActive = false
    private var panelDragEndTime = 0L
    private var hover = NativeRegion.NONE
    private var dragging = NativeRegion.NONE
    private var controlsVisible = false
    private val singleClickTimer = javax.swing.Timer(250) { controlAction?.invoke(NativeControl.PLAY_PAUSE, 0) }.apply {
        isRepeats = false
    }
    private val hideControlsTimer = javax.swing.Timer(1_800) {
        if (dragging == NativeRegion.NONE) {
            controlsVisible = false
            hover = NativeRegion.NONE
            repaintOverlay()
        }
    }.apply { isRepeats = false }

    fun repaintOverlay() = videoSurfaceComponent().repaint()
    fun keyboardTarget(): java.awt.Component = videoSurfaceComponent()
    fun stopInputTimers() { singleClickTimer.stop(); hideControlsTimer.stop() }

    override fun onPaintOverlay(g: java.awt.Graphics2D) {
        // ScaledCallbackImagePainter leaves the image scale/translation on Graphics2D.
        // Controls must use viewport pixels, otherwise portrait media shrinks and offsets them.
        val w = videoSurfaceComponent().width.coerceAtLeast(1)
        val h = videoSurfaceComponent().height.coerceAtLeast(1)
        g.transform = g.deviceConfiguration.defaultTransform
        g.clip = java.awt.Rectangle(0, 0, w, h)
        val scale = controlScale()
        val copy = g.create() as java.awt.Graphics2D
        try {
            copy.scale(scale, scale)
            paintControls(copy, (w / scale).toInt(), (h / scale).toInt())
        } finally { copy.dispose() }
    }

    private fun controlScale(): Double {
        val surface = videoSurfaceComponent()
        return minOf(1.0, surface.width / 380.0, surface.height / 270.0).coerceAtLeast(0.01)
    }

    private fun controlGap(width: Int) = if (header == null) 80 else minOf(74, (width - 148) / 4)

    private fun drawHeader(g: java.awt.Graphics2D, w: Int, actions: FloatingActions) {
        g.font = java.awt.Font("Yu Gothic UI", java.awt.Font.BOLD, 16)
        val metrics = g.fontMetrics
        val title = javax.swing.SwingUtilities.layoutCompoundLabel(metrics, actions.title, null,
            javax.swing.SwingConstants.CENTER, javax.swing.SwingConstants.LEFT,
            javax.swing.SwingConstants.CENTER, javax.swing.SwingConstants.LEFT, java.awt.Rectangle(0, 0, w - 136, 34),
            java.awt.Rectangle(), java.awt.Rectangle(), 0)
        g.color = plate
        g.fillRoundRect(12, 12, metrics.stringWidth(title) + 26, 34, 14, 14)
        g.color = java.awt.Color.WHITE
        g.drawString(title, 25, 29 + (metrics.ascent - metrics.descent) / 2)
        g.color = iconColor(NativeRegion.MENU)
        for (i in -1..1) g.fillOval(w - 33, 27 + i * 6, 4, 4)
        g.font = java.awt.Font("Segoe UI Symbol", java.awt.Font.PLAIN, 21)
        g.color = if (actions.favorite) mint else iconColor(NativeRegion.FAVORITE)
        val star = if (actions.favorite) "★" else "☆"
        g.drawString(star, w - 70 - g.fontMetrics.stringWidth(star) / 2, 36)
    }

    private fun paintControls(g: java.awt.Graphics2D, w: Int, h: Int) {
        if (!controlsVisible && dragging == NativeRegion.NONE) return
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
        header?.let { drawHeader(g, w, it) }
        g.color = plate
        val time = "${formatNativeTime(overlayState.positionMs)} / ${formatNativeTime(overlayState.durationMs)}"
        g.font = java.awt.Font("Yu Gothic UI", java.awt.Font.PLAIN, 12)
        g.fillRoundRect(47, h - 61, g.fontMetrics.stringWidth(time) + 16, 26, 14, 14)
        g.color = java.awt.Color.WHITE
        g.drawString(time, 55, h - 43)
        val gap = controlGap(w)
        if (header != null) {
            drawCenterControl(g, w / 2 - 2 * gap, h / 2, NativeRegion.PREVIOUS)
            drawCenterControl(g, w / 2 + 2 * gap, h / 2, NativeRegion.NEXT)
        }
        drawCenterControl(g, w / 2 - gap, h / 2, NativeRegion.BACK)
        drawCenterControl(g, w / 2, h / 2, NativeRegion.PLAY)
        drawCenterControl(g, w / 2 + gap, h / 2, NativeRegion.FORWARD)

        val seekLeft = 10
        val seekRight = w - 10
        val seekY = h - 17
        g.color = java.awt.Color(255, 255, 255, 85)
        g.fillRoundRect(seekLeft, seekY, (seekRight - seekLeft).coerceAtLeast(1), 5, 5, 5)
        overlayState.highlightFractions.forEach { (start, end) ->
            g.color = java.awt.Color(75, 118, 136)
            val x = seekLeft + ((seekRight - seekLeft) * start).toInt()
            g.fillRect(x, seekY, (((seekRight - seekLeft) * (end - start)).toInt()).coerceAtLeast(2), 5)
        }
        val progress = if (overlayState.durationMs > 0) (overlayState.positionMs.toDouble() / overlayState.durationMs).coerceIn(0.0, 1.0) else 0.0
        g.color = java.awt.Color(83, 214, 199)
        g.fillRoundRect(seekLeft, seekY, ((seekRight - seekLeft) * progress).toInt(), 5, 5, 5)
        if (hover == NativeRegion.SEEK || dragging == NativeRegion.SEEK) {
            val thumbX = seekLeft + ((seekRight - seekLeft) * progress).toInt()
            g.fillOval(thumbX - 6, seekY - 4, 12, 12)
        }
        val controlsY = h - 48
        val volumeX = 30
        val volumeY = controlsY
        if (hover == NativeRegion.VOLUME || hover == NativeRegion.VOLUME_SLIDER || dragging == NativeRegion.VOLUME_SLIDER) {
            g.color = plate
            g.fillRoundRect(volumeX - 19, h - 190, 38, 142, 14, 14)
            g.color = java.awt.Color(255, 255, 255, 105)
            g.fillRoundRect(volumeX - 2, h - 174, 4, 105, 4, 4)
            val level = if (overlayState.muted) 0 else overlayState.volume
            val knobY = h - 69 - (105 * level / 100)
            g.color = java.awt.Color(83, 214, 199)
            g.fillRoundRect(volumeX - 2, knobY, 4, h - 69 - knobY, 4, 4)
            g.fillOval(volumeX - 7, knobY - 5, 14, 14)
        }
        g.color = iconColor(NativeRegion.VOLUME)
        g.stroke = java.awt.BasicStroke(2.2f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
        g.fillPolygon(intArrayOf(19, 24, 30, 30, 24, 19),
            intArrayOf(-4, -4, -9, 9, 4, 4).map { it + volumeY }.toIntArray(), 6)
        if (overlayState.muted) {
            g.drawLine(34, volumeY - 3, 40, volumeY + 3)
            g.drawLine(34, volumeY + 3, 40, volumeY - 3)
        } else {
            for (r in listOf(5, 10)) g.drawArc(volumeX - r, volumeY - r, 2 * r, 2 * r, -45, 90)
        }
        compact?.let {
            g.color = iconColor(NativeRegion.COMPACT)
            g.drawRoundRect(w - 125, controlsY - 9, 24, 18, 3, 3)
            if (it.active) g.fillRect(w - 121, controlsY - 5, 9, 6)
            else g.fillRect(w - 114, controlsY - 1, 9, 6)
        }
        drawWindowExpand(g, w - 72, controlsY)
        drawFullscreen(g, w - 30, controlsY)
    }

    private fun drawFullscreen(g: java.awt.Graphics2D, x: Int, y: Int) {
        g.color = iconColor(NativeRegion.FULLSCREEN)
        g.stroke = java.awt.BasicStroke(2.2f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
        val d = 10
        val s = 5
        g.drawLine(x - d, y - d + s, x - d, y - d); g.drawLine(x - d, y - d, x - d + s, y - d)
        g.drawLine(x + d - s, y - d, x + d, y - d); g.drawLine(x + d, y - d, x + d, y - d + s)
        g.drawLine(x - d, y + d - s, x - d, y + d); g.drawLine(x - d, y + d, x - d + s, y + d)
        g.drawLine(x + d - s, y + d, x + d, y + d); g.drawLine(x + d, y + d, x + d, y + d - s)
    }

    private fun drawWindowExpand(g: java.awt.Graphics2D, x: Int, y: Int) {
        g.color = iconColor(NativeRegion.WINDOW_EXPAND)
        g.stroke = java.awt.BasicStroke(2.1f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
        g.drawRoundRect(x - 10, y - 8, 20, 16, 3, 3)
        g.drawLine(x - 5, y - 3, x + 5, y - 3)
    }

    private fun drawCenterControl(g: java.awt.Graphics2D, x: Int, y: Int, region: NativeRegion) {
        g.color = iconColor(region)
        if (region == NativeRegion.PREVIOUS || region == NativeRegion.NEXT) {
            val dir = if (region == NativeRegion.NEXT) 1 else -1
            g.fillPolygon(intArrayOf(x - dir * 10, x + dir * 6, x - dir * 10), intArrayOf(y - 11, y, y + 11), 3)
            g.fillRoundRect(x + dir * 9 - 2, y - 11, 4, 22, 2, 2)
        } else if (region == NativeRegion.PLAY) {
            if (overlayState.isPlaying) {
                g.fillRoundRect(x - 11, y - 15, 8, 30, 3, 3)
                g.fillRoundRect(x + 3, y - 15, 8, 30, 3, 3)
            } else {
                val triangle = java.awt.geom.Path2D.Float().apply {
                    moveTo((x - 10).toDouble(), (y - 16).toDouble())
                    lineTo((x + 16).toDouble(), y.toDouble())
                    lineTo((x - 10).toDouble(), (y + 16).toDouble())
                    closePath()
                }
                g.fill(triangle)
            }
        } else {
            val direction = if (region == NativeRegion.FORWARD) 1 else -1
            g.stroke = java.awt.BasicStroke(2.6f)
            g.drawArc(x - 15, y - 15, 30, 30, 90, 310 * direction)
            g.fillPolygon(intArrayOf(x - 2 * direction, x + 6 * direction, x - 2 * direction),
                intArrayOf(y - 20, y - 15, y - 10), 3)
            val icon = "10"
            g.font = java.awt.Font("Segoe UI", java.awt.Font.BOLD, 13)
            val metrics = g.fontMetrics
            g.drawString(icon, x - metrics.stringWidth(icon) / 2, y + (metrics.ascent - metrics.descent) / 2)
        }
    }

    override fun mouseWheelMoved(event: java.awt.event.MouseWheelEvent) {
        if (header.resizeWheel(event)) return
        val actions = header ?: return super.mouseWheelMoved(event)
        val delta = event.wheelRotation
        if (delta == 0) return
        if (event.isShiftDown) {
            controlAction?.invoke(NativeControl.SET_VOLUME, overlayState.volume - delta * 5)
        } else if (delta < 0) actions.previous() else actions.next()
        event.consume()
    }
    override fun mouseEntered(event: java.awt.event.MouseEvent) = mouseMoved(event)
    override fun mouseMoved(event: java.awt.event.MouseEvent) {
        corner.hover(event, header != null)
        showControls(event.x, event.y)
    }
    override fun mouseExited(event: java.awt.event.MouseEvent) {
        controlsVisible = false
        hover = NativeRegion.NONE
        hideControlsTimer.stop()
        repaintOverlay()
    }
    override fun mousePressed(event: java.awt.event.MouseEvent) {
        if (event.button != java.awt.event.MouseEvent.BUTTON1) return
        videoSurfaceComponent().requestFocusInWindow()
        if (corner.press(event, header)) return
        showControls(event.x, event.y)
        dragging = regionAt(event.x, event.y)
        panelDragCandidate = floatingDragEnabled && dragging == NativeRegion.NONE
        panelDragActive = false
        if (panelDragCandidate) panelDrag.start(event.xOnScreen, event.yOnScreen)
        if (dragging == NativeRegion.SEEK || dragging == NativeRegion.VOLUME_SLIDER) applyDrag(event.x, event.y)
    }
    override fun mouseDragged(event: java.awt.event.MouseEvent) {
        if (corner.drag(event, header)) return
        if (panelDragCandidate && floatingDragEnabled) {
            val transform = videoSurfaceComponent().graphicsConfiguration?.defaultTransform
            panelDrag.move(event.xOnScreen, event.yOnScreen, transform)?.let { (x, y) ->
                panelDragActive = true
                singleClickTimer.stop()
                floatingDrag?.invoke(x, y)
            }
        }
        if (dragging != NativeRegion.NONE) applyDrag(event.x, event.y)
    }
    override fun mouseReleased(event: java.awt.event.MouseEvent) {
        if (event.button != java.awt.event.MouseEvent.BUTTON1) return
        if (corner.release(event, header != null)) {
            panelDragEndTime = event.`when`
            return
        }
        if (dragging == NativeRegion.SEEK || dragging == NativeRegion.VOLUME_SLIDER) applyDrag(event.x, event.y)
        if (panelDragActive) panelDragEndTime = event.`when`
        panelDrag.end()
        panelDragCandidate = false
        panelDragActive = false
        dragging = NativeRegion.NONE
    }
    override fun mouseClicked(event: java.awt.event.MouseEvent) {
        if (event.button != java.awt.event.MouseEvent.BUTTON1) return
        if (event.`when` - panelDragEndTime in 0L..350L) return
        videoSurfaceComponent().requestFocusInWindow()
        val region = regionAt(event.x, event.y)
        if (region == NativeRegion.NONE) {
            if (event.clickCount >= 2) {
                singleClickTimer.stop()
                controlAction?.invoke(NativeControl.FULLSCREEN, 0)
            } else singleClickTimer.restart()
        } else when (region) {
            NativeRegion.FAVORITE -> header?.toggleFavorite?.invoke()
            NativeRegion.MENU -> header?.menu?.invoke()
            NativeRegion.PREVIOUS -> header?.previous?.invoke()
            NativeRegion.NEXT -> header?.next?.invoke()
            NativeRegion.COMPACT -> compact?.toggle?.invoke()
            NativeRegion.BACK -> controlAction?.invoke(NativeControl.SEEK_BACK, 0)
            NativeRegion.PLAY -> controlAction?.invoke(NativeControl.PLAY_PAUSE, 0)
            NativeRegion.FORWARD -> controlAction?.invoke(NativeControl.SEEK_FORWARD, 0)
            NativeRegion.VOLUME -> controlAction?.invoke(NativeControl.MUTE, 0)
            NativeRegion.WINDOW_EXPAND -> controlAction?.invoke(NativeControl.WINDOW_EXPAND, 0)
            NativeRegion.FULLSCREEN -> controlAction?.invoke(NativeControl.FULLSCREEN, 0)
            else -> Unit
        }
    }

    private fun showControls(x: Int, y: Int) {
        controlsVisible = true
        hover = regionAt(x, y)
        hideControlsTimer.restart()
        repaintOverlay()
    }

    private fun applyDrag(x: Int, y: Int) {
        val scale = controlScale()
        when (dragging) {
            NativeRegion.SEEK -> controlAction?.invoke(NativeControl.SEEK_PERCENT, (((x / scale - 10) / (videoSurfaceComponent().width / scale - 20).coerceAtLeast(1.0)) * 1000).toInt().coerceIn(0, 1000))
            NativeRegion.VOLUME_SLIDER -> controlAction?.invoke(NativeControl.SET_VOLUME, ((((videoSurfaceComponent().height - y) / scale - 69) / 105) * 100).toInt().coerceIn(0, 100))
            else -> Unit
        }
        repaintOverlay()
    }

    private fun regionAt(px: Int, py: Int): NativeRegion {
        val scale = controlScale()
        val x = (px / scale).toInt()
        val y = (py / scale).toInt()
        val w = (videoSurfaceComponent().width / scale).toInt()
        val h = (videoSurfaceComponent().height / scale).toInt()
        fun inCircle(cx: Int, cy: Int, r: Int) = (x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r
        return when {
            header != null && inCircle(w - 70, 29, 19) -> NativeRegion.FAVORITE
            header != null && inCircle(w - 31, 29, 19) -> NativeRegion.MENU
            header != null && inCircle(w / 2 - 2 * controlGap(w), h / 2, 23) -> NativeRegion.PREVIOUS
            header != null && inCircle(w / 2 + 2 * controlGap(w), h / 2, 23) -> NativeRegion.NEXT
            inCircle(w / 2 - controlGap(w), h / 2, 25) -> NativeRegion.BACK
            inCircle(w / 2, h / 2, 38) -> NativeRegion.PLAY
            inCircle(w / 2 + controlGap(w), h / 2, 25) -> NativeRegion.FORWARD
            inCircle(30, h - 48, 22) -> NativeRegion.VOLUME
            compact != null && inCircle(w - 113, h - 48, 20) -> NativeRegion.COMPACT
            inCircle(w - 72, h - 48, 20) -> NativeRegion.WINDOW_EXPAND
            inCircle(w - 30, h - 48, 22) -> NativeRegion.FULLSCREEN
            y >= h - 32 -> NativeRegion.SEEK
            x in 8..52 && y >= h - 190 && y < h - 65 -> NativeRegion.VOLUME_SLIDER
            else -> NativeRegion.NONE
        }
    }
}

private fun formatNativeTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
