package jp.local.smbvideo

import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.runtime.*
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.rememberWindowState
import jp.local.smbvideo.platform.createDesktopAppServices
import jp.local.smbvideo.playback.LocalVideoWindow

fun main(args: Array<String>) {
    if (args.contentEquals(arrayOf("--repair-missing-thumbnails"))) {
        jp.local.smbvideo.platform.repairMissingThumbnails()
        return
    }
    if (args.contentEquals(arrayOf("--self-test"))) {
        jp.local.smbvideo.platform.runPackagedSelfTest()
        return
    }
    if (args.contentEquals(arrayOf("--nas-self-test"))) {
        jp.local.smbvideo.platform.runNasSelfTest()
        return
    }
    application {
    val services = androidx.compose.runtime.remember { createDesktopAppServices() }
    var compact by remember { mutableStateOf(false) }
    var pinned by remember { mutableStateOf(false) }
    val context = remember { CaptionContext() }
    var fullscreen by remember { mutableStateOf(false) }
    val windowState = rememberWindowState(width = 1000.dp, height = 760.dp)
    var savedSize by remember { mutableStateOf(windowState.size) }
    var savedPosition by remember { mutableStateOf(windowState.position) }
    var savedPlacement by remember { mutableStateOf(windowState.placement) }
    val toggleCompact: () -> Unit = {
        if (!compact) {
            if (fullscreen) {
                windowState.size = savedSize
                windowState.position = savedPosition
                windowState.placement = savedPlacement
                fullscreen = false
            }
            savedSize = windowState.size
            savedPosition = windowState.position
            savedPlacement = windowState.placement
            windowState.placement = WindowPlacement.Floating
            windowState.size = DpSize(560.dp, 520.dp)
        } else {
            windowState.size = savedSize
            windowState.position = savedPosition
            windowState.placement = savedPlacement
        }
        compact = !compact
    }
    val toggleFullscreen: () -> Unit = {
        if (!fullscreen) {
            if (compact) {
                windowState.size = savedSize
                windowState.position = savedPosition
                windowState.placement = savedPlacement
                compact = false
            }
            savedSize = windowState.size
            savedPosition = windowState.position
            savedPlacement = windowState.placement
        } else {
            // The HWND controller restores the exact style and monitor-relative bounds.
        }
        fullscreen = !fullscreen
    }
    val currentFullscreen by rememberUpdatedState(fullscreen)
    val currentToggleFullscreen by rememberUpdatedState(toggleFullscreen)
    DisposableEffect(Unit) {
        val dispatcher = java.awt.KeyEventDispatcher { event ->
            if (event.id == java.awt.event.KeyEvent.KEY_PRESSED &&
                event.keyCode == java.awt.event.KeyEvent.VK_ESCAPE && currentFullscreen
            ) {
                currentToggleFullscreen()
                true
            } else false
        }
        val manager = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
        manager.addKeyEventDispatcher(dispatcher)
        onDispose { manager.removeKeyEventDispatcher(dispatcher) }
    }
    androidx.compose.runtime.LaunchedEffect(services) {
        while (true) {
            try { services.scanner.scanDue() } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { /* The scanner persists a redacted per-share error. */ }
            kotlinx.coroutines.delay(3_600_000L)
        }
    }
    Window(
        onCloseRequest = ::exitApplication,
        title = "FRAMEFLOW — SMB Video Library" + if (System.getProperty("frameflow.internalBundle") == "true") " [mpv同梱・検証用]" else "",
        state = windowState,
        alwaysOnTop = pinned || compact || fullscreen,
        undecorated = true,
    ) {
        val fullscreenController = remember(window) { WindowsBorderlessFullscreen(window) }
        DisposableEffect(window) {
            // Heavyweight video surfaces resize before Compose redraws. Keep the
            // temporarily exposed native/Swing backing surfaces dark, not white.
            window.background = java.awt.Color.BLACK
            window.minimumSize = java.awt.Dimension(410, 300)
            window.rootPane.background = java.awt.Color.BLACK
            window.layeredPane.background = java.awt.Color.BLACK
            window.contentPane.background = java.awt.Color.BLACK
            window.contentPane.components.forEach { it.background = java.awt.Color.BLACK }
            java.awt.EventQueue.invokeLater {
                fullscreenController.enableResizeFrame()
                WindowsDarkFrame.apply(window)
            }
            onDispose { }
        }
        LaunchedEffect(fullscreen, fullscreenController) {
            val updateWindow = Runnable {
                if (fullscreen) fullscreenController.enter() else fullscreenController.exit()
            }
            if (java.awt.EventQueue.isDispatchThread()) updateWindow.run()
            else java.awt.EventQueue.invokeAndWait(updateWindow)
        }
        DisposableEffect(fullscreenController) {
            onDispose {
                if (java.awt.EventQueue.isDispatchThread()) fullscreenController.exit()
                else java.awt.EventQueue.invokeLater(fullscreenController::exit)
            }
        }
        val maximized = windowState.placement == WindowPlacement.Maximized
        var restoreSize by remember(window) { mutableStateOf(window.size) }
        val controls = LibraryWindowControls(
            maximized = maximized,
            minimize = { windowState.isMinimized = true },
            toggleMaximized = {
                if (!maximized) restoreSize = window.size
                windowState.placement = if (maximized) WindowPlacement.Floating else WindowPlacement.Maximized
            },
            close = ::exitApplication,
            pinned = pinned,
            togglePin = { pinned = !pinned },
            context = context,
        )
        CompositionLocalProvider(LocalVideoWindow provides window, LocalCaption provides controls) {
            Box(Modifier.fillMaxSize()) {
                SmbVideoApp(
                    services,
                    desktopLibrary = true,
                    compactWindow = compact,
                    onToggleCompact = toggleCompact,
                    fullscreenWindow = fullscreen,
                    onToggleFullscreen = toggleFullscreen,
                )
                if (!fullscreen && !windowState.isMinimized) WindowsTitleBar(window, controls, restoreSize)
            }
        }
    }
    }
}
