package jp.local.smbvideo.domain

data class VideoAsset(
    val id: String,
    val title: String,
    val uri: String,
    val path: String,
    val sourceId: String = "demo",
    val fingerprint: String = id,
    val sizeBytes: Long = 0,
    val durationMs: Long? = null,
    val modifiedAtEpochMs: Long? = null,
    val genres: Set<MediaGenre> = emptySet(),
    val watchedFraction: Float = 0f,
    val favorite: Boolean = false,
    val metadata: MediaTechnicalMetadata = MediaTechnicalMetadata(),
    val analyzedHighlights: List<HighlightSegment> = emptyList(),
)

data class MediaTechnicalMetadata(
    val width: Int? = null,
    val height: Int? = null,
    val videoCodec: String? = null,
    val audioTracks: List<MediaTrack> = emptyList(),
    val subtitleTracks: List<MediaTrack> = emptyList(),
    val thumbnailPath: String? = null,
)

data class MediaTrack(
    val id: String,
    val label: String,
    val language: String? = null,
)

data class PlaybackProgress(
    val videoId: String,
    val positionMs: Long,
    val durationMs: Long,
    val completed: Boolean,
    val lastPlayedAtEpochMs: Long,
)

data class Playlist(
    val id: String,
    val name: String,
    val videoIds: List<String> = emptyList(),
)

enum class MediaGenre(val displayName: String, val symbol: String) {
    LIVE_ACTION("実写", "REAL"),
    GAMING("ゲーム", "GAME"),
    EDUCATION("講座・解説", "LEARN"),
    TRAVEL("旅行・風景", "TRAVEL"),
    MOVIE("映画", "FILM"),
    ANIMATION("アニメ", "ANIME"),
    DRAMA("ドラマ", "DRAMA"),
    MUSIC("音楽", "MUSIC"),
    SPORTS("スポーツ", "SPORT"),
    FAMILY("家族", "FAMILY"),
    DOCUMENTARY("ドキュメンタリー", "DOC"),
    OTHER("その他", "OTHER"),
}

data class HighlightSegment(
    val startMs: Long,
    val endMs: Long,
    val label: String,
) {
    init {
        require(startMs >= 0)
        require(endMs > startMs)
    }
}
