package jp.local.smbvideo.presentation.menu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import jp.local.smbvideo.domain.LibraryMetricTotal
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.domain.summarizeLibraryList

@Composable
internal fun LibraryListTotalsDialog(videos: List<VideoAsset>, onDismiss: () -> Unit) {
    val totals = remember(videos) { summarizeLibraryList(videos) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("一覧の集計") },
        text = {
            Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "動画 ${totals.videoCount} 本",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                )
                MetricSummary("合計再生時間", totals.duration, ::formatLibraryDuration)
                MetricSummary("ファイル容量の合計", totals.size, ::formatLibrarySize)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

@Composable
private fun MetricSummary(label: String, metric: LibraryMetricTotal, format: (Long) -> String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(
            formatLibraryMetric(metric, format),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleLarge,
        )
        if (metric.unknownCount > 0) {
            Text("不明 ${metric.unknownCount} 本", style = MaterialTheme.typography.bodySmall)
        }
    }
}

internal fun formatLibraryMetric(metric: LibraryMetricTotal, format: (Long) -> String): String {
    val total = metric.knownTotal
    return when {
        total == null -> "集計上限を超えました"
        total == 0L && metric.unknownCount > 0 -> "不明"
        metric.unknownCount > 0 -> "${format(total)}（判明分）"
        else -> format(total)
    }
}

internal fun formatLibraryDuration(durationMs: Long): String {
    if (durationMs in 1L..999L) return "1秒未満"
    val seconds = durationMs / 1_000
    val hours = seconds / 3_600
    val minutes = (seconds / 60 % 60).toString().padStart(2, '0')
    val secondsWithinMinute = (seconds % 60).toString().padStart(2, '0')
    return "$hours:$minutes:$secondsWithinMinute"
}

private val librarySizeUnits = listOf("B", "KiB", "MiB", "GiB", "TiB", "PiB", "EiB")

internal fun formatLibrarySize(bytes: Long): String {
    var unitIndex = 0
    var unit = 1L
    while (bytes / unit >= 1_024) {
        unit *= 1_024
        unitIndex++
    }
    if (unitIndex == 0) return "$bytes B"
    // Even at EiB scale, ten times the remainder fits in ULong.
    val tenths = (bytes % unit).toULong() * 10uL / unit.toULong()
    return "${bytes / unit}.$tenths ${librarySizeUnits[unitIndex]}"
}
