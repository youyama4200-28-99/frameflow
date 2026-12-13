package jp.local.smbvideo.presentation.menu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import jp.local.smbvideo.data.AppServices
import jp.local.smbvideo.data.ScanSource
import jp.local.smbvideo.data.SourceGenreCredentialsMissingException
import jp.local.smbvideo.data.SourceGenreProgress
import jp.local.smbvideo.data.VideoGenreRuntimeMissingException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun SourceGenreClassificationDialog(
    services: AppServices,
    source: ScanSource,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var job by remember(source.share.uri) { mutableStateOf<Job?>(null) }
    var progress by remember(source.share.uri) { mutableStateOf<SourceGenreProgress?>(null) }
    var message by remember(source.share.uri) { mutableStateOf<String?>(null) }
    var includeLiveAction by remember(source.share.uri) { mutableStateOf(false) }
    val displayedProgress = progress
    val running = job != null
    val closeOrCancel = {
        val current = job
        if (current == null) onDismiss() else current.cancel()
    }

    AlertDialog(
        onDismissRequest = closeOrCancel,
        title = { Text("未分類動画を映像から判定") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val share = source.share
                Text(listOf(share.host, share.shareName, share.folder).filter { it.isNotBlank() }.joinToString(" / "))
                Text("この接続の未分類動画をPC内で順に調べます。中断しても完了した判定は保持されます。")
                Row(
                    modifier = Modifier.fillMaxWidth().toggleable(
                        value = includeLiveAction,
                        enabled = !running,
                        role = Role.Checkbox,
                        onValueChange = {
                            includeLiveAction = it
                            progress = null
                            message = null
                        },
                    ),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = includeLiveAction, onCheckedChange = null, enabled = !running)
                    Text("自動分類が「実写」のみの動画にも補助ジャンルを追加")
                }
                services.videoGenreAnalyzer?.model?.let { Text(it.displayName, style = MaterialTheme.typography.bodySmall) }
                if (running && displayedProgress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (displayedProgress != null && displayedProgress.total > 0) {
                    LinearProgressIndicator(
                        progress = { displayedProgress.processed.toFloat() / displayedProgress.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("${displayedProgress.processed} / ${displayedProgress.total} 件")
                    Text("分類 ${displayedProgress.classified}件　保留 ${displayedProgress.undecided}件　失敗 ${displayedProgress.failed}件")
                    if (displayedProgress.skipped > 0) Text("再確認で対象外 ${displayedProgress.skipped}件")
                }
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !running, onClick = {
                progress = null
                message = null
                job = scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        val result = requireNotNull(services.sourceGenreClassifier)
                            .classify(source.share.uri, includeLiveAction) { progress = it }
                        message = when {
                            result.total == 0 -> "判定を待つ動画はありません。"
                            result.failed > 0 -> "失敗した動画は再開時に再試行できます。"
                            else -> "判定が完了しました。"
                        }
                    } catch (cancelled: CancellationException) {
                        message = "中断しました。未完了分は再開できます。"
                        throw cancelled
                    } catch (_: VideoGenreRuntimeMissingException) {
                        message = "ローカル推論環境が見つかりません。Windows用のセットアップでTinyCLIPを配置してからアプリを開き直してください。"
                    } catch (_: SourceGenreCredentialsMissingException) {
                        message = "接続の認証情報がありません。接続設定を確認してください。"
                    } catch (_: Exception) {
                        message = "判定処理を完了できませんでした。"
                    } finally {
                        job = null
                        onChanged()
                    }
                }
                job?.start()
            }) { Text(if (progress != null || message != null) "再開" else "判定する") }
        },
        dismissButton = { TextButton(onClick = closeOrCancel) { Text(if (running) "中断" else "閉じる") } },
    )
}
