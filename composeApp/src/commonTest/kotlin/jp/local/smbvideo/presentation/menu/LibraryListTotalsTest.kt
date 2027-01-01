package jp.local.smbvideo.presentation.menu

import jp.local.smbvideo.domain.LibraryMetricTotal
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.domain.summarizeLibraryList
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryListTotalsTest {
    @Test
    fun sumsOnlyKnownValuesIndependentlyAndKeepsTheFullDuration() {
        val totals = summarizeLibraryList(listOf(
            video(duration = 600, size = 1_024).copy(watchedFraction = 1f),
            video(duration = 500, size = 0),
            video(duration = null, size = 200),
            video(duration = 0, size = -1),
            video(duration = -1, size = 300),
        ))

        assertEquals(5, totals.videoCount)
        assertEquals(LibraryMetricTotal(1_100, 3), totals.duration)
        assertEquals(LibraryMetricTotal(1_524, 2), totals.size)
        assertEquals("0:00:01（判明分）", formatLibraryMetric(totals.duration, ::formatLibraryDuration))
        assertEquals("1.4 KiB（判明分）", formatLibraryMetric(totals.size, ::formatLibrarySize))
    }

    @Test
    fun distinguishesAnEmptyListFromAMetricWithNoKnownValues() {
        val empty = summarizeLibraryList(emptyList())
        assertEquals(0, empty.videoCount)
        assertEquals(LibraryMetricTotal(0, 0), empty.duration)
        assertEquals(LibraryMetricTotal(0, 0), empty.size)
        assertEquals("0:00:00", formatLibraryMetric(empty.duration, ::formatLibraryDuration))
        assertEquals("0 B", formatLibraryMetric(empty.size, ::formatLibrarySize))

        val unknown = summarizeLibraryList(listOf(
            video(duration = null, size = 0),
            video(duration = 0, size = -1),
        ))
        assertEquals(2, unknown.videoCount)
        assertEquals(LibraryMetricTotal(0, 2), unknown.duration)
        assertEquals(LibraryMetricTotal(0, 2), unknown.size)
        assertEquals("不明", formatLibraryMetric(unknown.duration, ::formatLibraryDuration))
        assertEquals("不明", formatLibraryMetric(unknown.size, ::formatLibrarySize))
    }

    @Test
    fun acceptsTheExactLimitAndReportsOverflowForEachMetricIndependently() {
        val full = summarizeLibraryList(listOf(
            video(duration = Long.MAX_VALUE - 1, size = 1),
            video(duration = 1, size = Long.MAX_VALUE - 1),
        ))
        assertEquals(LibraryMetricTotal(Long.MAX_VALUE, 0), full.duration)
        assertEquals(LibraryMetricTotal(Long.MAX_VALUE, 0), full.size)

        val durationOverflow = summarizeLibraryList(listOf(
            video(duration = Long.MAX_VALUE, size = 2),
            video(duration = 1, size = 3),
            video(duration = null, size = 4),
        ))
        assertEquals(LibraryMetricTotal(null, 1), durationOverflow.duration)
        assertEquals(LibraryMetricTotal(9, 0), durationOverflow.size)
        assertEquals("集計上限を超えました", formatLibraryMetric(durationOverflow.duration, ::formatLibraryDuration))

        val sizeOverflow = summarizeLibraryList(listOf(
            video(duration = 2, size = 1),
            video(duration = 3, size = Long.MAX_VALUE),
            video(duration = 4, size = 0),
        ))
        assertEquals(LibraryMetricTotal(9, 0), sizeOverflow.duration)
        assertEquals(LibraryMetricTotal(null, 1), sizeOverflow.size)
        assertEquals("集計上限を超えました", formatLibraryMetric(sizeOverflow.size, ::formatLibrarySize))
    }

    @Test
    fun formatsSubsecondDurationsAndDoesNotWrapAtADay() {
        assertEquals("1秒未満", formatLibraryDuration(1))
        assertEquals("1秒未満", formatLibraryDuration(999))
        assertEquals("0:00:01", formatLibraryDuration(1_000))
        assertEquals("23:59:59", formatLibraryDuration(86_399_999))
        assertEquals("24:00:00", formatLibraryDuration(86_400_000))
        assertEquals("100:02:03", formatLibraryDuration(360_123_999))
        assertEquals("2562047788015:12:55", formatLibraryDuration(Long.MAX_VALUE))
    }

    @Test
    fun formatsBinaryUnitsAndTruncatesToTenthsWithoutRoundingAcrossUnits() {
        assertEquals("1023 B", formatLibrarySize(1_023))
        assertEquals("1.0 KiB", formatLibrarySize(1_024))
        assertEquals("1.0 KiB", formatLibrarySize(1_126))
        assertEquals("1.1 KiB", formatLibrarySize(1_127))
        assertEquals("1023.9 KiB", formatLibrarySize((1L shl 20) - 1))
        assertEquals("1.0 MiB", formatLibrarySize(1L shl 20))
        assertEquals("1.0 GiB", formatLibrarySize(1L shl 30))
        assertEquals("1.0 TiB", formatLibrarySize(1L shl 40))
        assertEquals("1.0 PiB", formatLibrarySize(1L shl 50))
        assertEquals("1023.9 PiB", formatLibrarySize((1L shl 60) - 1))
        assertEquals("1.0 EiB", formatLibrarySize(1L shl 60))
        assertEquals("7.9 EiB", formatLibrarySize(Long.MAX_VALUE))
    }

    private fun video(duration: Long?, size: Long) = VideoAsset(
        id = "$duration-$size",
        title = "Video",
        uri = "demo://video",
        path = "Video",
        durationMs = duration,
        sizeBytes = size,
    )
}
