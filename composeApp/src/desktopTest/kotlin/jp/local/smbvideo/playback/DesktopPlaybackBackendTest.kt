package jp.local.smbvideo.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopPlaybackBackendTest {
    @Test
    fun `vlc remains default and mpv is opt in`() {
        assertEquals(DesktopPlaybackBackend.VLC, DesktopPlaybackBackend.selected(emptyMap(), "vlc"))
        assertEquals(
            DesktopPlaybackBackend.MPV,
            DesktopPlaybackBackend.selected(mapOf("FRAMEFLOW_PLAYER_BACKEND" to "MPV"), "vlc"),
        )
        assertEquals(DesktopPlaybackBackend.MPV, DesktopPlaybackBackend.selected(emptyMap(), "mpv"))
    }

    @Test
    fun `http range supports full open suffix and bounded requests`() {
        assertEquals(0L..99L, parseHttpRange(null, 100))
        assertEquals(10L..99L, parseHttpRange("bytes=10-", 100))
        assertEquals(10L..20L, parseHttpRange("bytes=10-20", 100))
        assertEquals(90L..99L, parseHttpRange("bytes=-10", 100))
        assertEquals(10L..99L, parseHttpRange("bytes=10-999", 100))
        assertNull(parseHttpRange("bytes=100-", 100))
        assertNull(parseHttpRange("bytes=1-2,4-5", 100))
    }
}
