package jp.local.smbvideo.presentation.player

import kotlin.test.Test
import kotlin.test.assertEquals

class VolumeGeometryTest {
    @Test fun topAndBottomReachExactEndpoints() {
        assertEquals(100, volumePercentAt(0f, 132f, 6f))
        assertEquals(100, volumePercentAt(6f, 132f, 6f))
        assertEquals(0, volumePercentAt(126f, 132f, 6f))
        assertEquals(0, volumePercentAt(132f, 132f, 6f))
    }
    @Test fun upwardPositionIncreasesVolume() {
        assertEquals(75, volumePercentAt(36f, 132f, 6f))
        assertEquals(50, volumePercentAt(66f, 132f, 6f))
        assertEquals(25, volumePercentAt(96f, 132f, 6f))
    }
    @Test fun dragBeyondBoundsIsClamped() {
        assertEquals(100, volumePercentAt(-200f, 132f, 6f))
        assertEquals(0, volumePercentAt(300f, 132f, 6f))
    }
    @Test fun densityScalingDoesNotChangeVolume() {
        assertEquals(75, volumePercentAt(108f, 396f, 18f))
        assertEquals(25, volumePercentAt(288f, 396f, 18f))
    }
    @Test fun InvalidGeometryDoesNotProduceAnInvalidVolume() {
        assertEquals(0, volumePercentAt(5f, 0f, 6f))
        assertEquals(0, volumePercentAt(Float.NaN, 132f, 6f))
        assertEquals(0, volumePercentAt(5f, Float.POSITIVE_INFINITY, 6f))
    }
}
