package jp.local.smbvideo.presentation.menu

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import jp.local.smbvideo.data.LibraryStore
import jp.local.smbvideo.data.ThumbnailCacheInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ThumbnailCacheUiState(
    val info: ThumbnailCacheInfo? = null,
    val selectedLimitMiB: Int = 256,
    val busy: Boolean = false,
    val error: String? = null,
)

class ThumbnailCacheViewModel(private val library: LibraryStore) {
    private val mutableState = MutableStateFlow(ThumbnailCacheUiState())
    val state = mutableState.asStateFlow()

    suspend fun load() {
        try {
            val info = library.loadThumbnailCacheInfo()
            mutableState.update { it.copy(info = info, selectedLimitMiB = info.limitMiB, error = null) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { mutableState.update { it.copy(error = "使用量を読み込めませんでした") } }
    }

    fun select(limitMiB: Int) {
        if (limitMiB in ThumbnailCacheInfo.allowedLimitsMiB && !state.value.busy)
            mutableState.update { it.copy(selectedLimitMiB = limitMiB) }
    }

    suspend fun save(): Boolean {
        if (state.value.busy || state.value.info == null) return false
        mutableState.update { it.copy(busy = true, error = null) }
        return try {
            library.setThumbnailCacheLimit(state.value.selectedLimitMiB)
            true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            mutableState.update { it.copy(error = "容量上限を保存できませんでした") }
            false
        } finally { mutableState.update { it.copy(busy = false) } }
    }
}

@Composable
fun ThumbnailCacheSettingsDialog(library: LibraryStore, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val viewModel = remember(library) { ThumbnailCacheViewModel(library) }
    val state by viewModel.state.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) { viewModel.load() }
    AlertDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        title = { Text("サムネイルの容量") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.info?.let { info ->
                    val usedMiB = info.usedBytes / (1024L * 1024L)
                    Text("使用量 $usedMiB MB · ${info.imageCount}枚")
                    LinearProgressIndicator(
                        progress = { (info.usedBytes.toFloat() / (state.selectedLimitMiB * 1024L * 1024L)).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (info.usedBytes >= state.selectedLimitMiB * 1024L * 1024L)
                        Text("上限に達しています。新しいサムネイルの生成は休止します。")
                }
                Text("容量上限", style = MaterialTheme.typography.labelLarge)
                ThumbnailCacheInfo.allowedLimitsMiB.forEach { limit ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = !state.busy) { viewModel.select(limit) },
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = state.selectedLimitMiB == limit,
                            onClick = { viewModel.select(limit) }, enabled = !state.busy)
                        Text(if (limit >= 1024) "${limit / 1024} GB" else "$limit MB")
                    }
                }
                Text("Windowsの自動サムネイル生成に適用します。上限を下げても既存の画像は保持します。",
                    style = MaterialTheme.typography.bodySmall)
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !state.busy && state.info != null,
                onClick = { scope.launch { if (viewModel.save()) onSaved() } }) {
                Text(if (state.busy) "保存中…" else "保存")
            }
        },
        dismissButton = { TextButton(enabled = !state.busy, onClick = onDismiss) { Text("キャンセル") } },
    )
}
