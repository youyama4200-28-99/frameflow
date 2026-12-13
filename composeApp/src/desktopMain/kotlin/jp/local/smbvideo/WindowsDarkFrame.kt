package jp.local.smbvideo

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Window

/** Match the native Windows caption and one-pixel DWM border to the Compose theme. */
internal object WindowsDarkFrame {
    private interface DwmApi : StdCallLibrary {
        fun DwmSetWindowAttribute(hwnd: HWND, attribute: Int, value: IntByReference, size: Int): Int
    }

    private interface ClassBrushApi : StdCallLibrary {
        fun SetClassLongPtrW(hwnd: HWND, index: Int, value: Pointer): Pointer?
    }

    private interface BrushApi : StdCallLibrary {
        fun CreateSolidBrush(color: Int): Pointer?
    }

    private const val USE_IMMERSIVE_DARK_MODE = 20
    private const val LEGACY_USE_IMMERSIVE_DARK_MODE = 19
    private const val BORDER_COLOR = 34
    private const val CAPTION_COLOR = 35
    private const val TEXT_COLOR = 36
    private const val NO_BORDER = -2
    private const val CLASS_BACKGROUND_BRUSH = -10
    private val blackBrush by lazy {
        Native.load("gdi32", BrushApi::class.java).CreateSolidBrush(colorRef(0x090E1A))
    }

    fun apply(window: Window) {
        if (!window.isDisplayable) return
        runCatching {
            val dwm = Native.load("dwmapi", DwmApi::class.java)
            val hwnd = HWND(Native.getComponentPointer(window))
            // AWT/Skia can expose the Win32 class background for one frame while
            // the embedded video is resized. Make that native erase color dark too.
            blackBrush?.let { Native.load("user32", ClassBrushApi::class.java)
                .SetClassLongPtrW(hwnd, CLASS_BACKGROUND_BRUSH, it) }
            fun set(attribute: Int, value: Int): Int =
                dwm.DwmSetWindowAttribute(hwnd, attribute, IntByReference(value), Int.SIZE_BYTES)

            if (set(USE_IMMERSIVE_DARK_MODE, 1) != 0) set(LEGACY_USE_IMMERSIVE_DARK_MODE, 1)
            set(CAPTION_COLOR, colorRef(0x111A2B))
            set(BORDER_COLOR, NO_BORDER)
            set(TEXT_COLOR, colorRef(0xEAF2FF))
        }
    }

    private fun colorRef(rgb: Int): Int =
        ((rgb and 0xFF) shl 16) or (rgb and 0xFF00) or ((rgb shr 16) and 0xFF)
}
