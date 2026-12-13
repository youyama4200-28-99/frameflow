package jp.local.smbvideo.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SmartShufflePlannerTest {
    private val videos = listOf(
        VideoAsset("a", "A", "demo://a", "/a", genres = setOf(MediaGenre.MOVIE)),
        VideoAsset("b", "B", "demo://b", "/b", genres = setOf(MediaGenre.MOVIE)),
        VideoAsset("c", "C", "demo://c", "/c", genres = setOf(MediaGenre.MUSIC), favorite = true),
        VideoAsset("d", "D", "demo://d", "/d", genres = setOf(MediaGenre.SPORTS)),
    )

    @Test
    fun resultIsDeterministicAndContainsEveryVideoOnce() {
        val progress = mapOf(
            "a" to PlaybackProgress("a", 100, 100, true, 1),
            "b" to PlaybackProgress("b", 50, 100, false, 2),
        )
        val first = SmartShufflePlanner.order(videos, progress, 1234)
        val second = SmartShufflePlanner.order(videos, progress, 1234)

        assertEquals(first, second)
        assertEquals(videos.map { it.id }.toSet(), first.map { it.id }.toSet())
        assertEquals(videos.size, first.size)
        assertTrue(first.distinctBy { it.id }.size == videos.size)
    }
}

