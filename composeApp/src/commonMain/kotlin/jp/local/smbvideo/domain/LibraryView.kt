package jp.local.smbvideo.domain

internal enum class LibraryView {
    ALL, FAVORITES, HISTORY, UNWATCHED, TODAY;

    // The caller supplies either the search results or the pre-ranked daily picks.
    fun filterVideos(
        candidates: List<VideoAsset>,
        playback: Map<String, PlaybackProgress>,
        genre: MediaGenre? = null,
        sourceId: String? = null,
        playlistIds: Set<String>? = null,
    ): List<VideoAsset> {
        val result = candidates.filter { video ->
            (genre == null || genre in video.genres) &&
                (sourceId == null || video.sourceId == sourceId) &&
                (playlistIds == null || video.id in playlistIds) &&
                when (this) {
                    ALL, TODAY -> true
                    FAVORITES -> video.favorite
                    HISTORY -> video.id in playback
                    UNWATCHED -> video.id !in playback
                }
        }
        return if (this == HISTORY) result.sortedByDescending { playback.getValue(it.id).lastPlayedAtEpochMs }
        else result
    }
}
