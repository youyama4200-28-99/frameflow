package jp.local.smbvideo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import jp.local.smbvideo.data.ScanSource

internal data class LibraryBarActions(
    val query: String,
    val search: (String) -> Unit,
    val showLibrary: () -> Unit,
    val menuOpen: Boolean,
    val toggleMenu: () -> Unit,
    val settings: () -> Unit,
    val sources: List<ScanSource>,
    val selectedSource: String?,
    val scanning: Boolean,
    val busy: Boolean,
    val refresh: (String?) -> Unit,
    val compact: Boolean,
    val toggleCompact: (() -> Unit)?,
    val fullscreen: (() -> Unit)?,
)

@Composable
internal expect fun PlatformLibraryBar(actions: LibraryBarActions)

internal class CompactControl(val active: Boolean, val toggle: () -> Unit)
internal val LocalCompactControl = staticCompositionLocalOf<CompactControl?> { null }
