package jp.local.smbvideo.playback

import java.awt.geom.AffineTransform

/** Screen-space deltas avoid feedback when the video surface itself moves. */
internal class FloatingDragTracker {
    private var last: Pair<Int, Int>? = null
    private var active = false
    fun start(x: Int, y: Int) { last = x to y; active = false }
    fun end() { last = null; active = false }
    fun move(x: Int, y: Int, transform: AffineTransform? = null): Pair<Float, Float>? {
        val previous = last ?: return null
        val dx = x - previous.first
        val dy = y - previous.second
        if (!active && dx * dx + dy * dy < 36) return null
        active = true
        last = x to y
        // MouseEvent screen positions use AWT user space. Compose places the panel in pixels.
        return (dx * (transform?.scaleX ?: 1.0)).toFloat() to (dy * (transform?.scaleY ?: 1.0)).toFloat()
    }
}
