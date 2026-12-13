package jp.local.smbvideo.playback

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VlcInitialResumeTest {
    @Test
    fun keepsEarlyPositionsOutOfHistoryUntilPlaybackAdvancesAtTheTarget() = runBlocking {
        val positions = listOf(null, 0L, 500L, 2_000L, 60_100L, 60_150L, 60_600L).iterator()
        val confirmed = awaitVlcInitialResume(
            60_000,
            readPosition = { positions.next()?.let { VlcResumeSample(it, playing = true) } },
        )
        assertTrue(confirmed)
        assertFalse(positions.hasNext())
    }

    @Test
    fun optimisticSeekTimeAndTransientNativeStatesDoNotConfirmResume() = runBlocking {
        val positions = listOf(0L, 60_000L, 60_000L, 60_000L, 0L, 60_050L, null, 60_100L, 60_200L, 60_600L).iterator()
        assertTrue(awaitVlcInitialResume(
            60_000,
            readPosition = { positions.next()?.let { VlcResumeSample(it, playing = true) } },
        ))
        assertFalse(positions.hasNext())
    }

    @Test
    fun pausedPlaybackCanConfirmASettledPosition() = runBlocking {
        var reads = 0
        assertTrue(awaitVlcInitialResume(
            60_000,
            readPosition = { reads++; VlcResumeSample(60_000, playing = false) },
        ))
        assertEquals(3, reads)
    }

    @Test
    fun unconfirmedSeekDoesNotAllowPositionPublication() = runBlocking {
        val confirmed = awaitVlcInitialResume(
            60_000,
            readPosition = { VlcResumeSample(0, playing = true) },
            timeoutMs = 250,
        )
        assertFalse(confirmed)
    }

    @Test
    fun startFromBeginningDoesNotWaitForNativeSeek() = runBlocking {
        assertTrue(awaitVlcInitialResume(
            0,
            readPosition = { error("Unexpected native position read") },
        ))
    }
}
