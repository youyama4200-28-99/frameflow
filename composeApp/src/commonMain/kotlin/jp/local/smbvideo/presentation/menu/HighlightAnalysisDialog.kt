package jp.local.smbvideo.presentation.menu

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import jp.local.smbvideo.data.AppServices
import jp.local.smbvideo.domain.HighlightSegment
import jp.local.smbvideo.domain.VideoAsset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch

@Composable
fun HighlightAnalysisDialog(services: AppServices, video: VideoAsset, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember(video.id) { mutableStateOf<HighlightPreview?>(null) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    AlertDialog(
        onDismissRequest = { job?.cancel(); onDismiss() },
        title = { Text("ハイライト候補を解析") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("この端末で動画の12か所を解析します。候補を保存すると、シークバーとハイライト連続再生に反映されます。")
                if (running) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    if (progress == 1f && preview == null) Text("候補を選定中")
                }
                preview?.segments?.forEach { candidate ->
                    Text("${candidate.label}  ${formatCandidateTime(candidate.startMs)} – ${formatCandidateTime(candidate.endMs)}")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = !running, onClick = {
            running = true; error = null; progress = 0f
            job = scope.launch {
                try {
                    val pending = preview
                    if (pending != null) {
                        if (services.library.saveAnalyzedHighlights(video.id, pending.fingerprint, pending.segments)) onSaved()
                        else {
                            preview = null
                            error = "動画の情報が変わりました。もう一度解析してください。"
                        }
                    } else {
                        val current = services.library.loadVideos().firstOrNull { it.id == video.id }
                        if (current == null) {
                            error = "ライブラリに動画が見つかりません。接続先を確認してください。"
                            return@launch
                        }
                        val analyzer = requireNotNull(services.highlightAnalyzer)
                        val credentials = if (current.uri.startsWith("smb://", true)) services.credentials.load(current.sourceId) else null
                        val candidates = analyzer.analyze(current, credentials) { completed, total ->
                            scope.launch { progress = completed.toFloat() / total }
                        }
                        if (candidates.isEmpty()) error = "有効な候補を見つけられませんでした。従来の候補は保持します。"
                        else preview = HighlightPreview(current.fingerprint, candidates)
                    }
                } catch (_: TimeoutCancellationException) { error = "解析が時間内に終わりませんでした。従来の候補は保持します。" }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { error = "解析を完了できませんでした。動画を再生できるか確認してください。" }
                finally { running = false }
            }
        }) {
            Text(when {
                preview != null && running -> "保存中…"
                preview != null -> "候補を保存"
                running -> "解析中…"
                else -> "解析"
            })
        } },
        dismissButton = { TextButton(onClick = { job?.cancel(); onDismiss() }) { Text(if (running) "中止" else "閉じる") } },
    )
}

private data class HighlightPreview(val fingerprint: String, val segments: List<HighlightSegment>)

private fun formatCandidateTime(ms: Long): String {
    val minutes = ms / 60_000
    val seconds = (ms / 1_000 % 60).toString().padStart(2, '0')
    val millis = (ms % 1_000).toString().padStart(3, '0')
    return "$minutes:$seconds.$millis"
}
