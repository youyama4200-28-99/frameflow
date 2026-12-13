package jp.local.smbvideo

import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.platform.win32.WinUser
import java.awt.Window
import java.awt.EventQueue

/**
 * Makes the existing AWT peer borderless without disposing it.
 *
 * Compose's exclusive fullscreen or a dynamic undecorated Window recreates the
 * native peer and blanks VLC's heavyweight video surface. Updating the HWND in
 * place keeps the Swing/VLC child attached while covering the entire monitor.
 */
internal class WindowsBorderlessFullscreen(private val window: Window) {
    private val user32 = User32.INSTANCE
    private var active = false
    private var savedStyle = 0
    private var savedBounds: RECT? = null

    fun enableResizeFrame() {
        if (!window.isDisplayable || active) return
        val handle = HWND(Native.getComponentPointer(window))
        val style = user32.GetWindowLong(handle, WinUser.GWL_STYLE)
        val frame = WinUser.WS_THICKFRAME or WinUser.WS_SYSMENU or WinUser.WS_MINIMIZEBOX or WinUser.WS_MAXIMIZEBOX
        user32.SetWindowLong(handle, WinUser.GWL_STYLE, style or frame)
        check(user32.SetWindowPos(handle, null, 0, 0, 0, 0,
            WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE or WinUser.SWP_NOZORDER or WinUser.SWP_FRAMECHANGED)) {
            "Could not apply the borderless resize frame"
        }
        refreshLayout()
    }

    fun enter() {
        if (active || !window.isDisplayable) return
        val handle = HWND(Native.getComponentPointer(window))
        val bounds = RECT()
        check(user32.GetWindowRect(handle, bounds)) { "Could not read the window bounds" }
        val monitor = user32.MonitorFromWindow(handle, WinUser.MONITOR_DEFAULTTONEAREST)
        val monitorInfo = WinUser.MONITORINFO()
        check(user32.GetMonitorInfo(monitor, monitorInfo).booleanValue()) { "Could not read the monitor bounds" }

        savedStyle = user32.GetWindowLong(handle, WinUser.GWL_STYLE)
        savedBounds = bounds
        val borderless = savedStyle and (WinUser.WS_CAPTION or WinUser.WS_THICKFRAME).inv()
        user32.SetWindowLong(handle, WinUser.GWL_STYLE, borderless)
        val target = monitorInfo.rcMonitor
        check(user32.SetWindowPos(
            handle,
            null,
            target.left,
            target.top,
            target.right - target.left,
            target.bottom - target.top,
            WinUser.SWP_NOZORDER or WinUser.SWP_FRAMECHANGED or WinUser.SWP_SHOWWINDOW,
        )) { "Could not enter borderless fullscreen" }
        active = true
        refreshLayout()
    }

    fun exit() {
        if (!active) return
        val handle = HWND(Native.getComponentPointer(window))
        val bounds = savedBounds ?: return
        user32.SetWindowLong(handle, WinUser.GWL_STYLE, savedStyle)
        user32.SetWindowPos(
            handle,
            null,
            bounds.left,
            bounds.top,
            bounds.right - bounds.left,
            bounds.bottom - bounds.top,
            WinUser.SWP_NOZORDER or WinUser.SWP_FRAMECHANGED or WinUser.SWP_SHOWWINDOW,
        )
        // Restoring WS_THICKFRAME can briefly expose the native resize insets.
        // Reapply the dark DWM frame without touching Compose during shutdown.
        WindowsDarkFrame.apply(window)
        active = false
        savedBounds = null
        refreshLayout()
    }

    private fun refreshLayout() {
        // Win32 changes the client insets without recreating the AWT peer.
        // Revalidate after its resize message, not only before the style change.
        EventQueue.invokeLater {
            if (window.isDisplayable) {
                window.invalidate()
                window.validate()
                window.repaint()
            }
        }
    }
}
