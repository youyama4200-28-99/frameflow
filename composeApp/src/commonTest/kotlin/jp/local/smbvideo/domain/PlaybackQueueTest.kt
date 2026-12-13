package jp.local.smbvideo.domain

import kotlin.test.*

class PlaybackQueueTest {
    private val videos = listOf("a", "b", "c").map { VideoAsset(it, it, "demo://$it", it) }

    @Test fun previousUsesQueueOrderWithoutWrappingOrReplayingFailures() {
        assertEquals("a", PlaybackQueue.previous(videos, "c", setOf("b"))?.id)
        assertNull(PlaybackQueue.previous(videos, "a", emptySet()))
        assertNull(PlaybackQueue.previous(videos, "missing", emptySet()))
    }

    @Test fun discoveryRetracesTheActualOrderAcrossCycles() {
        val nav = DiscoveryNavigation()
        nav.advanced("b", "a")
        nav.advanced("a", "c")
        nav.advanced("c", "a")
        assertEquals("c", nav.previous("a", videos, emptySet())?.id)
        assertEquals("a", nav.previous("c", videos, emptySet())?.id)
        assertEquals("c", nav.next("a", videos, emptySet())?.id)
        assertEquals("a", nav.next("c", videos, emptySet())?.id)
        assertNull(nav.next("a", videos, emptySet()))
        nav.clear()
        assertNull(nav.previous("a", videos, emptySet()))
    }

    @Test fun discoveryOmitsFailuresAndRemovedItems() {
        val nav = DiscoveryNavigation()
        nav.advanced("a", "b")
        nav.advanced("b", "c")
        assertEquals("a", nav.previous("c", videos, setOf("b"))?.id)
        assertNull(nav.next("a", videos.take(2), emptySet()))
    }

    @Test fun standardSkipsFailedAndStopsAtTheEnd() {
        val next = PlaybackQueue.next(videos, "a", PlayMode.STANDARD, emptyList(), setOf("b"), 1)
        assertEquals("c", next?.video?.id)
        assertNull(PlaybackQueue.next(videos, "c", PlayMode.STANDARD, videos, emptySet(), 1))
    }

    @Test fun failedFileNeverReentersLaterShuffleCycles() {
        for (mode in listOf(PlayMode.SHUFFLE, PlayMode.HIGHLIGHTS)) {
            for (seed in 0L..20L) {
                val next = assertNotNull(PlaybackQueue.next(videos, "c", mode, videos, setOf("b"), seed))
                assertFalse(next.queue.any { it.id == "b" })
                assertEquals("a", next.video.id)
            }
        }
    }

    @Test fun allFailuresStopAndSingleHealthyVideoCanRepeat() {
        assertNull(PlaybackQueue.next(videos, "c", PlayMode.SHUFFLE, videos, setOf("a", "b", "c"), 1))
        assertEquals("c", PlaybackQueue.next(videos, "c", PlayMode.HIGHLIGHTS, videos, setOf("a", "b"), 1)?.video?.id)
    }
}
