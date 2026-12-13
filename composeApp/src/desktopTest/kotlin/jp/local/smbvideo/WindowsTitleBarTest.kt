package jp.local.smbvideo

import kotlin.test.Test
import kotlin.test.assertEquals


class WindowsTitleBarTest {
    @Test fun continuousDragAreaNeverCoversToolsOrSearch() {
        for (width in listOf(380, 410, 560, 719, 720, 721, 987, 1920, 3840)) {
            val grip = gripBounds(width)
            assertEquals(0, grip.y)
            assertEquals(24, grip.height)
            assertEquals(if (width >= 720) 344 else 96, grip.x)
            assertEquals(width - 184, grip.x + grip.width)
            kotlin.test.assertTrue(grip.width >= 100)
        }
    }
}
