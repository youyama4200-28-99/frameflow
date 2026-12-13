package jp.local.smbvideo.playback

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import jp.local.smbvideo.domain.MediaTrack
import jp.local.smbvideo.domain.HighlightSegment
import jp.local.smbvideo.domain.PlayMode
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.smb.SmbCredentials

data class PlayerCommand(
    val sequence: Long,
    val action: PlayerAction,
)

sealed interface PlayerAction {
    data object PlayPause : PlayerAction
    data class SetVolume(val percent: Int) : PlayerAction
    data object ToggleMute : PlayerAction
    data class SeekBy(val deltaMs: Long) : PlayerAction
    data class SeekTo(val positionMs: Long) : PlayerAction
    data class SelectAudio(val trackId: String) : PlayerAction
    data class SelectSubtitle(val trackId: String?) : PlayerAction
}

data class PlayerSnapshot(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val isPlaying: Boolean = false,
    val audioTracks: List<MediaTrack> = emptyList(),
    val subtitleTracks: List<MediaTrack> = emptyList(),
    val thumbnailPath: String? = null,
    val error: String? = null,
    val videoId: String? = null,
    val ended: Boolean = false,
    val volume: Int = 100,
    val muted: Boolean = false,
    val videoAspectRatio: Float? = null,
    val discoveryMode: PlayMode = PlayMode.STANDARD,
    val discoveryPool: List<VideoAsset> = emptyList(),
    val discoveryToken: Long? = null,
    val desktopGeneration: Long? = null,
) {
    internal fun matchesDesktopSession(selectedId: String?, readyId: String?, generation: Long): Boolean =
        videoId != null && videoId == selectedId && videoId == readyId && desktopGeneration == generation
}

internal fun videoAspectRatio(width: Int?, height: Int?, pixelRatio: Float = 1f, rotation: Int = 0): Float? {
    if (width == null || height == null || width <= 0 || height <= 0) return null
    val ratio = width.toFloat() / height * pixelRatio
    val displayedRatio = if (rotation % 180 == 0) ratio else 1f / ratio
    return displayedRatio.takeIf { it.isFinite() && it > 0f }
}

data class PlaybackBackendOption(
    val id: String,
    val label: String,
    val available: Boolean,
    val detail: String,
)

@Composable
expect fun PlatformVideoPlayer(
    video: VideoAsset?,
    queue: List<VideoAsset>,
    credentials: SmbCredentials?,
    resumePositionMs: Long,
    command: PlayerCommand?,
    onSnapshot: (PlayerSnapshot) -> Unit,
    modifier: Modifier,
    restartToken: Long = 0,
    onToggleWindowExpanded: () -> Unit = {},
    onToggleFullscreen: () -> Unit = {},
    highlights: List<HighlightSegment> = emptyList(),
    isWindowExpanded: Boolean = false,
    isFullscreen: Boolean = false,
    backendId: String? = null,
    onFloatingDrag: (Float, Float) -> Unit = { _, _ -> },
    discoveryMode: PlayMode = PlayMode.STANDARD,
    discoveryPool: List<VideoAsset> = emptyList(),
)

expect fun platformEpochMillis(): Long
expect fun platformDayKey(): Long

expect fun Modifier.platformHover(onChange: (Boolean) -> Unit): Modifier
expect fun platformNativePlaybackOverlay(): Boolean

/** Platform back navigation and touch-accessible expansion controls; no-op on desktop. */
@Composable
expect fun PlatformPlayerBackHandler(enabled: Boolean, onBack: () -> Unit)

@Composable
expect fun PlatformPlayerWindowControls(
    expanded: Boolean,
    fullscreen: Boolean,
    onCollapse: () -> Unit,
    onToggleFullscreen: () -> Unit,
    modifier: Modifier,
    menuExpanded: Boolean,
    onToggleMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    menuContent: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
)

/** Keeps actions formerly supplied by a platform controller in the single shared menu. */
@Composable
expect fun PlatformPlaybackMenuExtras(onDismiss: () -> Unit)

expect suspend fun platformLoadThumbnail(path: String): ImageBitmap?
expect fun platformPlaybackBackendOptions(): List<PlaybackBackendOption>
expect fun platformSelectedPlaybackBackend(): String
expect fun platformSelectPlaybackBackend(id: String): Boolean
expect fun platformConfigureMpvRuntime(): Boolean
