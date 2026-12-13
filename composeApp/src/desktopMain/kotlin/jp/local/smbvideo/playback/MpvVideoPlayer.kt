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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.runtime.staticCompositionLocalOf
import javax.swing.JLayeredPane
import javax.swing.RootPaneContainer
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Color
import jp.local.smbvideo.domain.HighlightSegment
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.delay
import java.awt.BorderLayout
import java.awt.Canvas
import javax.swing.JPanel
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent

internal val LocalVideoWindow = staticCompositionLocalOf<RootPaneContainer?> { null }

@Composable
internal fun MpvVideoPlayer(
    video: VideoAsset?,
    @Suppress("UNUSED_PARAMETER") queue: List<VideoAsset>,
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
    val executable = remember(restartToken) { MpvRuntime.executable() }
    if (executable == null) {
        Box(modifier.background(Color(0xFF17233A)), contentAlignment = Alignment.Center) {
            Text("mpv が見つかりません。設定から再生エンジンをVLCへ戻してください")
        }
        return
    }

    val snapshotCallback by rememberUpdatedState(onSnapshot)
    val windowExpandCallback by rememberUpdatedState(onToggleWindowExpanded)
    val fullscreenCallback by rememberUpdatedState(onToggleFullscreen)
    val currentWindowExpanded by rememberUpdatedState(isWindowExpanded)
    val currentFullscreen by rememberUpdatedState(isFullscreen)
    val dragCallback by rememberUpdatedState(onFloatingDrag)
    val panelDrag = remember { FloatingDragTracker() }
    val surface = remember {
        Canvas().apply {
            background = java.awt.Color.BLACK
            isFocusable = true
        }
    }
    val host = remember(surface) {
        JPanel(BorderLayout()).apply {
            background = java.awt.Color.BLACK
            isOpaque = true
            isDoubleBuffered = false
            add(surface, BorderLayout.CENTER)
        }
    }
    val repaintRepair = remember(host) { VideoSurfaceRepaint(host) }
    DisposableEffect(repaintRepair) { onDispose { repaintRepair.close() } }
    val controller = remember(executable, surface) {
        MpvProcessController(
            executable = executable,
            surface = surface,
            onFullscreenRequest = { java.awt.EventQueue.invokeLater { fullscreenCallback() } },
            onWindowExpandRequest = { java.awt.EventQueue.invokeLater { windowExpandCallback() } },
            onEscapeRequest = {
                java.awt.EventQueue.invokeLater {
                    when {
                        currentFullscreen -> fullscreenCallback()
                        currentWindowExpanded -> windowExpandCallback()
                    }
                }
            },
        )
    }

    val header by rememberUpdatedState(LocalFloatingActions.current)
    val compact by rememberUpdatedState(jp.local.smbvideo.LocalCompactControl.current)
    FloatingVideoClip(surface, header != null)
    LaunchedEffect(controller, header?.title, header?.favorite, compact?.active) {
        controller.setHeader(header?.title, header?.favorite == true, compact?.active)
    }
    DisposableEffect(surface, controller) {
        controller.onHeaderAction = { action ->
            java.awt.EventQueue.invokeLater {
                if (action == "frameflow-compact") compact?.toggle?.invoke()
                else header?.let { actions ->
                    when (action) {
                        "frameflow-favorite" -> actions.toggleFavorite()
                        "frameflow-menu" -> actions.menu()
                        "frameflow-previous" -> actions.previous()
                        "frameflow-next" -> actions.next()
                    }
                }
            }
        }
        val keys = object : KeyAdapter() {
            override fun keyPressed(event: KeyEvent) {
                if (header.handleShortcut(event)) return
                if (event.isControlDown || event.isAltDown || event.isMetaDown) return
                when (event.keyCode) {
                    KeyEvent.VK_SPACE, KeyEvent.VK_K -> controller.command(PlayerAction.PlayPause)
                    KeyEvent.VK_LEFT -> controller.command(PlayerAction.SeekBy(-5_000))
                    KeyEvent.VK_RIGHT -> controller.command(PlayerAction.SeekBy(5_000))
                    KeyEvent.VK_UP -> controller.command(PlayerAction.SetVolume((controller.snapshot().volume + 5).coerceAtMost(100)))
                    KeyEvent.VK_DOWN -> controller.command(PlayerAction.SetVolume((controller.snapshot().volume - 5).coerceAtLeast(0)))
                    KeyEvent.VK_M -> controller.command(PlayerAction.ToggleMute)
                    KeyEvent.VK_S -> header?.toggleFavorite?.invoke() ?: return
                    KeyEvent.VK_F10 -> if (event.isShiftDown) header?.menu?.invoke() ?: return else return
                    KeyEvent.VK_CONTEXT_MENU -> header?.menu?.invoke() ?: return
                    KeyEvent.VK_F -> fullscreenCallback()
                    KeyEvent.VK_E -> windowExpandCallback()
                    KeyEvent.VK_ESCAPE -> when {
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
        val mouse = object : MouseAdapter() {
            private val corner = FloatingResizeCorner()
            private var panelDragCandidate = false
            private var panelDragActive = false
            private fun forward(kind: String, event: MouseEvent, value: Int = 0) {
                controller.pointer(kind, event.x, event.y, surface.width, surface.height, value)
            }
            override fun mouseEntered(event: MouseEvent) = mouseMoved(event)
            override fun mouseExited(event: MouseEvent) = forward("leave", event)
            override fun mouseMoved(event: MouseEvent) {
                corner.hover(event, header != null)
                forward("move", event)
            }
            override fun mouseDragged(event: MouseEvent) {
                if (corner.drag(event, header)) return
                if (panelDragCandidate && !currentFullscreen && !currentWindowExpanded) {
                    val transform = surface.graphicsConfiguration?.defaultTransform
                    panelDrag.move(event.xOnScreen, event.yOnScreen, transform)?.let { (x, y) ->
                        panelDragActive = true
                        forward("panel-drag", event)
                        dragCallback(x, y)
                    }
                }
                if (!panelDragActive) forward("move", event)
            }
            override fun mousePressed(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1) {
                    surface.requestFocusInWindow()
                    if (corner.press(event, header)) return
                    val centerX = surface.width / 2
                    val centerY = surface.height / 2
                    // Same logical viewport as frameflow-controls.lua, converted to AWT units.
                    val dpi = surface.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
                    val scale = minOf(surface.width / 480.0, surface.height / 270.0)
                        .coerceIn(minOf(0.5 / dpi, surface.width / 380.0, surface.height / 235.0), 2.0 / dpi)
                    panelDragCandidate = header != null && when {
                        event.y < 50 * scale -> event.x < surface.width - 94 * scale
                        event.y >= surface.height - 66 * scale -> false
                        event.x < 52 * scale && event.y >= surface.height - 185 * scale -> false
                        else -> kotlin.math.abs(event.x - centerX) > 173 * scale ||
                            kotlin.math.abs(event.y - centerY) > 40 * scale
                    }
                    panelDragActive = false
                    if (panelDragCandidate) panelDrag.start(event.xOnScreen, event.yOnScreen)
                    if (event.clickCount >= 2) forward("double", event) else forward("down", event)
                }
            }
            override fun mouseReleased(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1) {
                    if (corner.release(event, header != null)) return
                    if (panelDragActive) forward("panel-drag", event) else forward("up", event)
                    panelDrag.end()
                    panelDragCandidate = false
                    panelDragActive = false
                }
            }
            override fun mouseWheelMoved(event: MouseWheelEvent) {
                if (header.resizeWheel(event) || event.wheelRotation == 0) return
                forward(if (event.isShiftDown) "volume-wheel" else "wheel", event, event.wheelRotation)
                event.consume()
            }
        }
        surface.addMouseListener(mouse)
        surface.addMouseMotionListener(mouse)
        surface.addMouseWheelListener(mouse)
        onDispose {
            surface.removeKeyListener(keys)
            surface.removeMouseListener(mouse)
            surface.removeMouseMotionListener(mouse)
            surface.removeMouseWheelListener(mouse)
            controller.onHeaderAction = null
            controller.close()
        }
    }

    val window = LocalVideoWindow.current
    if (window == null) {
        SwingPanel(factory = { host }, background = Color.Black, modifier = modifier)
    } else {
        // Moving a SwingPanel leaves its previous Skia cutout visible for a frame.
        // Keep painting the Compose scene underneath the native video instead.
        val layer = window.layeredPane
        DisposableEffect(host, layer) {
            layer.add(host, JLayeredPane.PALETTE_LAYER as Any)
            onDispose {
                val bounds = host.bounds
                layer.remove(host)
                layer.repaint(bounds)
            }
        }
        Box(modifier.background(Color.Black).onGloballyPositioned { coordinates ->
            val origin = coordinates.positionInRoot()
            val scale = layer.graphicsConfiguration?.defaultTransform
            val sx = scale?.scaleX ?: 1.0
            val sy = scale?.scaleY ?: 1.0
            val x = (origin.x / sx).roundToInt()
            val y = (origin.y / sy).roundToInt()
            val right = ((origin.x + coordinates.size.width) / sx).roundToInt()
            val bottom = ((origin.y + coordinates.size.height) / sy).roundToInt()
            host.setBounds(window.contentPane.x + x, window.contentPane.y + y, right - x, bottom - y)
            host.doLayout()
        })
    }

    LaunchedEffect(video?.id, credentials, restartToken) {
        if (video == null || video.uri.startsWith("demo://")) return@LaunchedEffect
        var attempts = 0
        while (!surface.isDisplayable && attempts++ < 100) delay(50)
        if (!surface.isDisplayable) {
            snapshotCallback(PlayerSnapshot(
                videoId = video.id,
                error = "mpv の映像表示領域を準備できませんでした",
                desktopGeneration = restartToken,
            ))
            return@LaunchedEffect
        }
        controller.play(video, credentials, resumePositionMs, restartToken)
    }

    LaunchedEffect(controller, highlights) { controller.setHighlights(highlights) }

    LaunchedEffect(command?.sequence) {
        command?.action?.let(controller::command)
    }

    LaunchedEffect(controller, video?.id, restartToken) {
        while (true) {
            controller.snapshotFor(video?.id, restartToken)?.let(snapshotCallback)
            delay(250)
        }
    }
}
