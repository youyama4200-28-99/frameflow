package jp.local.smbvideo.playback

import kotlin.test.*
import java.awt.geom.AffineTransform

class FloatingDragTrackerTest {
    @Test fun convertsLogicalDeltasToComposePixelsOnce() {
        val drag = FloatingDragTracker()
        val transform = AffineTransform.getScaleInstance(1.25, 1.5)
        drag.start(-100, 200)
        assertEquals(12.5f to -6f, drag.move(-90, 196, transform))
        assertEquals(-1.25f to 1.5f, drag.move(-91, 197, transform))
    }

    @Test fun ignoresClickJitterAndUsesScreenDeltas() {
        val drag = FloatingDragTracker()
        assertNull(drag.move(20, 20))
        drag.start(100, 100)
        assertNull(drag.move(102, 102))
        assertEquals(10f to 5f, drag.move(110, 105))
        assertEquals(-2f to 3f, drag.move(108, 108))
        drag.end()
        assertNull(drag.move(200, 200))
    }

    @Test fun newPressResetsPreviousDrag() {
        val drag = FloatingDragTracker()
        drag.start(100, 100)
        drag.move(200, 200)
        drag.start(-100, 50)
        assertNull(drag.move(-99, 51))
        assertEquals(-10f to 0f, drag.move(-110, 50))
    }
}
