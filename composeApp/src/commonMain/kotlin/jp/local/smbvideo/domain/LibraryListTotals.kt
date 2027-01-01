package jp.local.smbvideo.domain

internal data class LibraryListTotals(
    val videoCount: Int,
    val duration: LibraryMetricTotal,
    val size: LibraryMetricTotal,
)

internal data class LibraryMetricTotal(
    /** Sum of known values, or null if the sum exceeds Long.MAX_VALUE. */
    val knownTotal: Long?,
    val unknownCount: Int,
)

internal fun summarizeLibraryList(videos: List<VideoAsset>): LibraryListTotals {
    val duration = MetricAccumulator()
    val size = MetricAccumulator()
    for (video in videos) {
        duration.add(video.durationMs)
        size.add(video.sizeBytes)
    }
    return LibraryListTotals(videos.size, duration.result(), size.result())
}

private class MetricAccumulator {
    private var sum: Long? = 0L
    private var unknownCount = 0

    fun add(value: Long?) {
        if (value == null || value <= 0L) {
            unknownCount++
            return
        }
        val current = sum ?: return
        sum = if (current <= Long.MAX_VALUE - value) current + value else null
    }

    fun result(): LibraryMetricTotal = LibraryMetricTotal(sum, unknownCount)
}
