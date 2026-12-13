package jp.local.smbvideo.playback

import org.jetbrains.skiko.SkiaLayer
import java.awt.Component
import java.awt.Container
import java.awt.EventQueue
import java.awt.Rectangle
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyBoundsAdapter
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import javax.swing.RootPaneContainer
import javax.swing.SwingUtilities
import javax.swing.Timer

/** All rectangles are in the content pane's AWT logical coordinates. */
internal class VideoSurfaceDamage {
    private var previous: Rectangle? = null
    private var pending: Rectangle? = null

    fun changed(bounds: Rectangle?): Boolean {
        if (previous == bounds) return false
        previous?.let(::include)
        bounds?.let(::include)
        previous = bounds?.let { Rectangle(it) }
        return true
    }

    private fun include(bounds: Rectangle) {
        pending = pending?.union(bounds) ?: Rectangle(bounds)
    }

    fun drain(): Rectangle? = pending?.apply {
        // Cover rounding at both edges of the native peer on fractional DPI.
        grow(1, 1)
        pending = null
    }
}

/** Repair the scene exposed by moving/resizing an embedded native video peer. */
internal class VideoSurfaceRepaint(private val host: Container) : AutoCloseable {
    private var root: Container? = null
    private val damage = VideoSurfaceDamage()
    private var closed = false
    private val frame = Timer(16) { flush() }.apply { isRepeats = false }
    private val settle = Timer(80) {
        if (!closed) {
            host.doLayout()
            host.validate()
            root?.let { repaintScene(it, Rectangle(it.size)) }
        }
    }.apply { isRepeats = false }
    private val visibilityListener = HierarchyListener {
        if (it.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) changed()
    }
    private val componentListener = object : ComponentAdapter() {
        override fun componentMoved(e: ComponentEvent) = changed()
        override fun componentResized(e: ComponentEvent) = changed()
        override fun componentShown(e: ComponentEvent) = changed()
        override fun componentHidden(e: ComponentEvent) = changed()
    }
    private val hierarchyListener = object : HierarchyBoundsAdapter() {
        override fun ancestorMoved(e: HierarchyEvent) = changed()
        override fun ancestorResized(e: HierarchyEvent) = changed()
    }

    init {
        host.addComponentListener(componentListener)
        host.addHierarchyBoundsListener(hierarchyListener)
        host.addHierarchyListener(visibilityListener)
    }

    fun changed() {
        if (!EventQueue.isDispatchThread()) { EventQueue.invokeLater { changed() }; return }
        if (closed) return
        // SwingPanel sets its bounds in AWT logical units after the Compose frame.
        // Never overwrite those bounds with onSizeChanged's physical pixels.
        val window = SwingUtilities.getWindowAncestor(host)
        val pane = (window as? RootPaneContainer)?.contentPane ?: window
        if (pane != null && pane !== root) {
            damage.changed(null)
            flush()
            root = pane
        }
        val bounds = if (pane != null && host.isShowing) {
            SwingUtilities.convertRectangle(host, Rectangle(host.size), pane)
        } else null
        if (!damage.changed(bounds)) return
        // Do not restart the frame timer on every event: a long drag must keep painting.
        if (!frame.isRunning) frame.start()
        // Interop clipping is committed with the next Skia frame. Repair again
        // after the last geometry event so the old cleared/black cutout disappears.
        settle.restart()
    }

    private fun flush() {
        if (closed) return
        val dirty = damage.drain() ?: return
        host.doLayout()
        root?.let { repaintScene(it, dirty) }
    }

    private fun repaintScene(root: Container, dirty: Rectangle) {
        if (!root.isDisplayable) return
        val clip = dirty.intersection(Rectangle(root.size))
        if (!clip.isEmpty) root.repaint(clip.x, clip.y, clip.width, clip.height)
        fun redraw(component: Component) {
            if (component is SkiaLayer) runCatching { component.needRedraw() }
            if (component is Container) component.components.forEach(::redraw)
        }
        redraw(root)
    }

    override fun close() {
        if (!EventQueue.isDispatchThread()) { EventQueue.invokeLater { close() }; return }
        if (closed) return
        damage.changed(null)
        flush()
        closed = true
        frame.stop()
        settle.stop()
        host.removeComponentListener(componentListener)
        host.removeHierarchyBoundsListener(hierarchyListener)
        host.removeHierarchyListener(visibilityListener)
        root = null
    }
}
