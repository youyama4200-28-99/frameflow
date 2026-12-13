package jp.local.smbvideo

import android.os.Bundle
import android.os.Build
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.util.Rational
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import jp.local.smbvideo.platform.createAndroidAppServices
import jp.local.smbvideo.playback.videoAspectRatio
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private var pip by mutableStateOf(false)
    private var fullscreen by mutableStateOf(false)
    val isFullscreen: Boolean get() = fullscreen
    private var normalCutoutMode: Int? = null
    private var controller by mutableStateOf<MediaController?>(null)
    private var connectionFailed by mutableStateOf(false)
    private var playerBounds: android.graphics.Rect? = null
    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { updatePip() }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fullscreen = savedInstanceState?.getBoolean("player.fullscreen") ?: false
        if (Build.VERSION.SDK_INT >= 28) {
            normalCutoutMode = window.attributes.layoutInDisplayCutoutMode
        }
        updateSystemBars()
        val services = createAndroidAppServices(applicationContext)
        jp.local.smbvideo.sync.LibraryScanWorker.schedule(applicationContext)
        setContent {
            if (controller != null) SmbVideoApp(
                services, pip, controller?.currentMediaItem?.mediaId,
                fullscreenWindow = fullscreen,
                onToggleFullscreen = { setPlayerFullscreen(!fullscreen) },
            )
            else if (connectionFailed) androidx.compose.material3.Text("再生サービスに接続できません。アプリを開き直してください")
            else androidx.compose.material3.Text("再生サービスに接続中…")
        }
        val future = MediaController.Builder(this, SessionToken(this, ComponentName(this, jp.local.smbvideo.playback.PlaybackService::class.java))).buildAsync()
        controllerFuture = future
        future.addListener({
            if (!isDestroyed) runCatching { future.get() }.onSuccess {
                controller = it
                it.addListener(listener)
                updatePip()
            }.onFailure { connectionFailed = true }
        }, ContextCompat.getMainExecutor(this))
    }

    fun setPlayerFullscreen(enabled: Boolean) {
        fullscreen = enabled
        updateSystemBars()
    }

    private fun updateSystemBars() {
        val immersive = fullscreen && !pip
        // Preserve pre-edge-to-edge behavior on older Android versions when returning.
        WindowCompat.setDecorFitsSystemWindows(window, !immersive)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (immersive)
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES else normalCutoutMode ?: layoutInDisplayCutoutMode
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (immersive) hide(WindowInsetsCompat.Type.systemBars())
            else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateSystemBars()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("player.fullscreen", fullscreen)
        super.onSaveInstanceState(outState)
    }

    private fun pipAvailable() = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    private fun pipParams(): PictureInPictureParams {
        val size = controller?.videoSize
        val displayRatio = size?.let { videoAspectRatio(it.width, it.height, it.pixelWidthHeightRatio) }
        val ratio = when {
            displayRatio == null -> Rational(16, 9)
            displayRatio <= 1f / 2.39f -> Rational(100, 239)
            displayRatio >= 2.39f -> Rational(239, 100)
            else -> Rational((displayRatio * 100_000).roundToInt(), 100_000)
                .coerceAtLeast(Rational(100, 239))
        }
        return PictureInPictureParams.Builder().setAspectRatio(ratio).apply {
            playerBounds?.let { setSourceRectHint(it) }
            if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(controller?.isPlaying == true)
        }.build()
    }
    fun updatePlayerBounds(bounds: android.graphics.Rect) {
        if (!bounds.isEmpty && bounds != playerBounds && !isInPictureInPictureMode) {
            playerBounds = bounds
            updatePip()
        }
    }
    private fun updatePip() { if (pipAvailable()) setPictureInPictureParams(pipParams()) }
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && pipAvailable() && controller?.isPlaying == true) enterPictureInPictureMode(pipParams())
    }
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pip = isInPictureInPictureMode
        updateSystemBars()
    }
    override fun onDestroy() {
        controller?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }
}
