package jp.local.smbvideo.playback

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
actual fun PlatformPlayerBackHandler(enabled: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
}

/** Remains available in expanded mode, even without mouse hover or a keyboard. */
@Composable
actual fun PlatformPlayerWindowControls(
    expanded: Boolean,
    fullscreen: Boolean,
    onCollapse: () -> Unit,
    onToggleFullscreen: () -> Unit,
    modifier: Modifier,
    menuExpanded: Boolean,
    onToggleMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    menuContent: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    if (!expanded && !fullscreen) return
    Box(modifier) {
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            WindowButton("プレイヤーを縮小", onCollapse) {
                val color = Color.White
                val stroke = 2.dp.toPx()
                drawLine(color, Offset(size.width * .78f, size.height * .5f), Offset(size.width * .22f, size.height * .5f), stroke, StrokeCap.Round)
                drawLine(color, Offset(size.width * .22f, size.height * .5f), Offset(size.width * .5f, size.height * .22f), stroke, StrokeCap.Round)
                drawLine(color, Offset(size.width * .22f, size.height * .5f), Offset(size.width * .5f, size.height * .78f), stroke, StrokeCap.Round)
            }
            Row {
                Box {
                    IconButton(
                        onClick = onToggleMenu,
                        modifier = Modifier.size(48.dp).semantics { contentDescription = "再生メニュー" },
                    ) { Text("︙", color = Color.White) }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = onDismissMenu) {
                        menuContent()
                    }
                }
            WindowButton(if (fullscreen) "全画面解除" else "全画面", onToggleFullscreen) {
                val color = Color.White
                val stroke = 2.dp.toPx()
                for (x in listOf(.18f, .82f)) for (y in listOf(.18f, .82f)) {
                    val cornerX = if (fullscreen) if (x < .5f) .38f else .62f else x
                    val cornerY = if (fullscreen) if (y < .5f) .38f else .62f else y
                    val targetX = if (fullscreen) x else if (x < .5f) .4f else .6f
                    val targetY = if (fullscreen) y else if (y < .5f) .4f else .6f
                    val origin = Offset(size.width * cornerX, size.height * cornerY)
                    drawLine(color, origin, Offset(size.width * targetX, origin.y), stroke, StrokeCap.Round)
                    drawLine(color, origin, Offset(origin.x, size.height * targetY), stroke, StrokeCap.Round)
                }
            }
            }
        }
    }
}

@Composable
private fun WindowButton(description: String, onClick: () -> Unit, glyph: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp).background(Color.Black.copy(alpha = .35f), RoundedCornerShape(6.dp))
            .semantics { contentDescription = description },
    ) {
        Canvas(Modifier.size(24.dp), onDraw = glyph)
    }
}
