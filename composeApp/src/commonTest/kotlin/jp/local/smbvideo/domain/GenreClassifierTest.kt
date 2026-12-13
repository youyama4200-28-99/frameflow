package jp.local.smbvideo.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GenreClassifierTest {
    @Test
    fun recognizesExplicitPluralFolderNamesWithoutMatchingLongerWords() {
        assertEquals(setOf(MediaGenre.EDUCATION), GenreClassifier.classify("/Tutorials/Lessons/clip.mkv"))
        assertEquals(setOf(MediaGenre.DOCUMENTARY), GenreClassifier.classify("/Documentaries/clip.mp4"))
        assertEquals(setOf(MediaGenre.GAMING, MediaGenre.SPORTS), GenreClassifier.classify("/Games/Sports/clip.mp4"))
        assertEquals(setOf(MediaGenre.MOVIE), GenreClassifier.classify("/Movies/clip.mp4"))
        assertEquals(setOf(MediaGenre.OTHER), GenreClassifier.classify("/Endgames/Sportswear/Moviestore.mkv"))
    }

    @Test
    fun libraryDirectoryDoesNotMarkEveryVideoAsMusic() {
        assertEquals(setOf(MediaGenre.OTHER), GenreClassifier.classify("/動画ライブラリ/clip.mp4"))
        assertEquals(setOf(MediaGenre.EDUCATION), GenreClassifier.classify("/ビデオライブラリー/講座01.mp4"))
        assertEquals(setOf(MediaGenre.GAMING), GenreClassifier.classify("/ライブラリ/gameplay.mp4"))
        assertEquals(setOf(MediaGenre.MUSIC), GenreClassifier.classify("/音楽ライブラリ/clip.mp4"))
        assertEquals(setOf(MediaGenre.MUSIC), GenreClassifier.classify("/ライブラリ/夏ライブ.mp4"))
    }

    @Test
    fun japaneseEpisodeMarkersRequireANumberAndExcludeUnrelatedCompounds() {
        for (label in listOf("第12話", "第１２話", "第三話", "第　二十三　話", "第十話「帰還」", "episode01")) {
            assertEquals(setOf(MediaGenre.DRAMA), GenreClassifier.classify("/Inbox/$label.mp4"), label)
        }
        for (label in listOf("第12話題賞", "第3話者", "第話", "撮影12日目")) {
            assertEquals(setOf(MediaGenre.OTHER), GenreClassifier.classify("/Inbox/$label.mp4"), label)
        }
        assertEquals(setOf(MediaGenre.ANIMATION, MediaGenre.DRAMA), GenreClassifier.classify("/アニメ/第一話.mp4"))
    }

    @Test
    fun fullWidthAndMixedWidthLettersUseTheSameWordBoundaries() {
        assertEquals(setOf(MediaGenre.MUSIC), GenreClassifier.classify("/ＭＵＳＩＣ/clip.mp4"))
        assertEquals(setOf(MediaGenre.MUSIC), GenreClassifier.classify("/ＭuＳiＣ/clip.mp4"))
        assertEquals(setOf(MediaGenre.GAMING), GenreClassifier.classify("/Ｇａｍｅｓ/clip.mp4"))
        assertEquals(setOf(MediaGenre.OTHER), GenreClassifier.classify("/Ｍusicａｌ/Ｓｐｏｒｔｓｗｅａｒ.mp4"))
        assertEquals(setOf(MediaGenre.OTHER), GenreClassifier.classify("/Inbox/clip.ＲＥＡＬ"))
    }

    @Test
    fun driveNamesDoNotImplyMusicAndSeparateLiveCuesStillMatch() {
        assertEquals(setOf(MediaGenre.TRAVEL), GenreClassifier.classify("/Travel/東京ドライブ.mp4"))
        assertEquals(setOf(MediaGenre.OTHER), GenreClassifier.classify("/Inbox/ドライブレコーダー.mp4"))
        assertEquals(setOf(MediaGenre.MUSIC), GenreClassifier.classify("/Inbox/バンドライブ.mp4"))
        assertEquals(setOf(MediaGenre.MUSIC), GenreClassifier.classify("/ドライブ/夏ライブ.mp4"))
        assertEquals(setOf(MediaGenre.MUSIC), GenreClassifier.classify("/ドライブ/音楽.mp4"))
    }

    @Test
    fun sportsCommentaryNeedsAnExplicitGamingCueToReceiveBothTags() {
        assertEquals(setOf(MediaGenre.SPORTS), GenreClassifier.classify("/Sports/野球実況.mp4"))
        assertEquals(setOf(MediaGenre.SPORTS), GenreClassifier.classify("/スポーツ/実況.mp4"))
        assertEquals(setOf(MediaGenre.SPORTS, MediaGenre.GAMING), GenreClassifier.classify("/eスポーツ/大会実況.mp4"))
        assertEquals(setOf(MediaGenre.SPORTS, MediaGenre.EDUCATION), GenreClassifier.classify("/Inbox/サッカー実況解説.mp4"))
        assertEquals(setOf(MediaGenre.SPORTS, MediaGenre.GAMING), GenreClassifier.classify("/Games/野球実況.mp4"))
        assertEquals(setOf(MediaGenre.SPORTS, MediaGenre.GAMING), GenreClassifier.classify("/Sports/実況プレイ.mp4"))
        assertEquals(setOf(MediaGenre.GAMING), GenreClassifier.classify("/Inbox/実況.mp4"))
    }

    @Test
    fun detectsMultipleGenresFromFolderAndFilename() {
        val genres = GenreClassifier.classify("/Family/Anime/子供向け episode01.mp4")

        assertTrue(MediaGenre.FAMILY in genres)
        assertTrue(MediaGenre.ANIMATION in genres)
        assertTrue(MediaGenre.DRAMA in genres)
    }

    @Test
    fun unknownPathFallsBackToOther() {
        assertEquals(setOf(MediaGenre.OTHER), GenreClassifier.classify("/Inbox/clip-001.mkv"))
    }

    @Test
    fun realMediaExtensionDoesNotImplyLiveAction() {
        assertEquals(setOf(MediaGenre.OTHER), GenreClassifier.classify("/Inbox/clip.REAL"))
        assertEquals(setOf(MediaGenre.EDUCATION), GenreClassifier.classify("/Inbox/講座.real"))
        assertEquals(setOf(MediaGenre.LIVE_ACTION), GenreClassifier.classify("Video\\.real\\clip.mp4"))
        assertEquals(setOf(MediaGenre.LIVE_ACTION), GenreClassifier.classify("/Inbox/clip.real.mp4"))
    }
}

