package jp.local.smbvideo.playback

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntRect

/** Session preference relative to the automatic size. Only the floating layout measures it. */
internal class FloatingPlayerSize {
    private var scale by mutableFloatStateOf(1f)
    private var base = 1f
    private var aspect = 1f
    private var minimum = 1f
    private var maximum = 1f

    fun measure(defaultWidth: Int, availableWidth: Int, availableHeight: Int, ratio: Float, minWidth: Int): Int {
        if (availableWidth <= 0 || availableHeight <= 0) return 0
        aspect = ratio
        val limit = (availableHeight * ratio).roundToInt().coerceIn(1, availableWidth)
        base = defaultWidth.coerceIn(1, limit).toFloat()
        minimum = minOf(minWidth / base, .75f)
        maximum = limit / base
        return (scale.coerceIn(minimum, maximum) * base).roundToInt().coerceIn(1, limit)
    }

    private fun adjust(delta: Float) {
        // Clamp before applying the delta too, so reversing direction at a window edge works immediately.
        scale = (scale.coerceIn(minimum, maximum) + delta).coerceIn(minimum, maximum)
    }

    fun step(steps: Float) = adjust(steps * .1f)
    fun reset() { scale = 1f }

    private var viewport = IntRect.Zero
    private var player = IntRect.Zero
    private var margin = 0

    fun placed(bounds: IntRect, width: Int, height: Int, inset: Int) {
        player = bounds
        viewport = IntRect(0, 0, width, height)
        margin = inset
    }

    // Capture the rendered bounds once. Clamping after a window resize may have
    // shifted the panel away from the position requested by the previous drag.
    fun beginCorner(right: Boolean, bottom: Boolean): (Float, Float) -> Pair<Float, Float> {
        val start = player
        val area = viewport
        val roomX = if (right) area.width - start.left else start.right
        val roomY = if (bottom) area.height - start.top else start.bottom
        val limit = minOf(roomX, (roomY * aspect).roundToInt()).coerceAtLeast(start.width)
        val smallest = (minimum * base).roundToInt().coerceAtMost(start.width)
        val slope = 1f / aspect
        var width = start.width.toFloat()
        return { dx, dy ->
            val horizontal = if (right) dx else -dx
            val vertical = if (bottom) dy else -dy
            width = (width + (horizontal + vertical * slope) / (1f + slope * slope))
                .coerceIn(smallest.toFloat(), limit.toFloat())
            scale = width / base
            val newRight = if (right) start.left + width.roundToInt() else start.right
            val newBottom = if (bottom) start.top + (width.roundToInt() * slope).roundToInt() else start.bottom
            (newRight + margin - area.width).toFloat() to (newBottom + margin - area.height).toFloat()
        }
    }
}
