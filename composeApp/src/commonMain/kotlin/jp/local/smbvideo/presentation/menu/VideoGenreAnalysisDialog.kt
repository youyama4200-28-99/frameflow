package jp.local.smbvideo.presentation.menu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import jp.local.smbvideo.data.AppServices
import jp.local.smbvideo.data.VideoGenreAnalysis
import jp.local.smbvideo.data.VideoGenreRuntimeMissingException
import jp.local.smbvideo.domain.MediaGenre
import jp.local.smbvideo.domain.VideoAsset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch

@Composable
internal fun VideoGenreAnalysisDialog(
    services: AppServices,
    video: VideoAsset,
    onDismiss: () -> Unit,
    onApply: (MediaGenre) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var running by remember(video.id) { mutableStateOf(false) }
    var result by remember(video.id) { mutableStateOf<VideoGenreAnalysis?>(null) }
    var error by remember(video.id) { mutableStateOf<String?>(null) }
    val preview = result
    val suggestion = preview?.suggestedGenre
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("映像からジャンル候補を調べる") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("動画内の複数の場面から、PC内でこの動画のジャンル候補を調べます。")
                services.videoGenreAnalyzer?.model?.let { Text(it.displayName, style = MaterialTheme.typography.bodySmall) }
                if (running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (preview != null) {
                    Text(suggestion?.let { "ジャンル候補は「${it.displayName}」です。" }
                        ?: "${preview.sampledFrames}場面を調べましたが、ジャンル候補を絞れませんでした。")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            if (preview == null || suggestion != null) {
                TextButton(
                    enabled = !running,
                    onClick = {
                        running = true
                        error = null
                        scope.launch {
                            try {
                                if (suggestion != null) {
                                    val latest = services.library.loadVideos().firstOrNull { it.id == video.id }
                                    if (latest?.fingerprint == video.fingerprint) onApply(suggestion)
                                    else {
                                        result = null
                                        error = "動画が変更されました。ジャンル編集を開き直してください。"
                                    }
                                } else {
                                    val credentials = if (video.uri.startsWith("smb://", true)) {
                                        services.credentials.load(video.sourceId)
                                    } else null
                                    result = requireNotNull(services.videoGenreAnalyzer).analyze(video, credentials)
                                }
                            } catch (_: VideoGenreRuntimeMissingException) {
                                error = "ローカル推論環境が見つかりません。Windows用のセットアップでTinyCLIPを配置してからアプリを開き直してください。"
                            } catch (_: TimeoutCancellationException) {
                                error = "解析が時間内に終わりませんでした。"
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                error = "解析を完了できませんでした。動画の接続とFFmpeg・Pythonの設定を確認してください。"
                            } finally {
                                running = false
                            }
                        }
                    },
                ) { Text(if (suggestion == null) "解析" else "この動画に適用") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (running) "中止" else "戻る") } },
    )
}
