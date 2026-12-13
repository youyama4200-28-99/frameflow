package jp.local.smbvideo.playback

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// Desktop already exposes these actions through its native player overlay and Escape.
@Composable
actual fun PlatformPlayerBackHandler(enabled: Boolean, onBack: () -> Unit) = Unit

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
) = Unit

@Composable
actual fun PlatformPlaybackMenuExtras(onDismiss: () -> Unit) = Unit
