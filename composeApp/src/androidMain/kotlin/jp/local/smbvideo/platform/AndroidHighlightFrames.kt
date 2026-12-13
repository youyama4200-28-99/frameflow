package jp.local.smbvideo.platform

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Bundle
import androidx.core.graphics.get
import jp.local.smbvideo.domain.VisualHighlightPlanner
import jp.local.smbvideo.domain.VisualHighlightSample
import kotlin.math.abs
import kotlin.math.sqrt

/** Runs in the metadata worker. Only candidate timestamps cross the process boundary. */
internal fun analyzeHighlightFrames(source: MediaDataSource, keyframesOnly: Boolean, progress: (Int, Int) -> Unit): Bundle {
    val retriever = MediaMetadataRetriever()
    var stage = "source"
    try {
        retriever.setDataSource(source)
        stage = "duration"
        val duration = requireNotNull(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull())
        require(duration > 0)
        if (Build.VERSION.SDK_INT < 27) {
            // API 26 decodes at full resolution before sampling.
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            require(width > 0 && height > 0 && width.toLong() * height <= 4096L * 2160)
        }
        val count = 12
        val samples = mutableListOf<VisualHighlightSample>()
        var previous: DoubleArray? = null
        val option = if (keyframesOnly) MediaMetadataRetriever.OPTION_CLOSEST_SYNC else MediaMetadataRetriever.OPTION_CLOSEST
        stage = "frames"
        for (index in 1..count) {
            val position = duration * index / (count + 1)
            val first = retriever.luminanceAt(position, option)
            if (first != null) {
                val mean = first.average()
                val contrast = sqrt(first.sumOf { (it - mean) * (it - mean) } / first.size)
                val between = previous?.let { difference(first, it) }
                val change = if (keyframesOnly) between else retriever.luminanceAt(minOf(position + 200, duration - 1), option)
                    ?.let { difference(first, it) }
                samples += VisualHighlightSample(position, mean, contrast, change ?: 0.0, changeFromPreviousSample = between)
                previous = first
            }
            progress(index, count)
        }
        stage = "coverage"
        check(samples.size >= count / 2)
        val varied = samples.any { it.change > 2 || (it.changeFromPreviousSample ?: 0.0) > 2 }
        val segments = if (varied) VisualHighlightPlanner.create(duration, samples) else emptyList()
        return Bundle().apply {
            putBoolean("ok", true)
            putLongArray("starts", segments.map { it.startMs }.toLongArray())
            putLongArray("ends", segments.map { it.endMs }.toLongArray())
        }
    } catch (error: Exception) {
        // Return stage and exception type only. Decoder messages may contain private paths.
        return Bundle().apply {
            putString("stage", if ((source as? SmbRandomMediaDataSource)?.limitReached == true) "read-limit" else stage)
            putString("type", error.javaClass.simpleName)
        }
    } finally { retriever.release() }
}

private fun difference(a: DoubleArray, b: DoubleArray) = a.indices.sumOf { abs(a[it] - b[it]) } / a.size

private fun MediaMetadataRetriever.luminanceAt(timeMs: Long, option: Int): DoubleArray? {
    val frame: Bitmap = if (Build.VERSION.SDK_INT >= 27) getScaledFrameAtTime(timeMs * 1000, option, 160, 160) ?: return null
        else getFrameAtTime(timeMs * 1000, option) ?: return null
    return try {
        DoubleArray(32 * 18) { index ->
            val x = (2 * (index % 32) + 1) * frame.width / 64
            val y = (2 * (index / 32) + 1) * frame.height / 36
            val color = frame[x, y]
            0.299 * (color ushr 16 and 255) + 0.587 * (color ushr 8 and 255) + 0.114 * (color and 255)
        }
    } finally { frame.recycle() }
}
