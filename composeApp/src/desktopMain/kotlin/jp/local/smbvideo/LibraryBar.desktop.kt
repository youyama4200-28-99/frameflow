package jp.local.smbvideo

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.local.smbvideo.playback.LocalVideoWindow
import jp.local.smbvideo.playback.platformHover
import java.awt.KeyboardFocusManager
import java.awt.KeyEventDispatcher
import java.awt.event.KeyEvent as AwtKey
import kotlin.math.*

private enum class Tool { MENU, UPDATE, SEARCH, SETTINGS, PIN, CLEAR }
private val barInk = Color(0xFFEAF2FF)
private val accent = Color(0xFF53D6C7)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolButton(tool: Tool, label: String, active: Boolean = false, enabled: Boolean = true,
                       loading: Boolean = false, click: () -> Unit) {
    var hot by remember { mutableStateOf(false) }
    TooltipArea(tooltip = {
        Surface(color = Color(0xFF23334A), shape = RoundedCornerShape(4.dp)) {
            Text(label, Modifier.padding(horizontal = 9.dp, vertical = 5.dp), color = barInk, fontSize = 12.sp)
        }
    }) {
        Box(Modifier.size(TOOL_WIDTH.dp, CAPTION_HEIGHT.dp).platformHover { hot = it }
            .background(if (hot && enabled) Color(0xFF27384F) else Color.Transparent)
            .semantics { contentDescription = label }.clickable(enabled = enabled, role = Role.Button, onClick = click),
            contentAlignment = Alignment.Center) {
            val color = when { active -> accent; enabled -> barInk; else -> Color(0xFF77869B) }
            if (loading) CircularProgressIndicator(Modifier.size(14.dp), color = accent, strokeWidth = 1.6.dp)
            else ToolIcon(tool, color, active)
        }
    }
}

@Composable
private fun ToolIcon(tool: Tool, color: Color, active: Boolean) {
    Canvas(Modifier.size(16.dp)) {
        val u = size.width / 20f
        val line = 1.7f * u
        fun p(x: Int, y: Int) = Offset(x*u, y*u)
        fun segment(x: Int, y: Int, x2: Int, y2: Int) =
            drawLine(color, p(x,y), p(x2,y2), line, StrokeCap.Round)
        when (tool) {
            Tool.MENU -> for (y in listOf(4,10,16)) segment(2,y,18,y)
            Tool.UPDATE -> {
                drawArc(color, -88f, -310f, false, p(3,3), Size(14*u,14*u), style = Stroke(line, cap = StrokeCap.Round))
                segment(16,1,16,6); segment(16,6,11,6)
            }
            Tool.SEARCH -> {
                drawCircle(color, 6*u, p(8,8), style = Stroke(line))
                segment(13,13,18,18)
            }
            Tool.CLEAR -> { segment(5,5,15,15); segment(5,15,15,5) }
            Tool.SETTINGS -> {
                drawCircle(color, 6*u, style = Stroke(line))
                drawCircle(color, 2.3f*u, style = Stroke(line))
                repeat(8) {
                    val angle = it * PI / 4
                    val v = Offset(cos(angle).toFloat()*u, sin(angle).toFloat()*u)
                    drawLine(color, center + v*6f, center + v*8.5f, line*1.5f, StrokeCap.Round)
                }
            }
            Tool.PIN -> {
                val pin = Path().apply {
                    moveTo(5*u,2*u); lineTo(15*u,2*u); lineTo(14*u,9*u); lineTo(17*u,13*u)
                    lineTo(3*u,13*u); lineTo(6*u,9*u); close()
                }
                if (active) drawPath(pin, color) else drawPath(pin, color, style = Stroke(line, join = StrokeJoin.Round))
                segment(10,13,10,19)
            }
        }
    }
}

