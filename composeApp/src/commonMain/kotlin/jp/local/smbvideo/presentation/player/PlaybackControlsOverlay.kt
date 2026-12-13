package jp.local.smbvideo.presentation.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay

@Composable
internal fun PlaybackControlsOverlay(
    videoId: String,
    isPlaying: Boolean,
    draggable: Boolean,
    onDrag: (Offset) -> Unit,
    controls: @Composable BoxScope.((Boolean) -> Unit) -> Unit,
) {
    var visible by remember(videoId) { mutableStateOf(true) }
    var gestureInProgress by remember(videoId) { mutableStateOf(false) }
    var volumeMenuOpen by remember(videoId) { mutableStateOf(false) }
    var hasFocus by remember(videoId) { mutableStateOf(false) }
    val drag by rememberUpdatedState(onDrag)
    val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = 3_000L,
        containsIcons = true,
        containsText = true,
        containsControls = true,
    ) ?: 3_000L

    LaunchedEffect(isPlaying) {
        if (!isPlaying) visible = true
    }
    LaunchedEffect(isPlaying, visible, gestureInProgress, volumeMenuOpen, hasFocus, timeout, videoId) {
        if (isPlaying && visible && !gestureInProgress && !volumeMenuOpen && !hasFocus) {
            delay(timeout)
            visible = false
        }
    }

    Box(
        Modifier.fillMaxSize()
            .onFocusChanged { hasFocus = it.hasFocus }
            .focusGroup()
            .pointerInput(videoId) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    gestureInProgress = true
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                        } while (event.changes.any { it.pressed })
                    } finally {
                        gestureInProgress = false
                    }
                }
            },
    ) {
        val dragModifier = if (draggable) Modifier.pointerInput(videoId) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var total = Offset.Zero
                var dragging = false
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    val delta = change.positionChange()
                    total += delta
                    if (dragging || total.getDistance() > viewConfiguration.touchSlop) {
                        change.consume()
                        drag(if (dragging) delta else total)
                        dragging = true
                    }
                } while (change.pressed)
            }
        } else Modifier
        Box(
            Modifier.fillMaxSize().then(dragModifier)
                .semantics { contentDescription = "再生映像" }
                .clickable(
                    interactionSource = null,
                    indication = null,
                    onClickLabel = if (visible) "再生操作を隠す" else "再生操作を表示",
                ) { visible = !visible },
        )
        if (visible) controls { volumeMenuOpen = it }
    }
}
