package jp.local.smbvideo.domain

enum class PlayMode(val label: String) {
    STANDARD("通常再生"), SHUFFLE("連続シャッフル"), HIGHLIGHTS("ハイライト連続")
}

object DiscoveryPlanner {
    private const val DAILY_LIMIT = 12

    fun candidates(videos: List<VideoAsset>): List<VideoAsset> =
        videos.filterNot { it.sizeBytes == 0L && it.uri.startsWith("smb://", ignoreCase = true) }
            .distinctBy { it.id }

    fun daily(
        videos: List<VideoAsset>,
        progress: Map<String, PlaybackProgress>,
        day: Long,
        sourceId: String? = null,
    ): List<VideoAsset> {
        val pool = if (sourceId == null) videos else videos.filter { it.sourceId == sourceId }
        val candidates = candidates(pool).sortedBy { it.id }
        if (candidates.isEmpty()) return emptyList()
        // Do not fill a mostly unclassified library's daily list from a handful of tagged videos.
        val classified = candidates.count { video -> video.genres.any { it != MediaGenre.OTHER } }
        if (classified < minOf(DAILY_LIMIT, candidates.size) && classified < candidates.size - classified) {
            // Consecutive epoch days otherwise give nearly identical first weighted draws.
            val dailySeed = kotlin.random.Random(day).nextLong()
            return SmartShufflePlanner.order(candidates, progress, dailySeed, DAILY_LIMIT)
        }
        // A daily tie-breaker changes exploration without depending on input order or wall-clock time.
        val shuffled = ShufflePlanner.order(candidates, day)
        val dailyRank = shuffled.mapIndexed { index, video -> video.id to index }.toMap()
        val preferredGenres = candidates.filter { video ->
            val watched = progress[video.id]
            watched != null && (watched.completed || watched.durationMs > 0 && watched.positionMs >= watched.durationMs / 2)
        }.flatMap { it.genres }.groupingBy { it }.eachCount()
        val remaining = candidates.toMutableList()
        val result = mutableListOf<VideoAsset>()
        while (remaining.isNotEmpty() && result.size < DAILY_LIMIT) {
            val recent = result.takeLast(3)
            val next = remaining.maxByOrNull { video ->
                val watched = progress[video.id]
                val ageDays = watched?.lastPlayedAtEpochMs?.let { day - it / 86_400_000L }
                val historyScore = when {
                    watched == null -> 4.0
                    watched.completed -> 1.0
                    else -> 3.0
                } - when {
                    ageDays == null -> 0.0
                    ageDays <= 7 -> 2.0
                    ageDays <= 30 -> 0.5
                    else -> 0.0
                }
                val genreAffinity = video.genres.maxOfOrNull { genre ->
                    if (genre == MediaGenre.OTHER) 0.0 else (preferredGenres[genre] ?: 0).coerceAtMost(3) * 0.25
                } ?: 0.0
                val repeatedGenre = recent.count { previous -> video.genres.any { it != MediaGenre.OTHER && it in previous.genres } } * 1.25
                val repeatedSource = if (recent.lastOrNull()?.sourceId == video.sourceId) 0.25 else 0.0
                val exploration = dailyRank.getValue(video.id).toDouble() / candidates.size
                historyScore + genreAffinity + (if (video.favorite) 0.35 else 0.0) + exploration - repeatedGenre - repeatedSource
            } ?: break
            result += next
            remaining.remove(next)
        }
        return result
    }

    fun cycle(videos: List<VideoAsset>, seed: Long, previousId: String?): List<VideoAsset> {
        val ordered = ShufflePlanner.order(videos.distinctBy { it.id }, seed)
        return if (ordered.size > 1 && ordered.first().id == previousId) ordered.drop(1) + ordered.first() else ordered
    }

    fun highlight(video: VideoAsset, duration: Long, seed: Long): HighlightSegment? {
        val segments = HighlightPlanner.create(video.copy(durationMs = duration.takeIf { it > 0 } ?: video.durationMs))
        if (segments.isEmpty()) return null
        return segments[((seed and Long.MAX_VALUE) % segments.size).toInt()]
    }
}
