package jp.local.smbvideo.presentation.player

import jp.local.smbvideo.domain.MediaTrack
import kotlin.test.Test
import kotlin.test.assertEquals

class TrackMenuTest {
    @Test fun subtitleNamedOffRemainsSeparateFromTheDisableAction() {
        val track = MediaTrack("7", "オフ")
        assertEquals(listOf(track to "1 · オフ"), trackMenuEntries(listOf(track), reservedLabel = "オフ"))
    }

    @Test fun titlesDistinguishTracksInTheSameLanguage() {
        val tracks = listOf(MediaTrack("8", "本編", "jpn"), MediaTrack("3", "解説", "jpn"))
        assertEquals(listOf(tracks[0] to "jpn · 本編", tracks[1] to "jpn · 解説"), trackMenuEntries(tracks))
    }

    @Test fun identicalOrMissingTitlesKeepTheirOriginalSelectionIds() {
        val tracks = listOf(MediaTrack("9:0", "ja", "ja"), MediaTrack("0:0", "ja", "ja"), MediaTrack("10:1", ""))
        assertEquals(listOf(tracks[0] to "1 · ja", tracks[1] to "2 · ja", tracks[2] to "トラック 3"), trackMenuEntries(tracks))
    }
}
