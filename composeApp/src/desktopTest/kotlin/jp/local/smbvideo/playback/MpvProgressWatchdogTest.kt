package jp.local.smbvideo.playback

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MpvProgressWatchdogTest {
    private val playing = PlayerSnapshot(positionMs = 7100, isPlaying = true)

    @Test fun detectsSustainedFreezeAndResetsOnSeek() {
        val guard = MpvProgressWatchdog()
        for (now in 0L..40_000L step 5_000) assertFalse(guard.stalled(playing, now))
        assertTrue(guard.stalled(playing, 45_000))
        assertFalse(guard.stalled(playing.copy(positionMs = 100), 50_000))
    }

    @Test fun pausesEndErrorsAndSleepDoNotAccumulateStallTime() {
        for (inactive in listOf(playing.copy(isPlaying = false), playing.copy(ended = true), playing.copy(error = "error"))) {
            val guard = MpvProgressWatchdog()
            for (now in 0L..40_000L step 5_000) assertFalse(guard.stalled(playing, now))
            assertFalse(guard.stalled(inactive, 45_000))
            for (now in 50_000L..90_000L step 5_000) assertFalse(guard.stalled(playing, now))
            assertFalse(guard.stalled(playing, 3_600_000))
        }
    }
}
