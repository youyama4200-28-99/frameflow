package jp.local.smbvideo.playback

import kotlin.test.Test
import kotlin.test.assertEquals

class FloatingPlayerSizeTest {
    private val size = FloatingPlayerSize()
    private fun width() = size.measure(500, 1000, 450, 16f / 9, 300)

    @Test fun stepsClampAndReverseImmediately() {
        assertEquals(500, width())
        size.step(50f)
        assertEquals(800, width())
        size.step(-1f)
        assertEquals(750, width())
        size.step(-50f)
        assertEquals(300, width())
        size.step(1f)
        assertEquals(350, width())
        size.reset()
        assertEquals(500, width())
    }

    @Test fun cornerFollowsTheDiagonalAndKeepsRelativeSize() {
        width()
        size.placed(androidx.compose.ui.unit.IntRect(100, 100, 600, 381), 1000, 450, 12)
        size.beginCorner(false, false)(-80f, -45f)
        assertEquals(580, width())
        assertEquals(232, size.measure(200, 600, 500, .5f, 300))
        assertEquals(130, size.measure(200, 600, 260, .5f, 300))
        assertEquals(580, width())
    }

    @Test fun eachCornerKeepsTheOppositePointFixedAndStopsAtTheEdge() {
        for (right in listOf(false, true)) for (bottom in listOf(false, true)) {
            size.reset()
            size.measure(400, 800, 600, 2f, 300)
            size.placed(androidx.compose.ui.unit.IntRect(200, 200, 600, 400), 800, 600, 12)
            val drag = size.beginCorner(right, bottom)
            val dx = if (right) 80f else -80f
            val dy = if (bottom) 40f else -40f
            val offset = drag(dx, dy)
            assertEquals(if (right) -108f else -188f, offset.first)
            assertEquals(if (bottom) -148f else -188f, offset.second)
            assertEquals(480, size.measure(400, 800, 600, 2f, 300))
            drag(dx * 10, dy * 10)
            assertEquals(600, size.measure(400, 800, 600, 2f, 300))
        }
    }
}