@Composable
internal actual fun PlatformLibraryBar(actions: LibraryBarActions) {
    val caption = LocalCaption.current
    val window = LocalVideoWindow.current
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var searching by remember { mutableStateOf(false) }
    var request by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf(false) }
    fun find() {
        actions.showLibrary()
        searching = true
        request++
    }
    fun update() {
        if (actions.scanning || actions.busy) return
        val selected = actions.selectedSource?.takeIf { id -> actions.sources.any { it.share.uri == id } }
        if (selected == null && actions.sources.isNotEmpty()) picking = true else actions.refresh(selected)
    }
    fun pin() {
        if (!actions.compact) caption?.togglePin?.invoke()
    }
    val shortcut by rememberUpdatedState<(AwtKey) -> Boolean> { key ->
        when {
            key.isAltDown && key.keyCode == AwtKey.VK_SPACE -> caption?.context?.x = 96
            key.isControlDown && key.isShiftDown && key.keyCode == AwtKey.VK_T -> pin()
            key.isControlDown && key.isShiftDown && key.keyCode == AwtKey.VK_P -> actions.toggleCompact?.invoke()
            key.isControlDown && key.keyCode == AwtKey.VK_COMMA -> actions.settings()
            key.isControlDown && key.keyCode == AwtKey.VK_F -> find()
            key.modifiersEx == 0 && key.keyCode == AwtKey.VK_F5 -> update()
            else -> return@rememberUpdatedState false
        }
        true
    }
    DisposableEffect(window) {
        val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        val dispatcher = KeyEventDispatcher { key ->
            window != null && manager.focusedWindow === window && key.id == AwtKey.KEY_PRESSED && shortcut(key)
        }
        manager.addKeyEventDispatcher(dispatcher)
        onDispose { manager.removeKeyEventDispatcher(dispatcher) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().background(Color(0xFF111A2B))) {
        val wide = maxWidth >= WIDE_CAPTION.dp
        val pinned = actions.compact || caption?.pinned == true
        val pinLabel = if (actions.compact) "小窓は常に最前面" else if (pinned) "最前面固定を解除" else "最前面に固定"
        val field: @Composable (Modifier) -> Unit = { modifier ->
            LaunchedEffect(request, wide) {
                if (searching) focus.requestFocus()
            }
            Row(modifier.height(CAPTION_HEIGHT.dp).padding(vertical = 1.dp)
                .background(Color(0xFF1D2C41), RoundedCornerShape(4.dp)).padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                ToolIcon(Tool.SEARCH, if (searching) accent else Color(0xFF9EADC3), false)
                BasicTextField(value = actions.query, onValueChange = actions.search,
                    singleLine = true, cursorBrush = SolidColor(accent),
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = barInk, fontSize = 13.sp),
                    modifier = Modifier.weight(1f).padding(horizontal = 7.dp).focusRequester(focus)
                        .onFocusChanged { if (it.isFocused) { searching = true; actions.showLibrary() } }
                        .semantics { contentDescription = "タイトル・フォルダを検索" }
                        .onPreviewKeyEvent {
                            if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
                                focusManager.clearFocus(); searching = false; true
                            } else false
                        },
                    decorationBox = { input ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (actions.query.isEmpty()) Text("タイトル・フォルダを検索", color = Color(0xFFACBCD1),
                                fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            input()
                        }
                    })
                if (actions.query.isNotEmpty()) ToolButton(Tool.CLEAR, "検索を消去") { actions.search(""); find() }
                else if (wide) Text("Ctrl+F", Modifier.padding(end = 8.dp), color = Color(0xFF94A8C1), fontSize = 10.sp)
            }
        }
        Column {
            Row(Modifier.fillMaxWidth().height(CAPTION_HEIGHT.dp), verticalAlignment = Alignment.CenterVertically) {
                ToolButton(Tool.MENU, "ライブラリメニュー", active = actions.menuOpen) {
                    searching = false; focusManager.clearFocus(); actions.toggleMenu()
                }
                Box {
                    ToolButton(Tool.UPDATE, "ライブラリを更新 (F5)", enabled = !actions.busy && !actions.scanning,
                        loading = actions.scanning, click = ::update)
                    DropdownMenu(expanded = picking, onDismissRequest = { picking = false }) {
                        Text("更新する接続先", Modifier.padding(14.dp), color = accent, style = MaterialTheme.typography.labelLarge)
                        actions.sources.forEach { source ->
                            val share = source.share
                            DropdownMenuItem(text = {
                                Text(listOf(share.host, share.shareName, share.folder).filter { it.isNotBlank() }.joinToString(" / "),
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }, onClick = { picking = false; actions.refresh(share.uri) })
                        }
                    }
                }
                if (wide) field(Modifier.width(SEARCH_WIDTH.dp))
                else ToolButton(Tool.SEARCH, "検索 (Ctrl+F)", active = searching || actions.query.isNotEmpty()) {
                    if (searching) { focusManager.clearFocus(); searching = false } else find()
                }
                Spacer(Modifier.weight(1f))
                ToolButton(Tool.SETTINGS, "設定 (Ctrl+,)", click = actions.settings)
                ToolButton(Tool.PIN, pinLabel, active = pinned, enabled = !actions.compact, click = ::pin)
                Spacer(Modifier.width(BUTTONS_WIDTH.dp))
            }
            if (!wide && searching) field(Modifier.fillMaxWidth().padding(horizontal = 8.dp))
        }
        if (caption != null) {
            val context = caption.context
            Box(Modifier.offset(x = context.x.coerceAtLeast(0).dp, y = CAPTION_HEIGHT.dp)) {
                DropdownMenu(expanded = context.x >= 0, onDismissRequest = { context.x = -1 }) {
                    @Composable fun entry(label: String, enabled: Boolean = true, run: () -> Unit) {
                        DropdownMenuItem(text = { Text(label) }, enabled = enabled, onClick = { context.x = -1; run() })
                    }
                    entry(pinLabel, !actions.compact, ::pin)
                    actions.toggleCompact?.let { entry(if (actions.compact) "通常表示に戻す" else "小窓モード", run = it) }
                    actions.fullscreen?.let { entry("全画面表示", run = it) }
                    HorizontalDivider()
                    entry("ライブラリを更新", !actions.scanning && !actions.busy, ::update)
                    entry("設定", run = actions.settings)
                    HorizontalDivider()
                    entry("最小化", run = caption.minimize)
                    entry(if (caption.maximized) "元のサイズに戻す" else "最大化", run = caption.toggleMaximized)
                    entry("終了", run = caption.close)
                }
            }
        }
    }
}
