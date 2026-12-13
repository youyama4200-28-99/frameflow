package jp.local.smbvideo.playback

import java.awt.Cursor
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent

internal fun FloatingActions?.handleShortcut(event: KeyEvent): Boolean {
    if (this == null || !event.isControlDown || event.isAltDown || event.isMetaDown) return false
    when (event.keyCode) {
        KeyEvent.VK_LEFT -> previous()
        KeyEvent.VK_RIGHT -> next()
        KeyEvent.VK_PLUS, KeyEvent.VK_EQUALS, KeyEvent.VK_ADD -> size.step(1f)
        KeyEvent.VK_SEMICOLON -> if (event.isShiftDown) size.step(1f) else return false // Japanese keyboard
        KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT -> size.step(-1f)
        KeyEvent.VK_0, KeyEvent.VK_NUMPAD0 -> size.reset()
        else -> return false
    }
    event.consume()
    return true
}

internal fun FloatingActions?.resizeWheel(event: MouseWheelEvent): Boolean {
    if (this == null || !event.isControlDown || event.isAltDown || event.isMetaDown) return false
    size.step(-event.preciseWheelRotation.toFloat())
    event.consume()
    return true
}

/** The lower handles end before the seek track. Keep the chosen diagonal for the whole drag. */
internal class FloatingResizeCorner {
    private val tracker = FloatingDragTracker()
    private var active: Corner? = null
    private var resize: ((Float, Float) -> Pair<Float, Float>)? = null

    private enum class Corner(val right: Boolean, val bottom: Boolean, val cursor: Int) {
        NW(false, false, Cursor.NW_RESIZE_CURSOR), NE(true, false, Cursor.NE_RESIZE_CURSOR),
        SW(false, true, Cursor.SW_RESIZE_CURSOR), SE(true, true, Cursor.SE_RESIZE_CURSOR)
    }

    private fun hit(event: MouseEvent): Corner? {
        val width = event.component.width
        val height = event.component.height
        if (event.x !in 0 until width || event.y !in 0 until height) return null
        return when {
            event.y < 13 && event.x < 13 -> Corner.NW
            event.y < 13 && event.x >= width - 13 -> Corner.NE
            event.y >= height - 10 && event.x < 8 -> Corner.SW
            event.y >= height - 10 && event.x >= width - 8 -> Corner.SE
            else -> null
        }
    }

    fun hover(event: MouseEvent, enabled: Boolean) {
        val cursor = if (enabled) (active ?: hit(event))?.cursor else null
        val component = event.component
        if (cursor != null) component.cursor = Cursor.getPredefinedCursor(cursor)
        else if (Corner.entries.any { it.cursor == component.cursor.type }) component.cursor = Cursor.getDefaultCursor()
    }

    fun press(event: MouseEvent, actions: FloatingActions?): Boolean {
        active = if (actions != null) hit(event) else null
        val corner = active ?: return false
        resize = actions?.size?.beginCorner(corner.right, corner.bottom)
        tracker.start(event.xOnScreen, event.yOnScreen)
        return true
    }

    fun drag(event: MouseEvent, actions: FloatingActions?): Boolean {
        if (active == null) return false
        val transform = event.component.graphicsConfiguration?.defaultTransform
        tracker.move(event.xOnScreen, event.yOnScreen, transform)?.let { (dx, dy) ->
            if (actions != null) resize?.invoke(dx, dy)?.let { (x, y) -> actions.moveTo(x, y) }
        }
        return true
    }

    fun release(event: MouseEvent, enabled: Boolean): Boolean {
        if (active == null) return false
        active = null
        resize = null
        tracker.end()
        hover(event, enabled)
        return true
    }
}
