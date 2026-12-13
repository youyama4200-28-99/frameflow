package jp.local.smbvideo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposePanel
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.awt.GraphicsEnvironment
import java.awt.Dimension
import java.awt.Point
import java.awt.event.MouseEvent
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.JWindow
import javax.swing.RootPaneContainer
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import jp.local.smbvideo.playback.platformHover

internal data class LibraryWindowControls(
    val maximized: Boolean,
    val minimize: () -> Unit,
    val toggleMaximized: () -> Unit,
    val close: () -> Unit,
    val pinned: Boolean,
    val togglePin: () -> Unit,
    val context: CaptionContext,
)

internal class CaptionContext {
    var x by mutableIntStateOf(-1)
}

internal val LocalCaption = compositionLocalOf<LibraryWindowControls?> { null }
internal const val CAPTION_HEIGHT = 24
internal const val BUTTONS_WIDTH = 120
internal const val TOOL_WIDTH = 32
internal const val SEARCH_WIDTH = 280
internal const val WIDE_CAPTION = 720

internal fun gripBounds(clientWidth: Int): Rectangle {
    val left = TOOL_WIDTH * 2 + if (clientWidth >= WIDE_CAPTION) SEARCH_WIDTH else TOOL_WIDTH
    val right = clientWidth - BUTTONS_WIDTH - TOOL_WIDTH * 2
    return Rectangle(left, 0, (right - left).coerceAtLeast(0), CAPTION_HEIGHT)
}

