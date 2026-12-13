package jp.local.smbvideo.playback

import android.content.ComponentName
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken

/** Preserve queue navigation and speed settings when removing Media3's duplicate controller. */
@Composable
actual fun PlatformPlaybackMenuExtras(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var speedMenu by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var hasPrevious by remember { mutableStateOf(false) }
    var hasNext by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val future = MediaController.Builder(context,
            SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        var disposed = false
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                speed = player.playbackParameters.speed
                hasPrevious = player.hasPreviousMediaItem()
                hasNext = player.hasNextMediaItem()
            }
        }
        future.addListener({
            if (!disposed) runCatching { future.get() }.onSuccess { player ->
                controller = player
                speed = player.playbackParameters.speed
                hasPrevious = player.hasPreviousMediaItem()
                hasNext = player.hasNextMediaItem()
                player.addListener(listener)
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            controller?.removeListener(listener)
            controller = null
            MediaController.releaseFuture(future)
        }
    }
    DropdownMenuItem(text = { Text("前の動画") }, enabled = hasPrevious, onClick = {
        controller?.seekToPreviousMediaItem(); onDismiss()
    })
    DropdownMenuItem(text = { Text("次の動画") }, enabled = hasNext, onClick = {
        controller?.seekToNextMediaItem(); onDismiss()
    })
    DropdownMenuItem(text = { Text("再生速度：${speed}倍") }, enabled = controller != null,
        onClick = { speedMenu = !speedMenu })
    if (speedMenu) listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { value ->
        DropdownMenuItem(text = { Text("${value}倍") }, onClick = {
            controller?.setPlaybackSpeed(value); speed = value; onDismiss()
        })
    }
    HorizontalDivider()
}
