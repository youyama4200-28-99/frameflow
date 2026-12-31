package jp.local.smbvideo.domain

internal enum class LibraryView {
    ALL, FAVORITES, HISTORY, IN_PROGRESS, COMPLETED, UNWATCHED, TODAY;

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
                    IN_PROGRESS -> playback[video.id]?.let { progress ->
                        !progress.completed && progress.positionMs > 0 && progress.positionMs < progress.durationMs
                    } == true
                    COMPLETED -> playback[video.id]?.completed == true
                    UNWATCHED -> video.id !in playback
                }
        }
        return when (this) {
            HISTORY, IN_PROGRESS, COMPLETED -> result.sortedByDescending { playback.getValue(it.id).lastPlayedAtEpochMs }
            else -> result
        }
    }
}