@Composable
internal fun WindowsTitleBar(window: Window, controls: LibraryWindowControls, restoreSize: Dimension) {
    val current by rememberUpdatedState(controls)
    val normalSize by rememberUpdatedState(restoreSize)
    // Keep the editable search and toolbar in the main Compose focus tree.
    // Only the uninterrupted drag area and window controls use owned surfaces.
    DisposableEffect(window) {
        val client = (window as RootPaneContainer).contentPane
        val panel = ComposePanel().apply {
            background = java.awt.Color(0x111A2B)
            setContent {
                Row(
                    Modifier.fillMaxSize().background(Color(0xFF111A2B)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CaptionButton(CaptionAction.Minimize, current.minimize)
                    CaptionButton(if (current.maximized) CaptionAction.Restore else CaptionAction.Maximize, current.toggleMaximized)
                    CaptionButton(CaptionAction.Close, current.close)
                }
            }
        }
        val toolbar = JWindow(window).apply {
            name = "frameflow-controls"
            focusableWindowState = false
            isAutoRequestFocus = false
            contentPane.add(panel)
            setSize(BUTTONS_WIDTH, CAPTION_HEIGHT)
        }
        val grip = JWindow(window).apply {
            name = "frameflow-grip"
            focusableWindowState = false
            isAutoRequestFocus = false
            contentPane.add(ComposePanel().apply {
                background = java.awt.Color(0x111A2B)
                setContent { WindowGrip(window, current, normalSize) }
            })
        }
        fun position() {
            if (!client.isShowing) {
                toolbar.isVisible = false
                grip.isVisible = false
                return
            }
            val origin = client.locationOnScreen
            val bounds = gripBounds(client.width)
            toolbar.setLocation(origin.x + client.width - BUTTONS_WIDTH, origin.y)
            if (!toolbar.isVisible) toolbar.isVisible = true
            if (bounds.width == 0) {
                grip.isVisible = false
                return
            }
            bounds.translate(origin.x, origin.y)
            grip.bounds = bounds
            if (!grip.isVisible) grip.isVisible = true
        }
        val listener = object : ComponentAdapter() {
            override fun componentMoved(e: ComponentEvent) = position()
            override fun componentResized(e: ComponentEvent) = position()
            override fun componentShown(e: ComponentEvent) = position()
            override fun componentHidden(e: ComponentEvent) = position()
        }
        window.addComponentListener(listener)
        client.addComponentListener(listener)
        position()
        onDispose {
            window.removeComponentListener(listener)
            client.removeComponentListener(listener)
            toolbar.dispose()
            grip.dispose()
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun WindowGrip(window: Window, controls: LibraryWindowControls, restoreSize: Dimension) {
    val current by rememberUpdatedState(controls)
    val normalSize by rememberUpdatedState(restoreSize)
    Box(Modifier.fillMaxSize().background(Color(0xFF111A2B))
            .semantics { contentDescription = "ウィンドウを移動" }
            .pointerInput(window) {
                var lastTap: Offset? = null
                var lastTime = 0L
                awaitEachGesture {
                    // awaitFirstDown filters secondary mouse buttons on desktop.
                    while (awaitPointerEvent().type != PointerEventType.Press) { /* wait for either button */ }
                    val down = currentEvent.changes.firstOrNull() ?: return@awaitEachGesture
                    val press = currentEvent.nativeEvent as? MouseEvent ?: return@awaitEachGesture
                    if (press.button == MouseEvent.BUTTON3) {
                        lastTap = null
                        val origin = (window as RootPaneContainer).contentPane.locationOnScreen
                        current.context.x = press.xOnScreen - origin.x
                        down.consume()
                        return@awaitEachGesture
                    }
                    if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                    val anchor = press.locationOnScreen
                    val start = window.bounds
                    val target = if (current.maximized) normalSize else start.size
                    val fromLeft = anchor.x - start.x
                    val grabX = if (current.maximized) {
                        (fromLeft.toLong() * target.width / start.width.coerceAtLeast(1)).toInt()
                    } else fromLeft
                    var dragging = false
                    val previous = lastTap
                    lastTap = null
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        val point = (currentEvent.nativeEvent as? MouseEvent)?.locationOnScreen ?: continue
                        if (!dragging && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                            dragging = true
                            if (current.maximized) current.toggleMaximized()
                        }
                        if (dragging) {
                            change.consume()
                            // Compose restores placement asynchronously. Moving the maximized
                            // frame alone can overwrite its normal size before that happens.
                            window.setBounds(point.x - grabX, point.y - (anchor.y - start.y), target.width, target.height)
                            if (!change.pressed) {
                                snapAtEdge(window, point, current)
                                break
                            }
                            continue
                        }
                        if (!change.pressed) {
                            if (previous != null && down.uptimeMillis - lastTime <= viewConfiguration.doubleTapTimeoutMillis &&
                                (previous - down.position).getDistance() <= viewConfiguration.touchSlop) {
                                current.toggleMaximized()
                            } else {
                                lastTap = down.position
                                lastTime = change.uptimeMillis
                            }
                            break
                        }
                    }
                }
            })
}

private fun snapAtEdge(window: Window, point: Point, controls: LibraryWindowControls) {
    val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
        .firstOrNull { it.defaultConfiguration.bounds.contains(point) }?.defaultConfiguration ?: return
    val bounds = screen.bounds
    if (point.y <= bounds.y + 1) {
        if (!controls.maximized) controls.toggleMaximized()
        return
    }
    val left = point.x <= bounds.x + 1
    if (!left && point.x < bounds.x + bounds.width - 2) return
    val insets = Toolkit.getDefaultToolkit().getScreenInsets(screen)
    val width = bounds.width - insets.left - insets.right
    val split = width / 2
    window.bounds = Rectangle(
        bounds.x + insets.left + (if (left) 0 else split), bounds.y + insets.top,
        if (left) split else width - split, bounds.height - insets.top - insets.bottom,
    )
}

private enum class CaptionAction(val label: String) {
    Minimize("最小化"), Maximize("最大化"), Restore("元のサイズに戻す"), Close("閉じる")
}

@Composable
private fun CaptionButton(action: CaptionAction, onClick: () -> Unit) {
    var hovered by remember { mutableStateOf(false) }
    val fill = when {
        !hovered -> Color.Transparent
        action == CaptionAction.Close -> Color(0xFFC42B1C)
        else -> Color.White.copy(alpha = .12f)
    }
    Box(
        Modifier.width(40.dp).fillMaxHeight().platformHover { hovered = it }.background(fill)
            .semantics { contentDescription = action.label }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(12.dp)) {
            val ink = Color(0xFFEAF2FF)
            val edge = 1.dp.toPx()
            val end = size.width - edge
            val side = end - edge
            when (action) {
                CaptionAction.Minimize -> drawLine(ink, Offset(edge, center.y), Offset(end, center.y), edge)
                CaptionAction.Maximize -> drawRect(ink, Offset(edge, edge), Size(side, side), style = Stroke(edge))
                CaptionAction.Restore -> {
                    val gap = 2.dp.toPx()
                    drawRect(ink, Offset(edge, edge + gap), Size(side - gap, side - gap), style = Stroke(edge))
                    drawLine(ink, Offset(edge + gap, edge + gap), Offset(edge + gap, edge), edge)
                    drawLine(ink, Offset(edge + gap, edge), Offset(end, edge), edge)
                    drawLine(ink, Offset(end, edge), Offset(end, end - gap), edge)
                    drawLine(ink, Offset(end, end - gap), Offset(end - gap, end - gap), edge)
                }
                CaptionAction.Close -> {
                    drawLine(ink, Offset(edge, edge), Offset(end, end), edge)
                    drawLine(ink, Offset(end, edge), Offset(edge, end), edge)
                }
            }
        }
    }
}
