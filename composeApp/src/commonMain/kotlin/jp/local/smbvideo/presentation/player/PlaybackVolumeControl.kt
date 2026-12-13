package jp.local.smbvideo.presentation.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.local.smbvideo.playback.PlayerAction
import jp.local.smbvideo.playback.PlayerSnapshot
import kotlin.math.roundToInt

/** Touch-accessible app volume. Windows keeps its separate native playback overlay. */
@Composable
fun PlaybackVolumeControl(
    snapshot: PlayerSnapshot,
    onCommand: (PlayerAction) -> Unit,
    modifier: Modifier = Modifier,
    onExpandedChange: (Boolean) -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }
    fun setExpanded(value: Boolean) {
        expanded = value
        onExpandedChange(value)
    }
    Box(modifier) {
        IconButton(
            onClick = { setExpanded(!expanded) },
            modifier = Modifier.size(48.dp).semantics { contentDescription = "音量調整" },
        ) {
            Text(if (snapshot.muted) "×" else "♪", color = Color.White, fontSize = 20.sp)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { setExpanded(false) },
            modifier = Modifier.width(88.dp),
            shape = RoundedCornerShape(18.dp),
            containerColor = Color(0xED151B24),
            tonalElevation = 0.dp,
        ) {
            Column(Modifier.padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${snapshot.volume}%", color = Color.White, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(8.dp))
                VerticalVolumeSlider(
                    value = snapshot.volume,
                    onValueChange = { onCommand(PlayerAction.SetVolume(it)) },
                )
                val label = if (snapshot.muted) "消音解除" else "消音"
                TextButton(onClick = { onCommand(PlayerAction.ToggleMute) }, modifier = Modifier.height(48.dp)) {
                    Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun VerticalVolumeSlider(value: Int, onValueChange: (Int) -> Unit) {
    val percent = value.coerceIn(0, 100)
    val changeVolume by rememberUpdatedState(onValueChange)
    // Unrotated bounds: the visible track, touch target and accessibility range share one geometry.
    Canvas(
        Modifier.width(48.dp).height(132.dp)
            .progressSemantics(percent.toFloat(), 0f..100f)
            .semantics {
                contentDescription = "アプリ音量"
                stateDescription = "$percent%"
                setProgress { requested ->
                    if (!requested.isFinite()) false
                    else { changeVolume(requested.coerceIn(0f, 100f).roundToInt()); true }
                }
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                    Key.DirectionUp, Key.DirectionRight -> { changeVolume((percent + 5).coerceAtMost(100)); true }
                    Key.DirectionDown, Key.DirectionLeft -> { changeVolume((percent - 5).coerceAtLeast(0)); true }
                    else -> false
                }
            }
            .focusable()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var lastPercent = -1
                    fun update(y: Float) {
                        val next = volumePercentAt(y, size.height.toFloat(), 6.dp.toPx())
                        if (next != lastPercent) { lastPercent = next; changeVolume(next) }
                    }
                    update(down.position.y)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        update(change.position.y)
                        change.consume()
                        if (!change.pressed) break
                    }
                }
            },
    ) {
        val inset = 6.dp.toPx()
        val bottom = size.height - inset
        val thumbY = bottom - (size.height - inset * 2) * percent / 100f
        val x = size.width / 2
        drawLine(Color.White.copy(alpha = .25f), Offset(x, inset), Offset(x, bottom), 4.dp.toPx(), StrokeCap.Round)
        drawLine(Color.White, Offset(x, thumbY), Offset(x, bottom), 4.dp.toPx(), StrokeCap.Round)
        drawCircle(Color.White, inset, Offset(x, thumbY))
    }
}

internal fun volumePercentAt(y: Float, height: Float, inset: Float): Int {
    val length = height - 2 * inset
    if (!y.isFinite() || !length.isFinite() || length <= 0) return 0
    return ((1f - ((y - inset) / length).coerceIn(0f, 1f)) * 100).roundToInt()
}
