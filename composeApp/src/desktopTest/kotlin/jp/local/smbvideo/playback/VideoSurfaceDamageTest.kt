package jp.local.smbvideo.playback

import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoSurfaceDamageTest {
    @Test fun includesOldIntermediateAndFinalBoundsOncePerFrame() {
        val damage = VideoSurfaceDamage()
        damage.changed(Rectangle(10, 20, 100, 80))
        damage.drain()
        damage.changed(Rectangle(35, 10, 100, 60))
        damage.changed(Rectangle(20, 15, 50, 25))
        assertEquals(Rectangle(9, 9, 127, 92), damage.drain())
        assertNull(damage.drain())
        assertFalse(damage.changed(Rectangle(20, 15, 50, 25)))
        assertNull(damage.drain())
    }

    @Test fun hidingAndShowingInvalidateOnlyTheLastAndNewAreas() {
        val damage = VideoSurfaceDamage()
        damage.changed(Rectangle(-10, 5, 60, 40))
        damage.drain()
        assertTrue(damage.changed(null))
        assertEquals(Rectangle(-11, 4, 62, 42), damage.drain())
        assertFalse(damage.changed(null))
        assertTrue(damage.changed(Rectangle(150, 50, 40, 20)))
        assertEquals(Rectangle(149, 49, 42, 22), damage.drain())
    }
}
