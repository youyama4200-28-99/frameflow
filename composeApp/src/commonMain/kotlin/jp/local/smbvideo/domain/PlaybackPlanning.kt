package jp.local.smbvideo.domain

object ShufflePlanner {
    fun order(items: List<VideoAsset>, seed: Long): List<VideoAsset> {
        if (items.size < 2) return items
        val result = items.toMutableList()
        var state = seed xor -7046029254386353131L

        fun nextIndex(bound: Int): Int {
            state = state xor (state shl 13)
            state = state xor (state ushr 7)
            state = state xor (state shl 17)
            return ((state and Long.MAX_VALUE) % bound).toInt()
        }

        for (index in result.lastIndex downTo 1) {
            val target = nextIndex(index + 1)
            val value = result[index]
            result[index] = result[target]
            result[target] = value
        }
        return result
    }
}

object HighlightPlanner {
    private const val DefaultSegmentMs = 30_000L

    fun create(
        video: VideoAsset,
        segmentLengthMs: Long = DefaultSegmentMs,
        maxSegments: Int = 3,
    ): List<HighlightSegment> {
        val duration = video.durationMs ?: return emptyList()
        require(segmentLengthMs > 0)
        if (maxSegments <= 0) return emptyList()
        if (video.analyzedHighlights.isNotEmpty()) {
            val usable = video.analyzedHighlights.mapNotNull { segment ->
                val end = minOf(segment.endMs, duration)
                if (segment.startMs < end) segment.copy(endMs = end) else null
            }.take(maxSegments)
            if (usable.isNotEmpty()) return usable
        }
        if (duration <= segmentLengthMs) {
            return if (duration > 0) listOf(HighlightSegment(0, duration, "全編")) else emptyList()
        }

        val count = minOf(maxSegments.toLong(), duration / segmentLengthMs).toInt()
        val divisions = count + 1L
        val spacing = duration / divisions
        return (1..count).map { position ->
            val start = if (count > 1 && spacing < segmentLengthMs) {
                // Keep a short timeline centered, with adjacent segments sharing only an endpoint.
                (duration - count * segmentLengthMs) / 2 + (position - 1) * segmentLengthMs
            } else {
                val center = spacing * position + (duration % divisions) * position / divisions
                center - segmentLengthMs / 2
            }
            HighlightSegment(start, start + segmentLengthMs, "ハイライト $position")
        }
    }
}

data class VisualHighlightSample(
    val positionMs: Long,
    val brightness: Double,
    val contrast: Double,
    val change: Double,
    val audioRms: Double? = null,
    val changeFromPreviousSample: Double? = null,
)

/** Ranks visible, varied frames. These are candidates, not semantic scene summaries. */
object VisualHighlightPlanner {
    fun create(durationMs: Long, samples: List<VisualHighlightSample>, maxSegments: Int = 3): List<HighlightSegment> {
        if (durationMs <= 0 || maxSegments <= 0) return emptyList()
        val length = minOf(30_000L, durationMs)
        val selected = mutableListOf<HighlightSegment>()
        // Black or white slates outside the scene do not show that the scene itself moved.
        // Keep internal slates: the images on either side may be different.
        fun blankSlate(sample: VisualHighlightSample) =
            sample.contrast < 3.0 && (sample.brightness < 12.0 || sample.brightness > 243.0)
        val sceneSamples = samples.dropWhile(::blankSlate).dropLastWhile(::blankSlate)
        val visibleSamples = sceneSamples.filter {
            it.positionMs in 0 until durationMs && it.brightness in 12.0..243.0 && it.contrast >= 3.0
        }
        val audioLevels = visibleSamples.mapNotNull { it.audioRms?.takeIf { level -> level in 0.0..1.0 } }.sorted()
        val medianAudio = audioLevels.takeIf { it.size >= 3 }?.let { levels ->
            (levels[(levels.size - 1) / 2] + levels[levels.size / 2]) / 2
        }
        // On a still image, spatial contrast is identical throughout. It provides no
        // evidence for choosing the quiet sections before or after an audio event.
        val stillImage = visibleSamples.size >= 3 && visibleSamples.size == sceneSamples.size &&
            visibleSamples.all { it.change <= 2.0 } &&
            visibleSamples.drop(1).all { (it.changeFromPreviousSample ?: Double.POSITIVE_INFINITY) <= 2.0 }
        val candidates = if (stillImage) {
            if (medianAudio == null) return emptyList()
            val minimumPeak = maxOf(medianAudio * 2, medianAudio + 0.01)
            visibleSamples.filter { it.audioRms != null && it.audioRms in minimumPeak..1.0 }
        } else visibleSamples
        candidates
            .sortedWith(compareByDescending<VisualHighlightSample> { sample ->
                val audioPeak = if (medianAudio != null) {
                    (sample.audioRms?.takeIf { it in 0.0..1.0 }?.minus(medianAudio) ?: 0.0).coerceIn(0.0, .25)
                } else 0.0
                sample.contrast.coerceAtMost(80.0) * .6 + sample.change.coerceIn(0.0, 60.0) * .4 + audioPeak * 32.0
            }.thenBy { it.positionMs })
            .forEach { sample ->
                if (selected.size >= maxSegments) return@forEach
                val start = (sample.positionMs - length / 2).coerceIn(0, durationMs - length)
                val end = start + length
                if (selected.none { start < it.endMs && end > it.startMs })
                    selected += HighlightSegment(start, end, "映像解析の候補")
            }
        return selected.sortedBy { it.startMs }.mapIndexed { index, segment -> segment.copy(label = "映像解析の候補 ${index + 1}") }
    }
}

object SmartShufflePlanner {
    fun order(
        items: List<VideoAsset>,
        progress: Map<String, PlaybackProgress>,
        seed: Long,
        limit: Int = items.size,
    ): List<VideoAsset> {
        require(limit >= 0)
        if (limit == 0) return emptyList()
        if (items.size < 2) return items
        val remaining = items.toMutableList()
        val result = mutableListOf<VideoAsset>()
        var state = seed xor -7046029254386353131L

        fun randomUnit(): Double {
            state = state xor (state shl 13)
            state = state xor (state ushr 7)
            state = state xor (state shl 17)
            return (state and Long.MAX_VALUE).toDouble() / Long.MAX_VALUE.toDouble()
        }

        while (remaining.isNotEmpty() && result.size < limit) {
            val recentGenres = result.takeLast(2).flatMap { it.genres }.toSet()
            val weights = remaining.map { video ->
                val playback = progress[video.id]
                val unseenBoost = when {
                    playback == null -> 3.0
                    playback.completed -> 0.45
                    else -> 1.4
                }
                val favoriteBoost = if (video.favorite) 1.5 else 1.0
                val diversity = if (video.genres.any { it in recentGenres }) 0.45 else 1.35
                unseenBoost * favoriteBoost * diversity
            }
            val total = weights.sum()
            var cursor = randomUnit() * total
            var selectedIndex = remaining.lastIndex
            for (index in remaining.indices) {
                cursor -= weights[index]
                if (cursor <= 0) {
                    selectedIndex = index
                    break
                }
            }
            result += remaining.removeAt(selectedIndex)
        }
        return result
    }
}
