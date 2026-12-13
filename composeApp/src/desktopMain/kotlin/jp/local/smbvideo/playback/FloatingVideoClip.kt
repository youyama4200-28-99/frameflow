package jp.local.smbvideo.playback

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.platform.win32.GDI32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.RECT
import java.awt.Component
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyListener
import java.awt.event.HierarchyBoundsAdapter
import java.awt.event.HierarchyEvent
import javax.swing.Timer

/** Compose clipping does not reach the heavyweight Canvas (mpv) or Panel (VLC). */
@Composable
internal fun FloatingVideoClip(peer: Component, enabled: Boolean) {
    if (!Platform.isWindows() || !enabled) return
    DisposableEffect(peer) {
        fun applyClip() {
            if (!peer.isDisplayable) return
            val hwnd = HWND(Native.getComponentPointer(peer))
            val rect = RECT()
            if (!User32.INSTANCE.GetClientRect(hwnd, rect) || rect.right < 6 || rect.bottom < 6) return
            // Win32 takes the ellipse diameter in device pixels and excludes the bottom/right boundary.
            val region = GDI32.INSTANCE.CreateRoundRectRgn(0, 0, rect.right + 1, rect.bottom + 1, 6, 6)
                ?: return
            // On success the system owns the region; only release it ourselves on failure.
            if (User32.INSTANCE.SetWindowRgn(hwnd, region, true) == 0) GDI32.INSTANCE.DeleteObject(region)
        }
        // AWT may replace the HWND's region when mixing heavy and lightweight
        // components during layout. Repair once after each burst of geometry changes.
        val settle = Timer(120) { applyClip() }.apply { isRepeats = false }
        val listener = object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) {
                applyClip()
                settle.restart()
            }
            override fun componentMoved(e: ComponentEvent) = settle.restart()
        }
        val ancestors = object : HierarchyBoundsAdapter() {
            override fun ancestorMoved(e: HierarchyEvent) = settle.restart()
            override fun ancestorResized(e: HierarchyEvent) = settle.restart()
        }
        val hierarchy = HierarchyListener { settle.restart() }
        peer.addComponentListener(listener)
        peer.addHierarchyListener(hierarchy)
        peer.addHierarchyBoundsListener(ancestors)
        applyClip()
        settle.start()
        onDispose {
            settle.stop()
            peer.removeComponentListener(listener)
            peer.removeHierarchyListener(hierarchy)
            peer.removeHierarchyBoundsListener(ancestors)
            if (peer.isDisplayable) User32.INSTANCE.SetWindowRgn(HWND(Native.getComponentPointer(peer)), null, true)
        }
    }
}
