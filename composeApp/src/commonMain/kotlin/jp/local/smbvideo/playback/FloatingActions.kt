package jp.local.smbvideo.playback

import androidx.compose.runtime.compositionLocalOf

/** The native video surface covers Compose controls only in the desktop mini-player. */
internal class FloatingActions(
    val title: String,
    val favorite: Boolean,
    val toggleFavorite: () -> Unit,
    val size: FloatingPlayerSize,
    val moveTo: (Float, Float) -> Unit,
    val previous: () -> Unit,
    val next: () -> Unit,
    val menu: () -> Unit,
)

internal val LocalFloatingActions = compositionLocalOf<FloatingActions?> { null }
