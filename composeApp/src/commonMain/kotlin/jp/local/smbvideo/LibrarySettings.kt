package jp.local.smbvideo

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal enum class SettingsPage(val label: String) {
    PLAYBACK("再生"), LIBRARY("ライブラリ"), THUMBNAILS("サムネイル"), HISTORY("履歴"), VIDEO("動画管理")
}

@Composable
internal fun LibrarySettings(
    page: SettingsPage,
    select: (SettingsPage) -> Unit,
    close: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(12.dp).widthIn(max = 760.dp).heightIn(max = 520.dp).fillMaxSize(),
            shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("設定", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = close) { Text("閉じる") }
                }
                HorizontalDivider()
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.width(138.dp).fillMaxHeight().background(MaterialTheme.colorScheme.background)
                        .verticalScroll(rememberScrollState()).padding(8.dp)) {
                        SettingsPage.entries.forEach { item ->
                            val active = item == page
                            Row(Modifier.fillMaxWidth().semantics { selected = active }
                                .clickable { select(item) }.padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                val ink = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                if (active) Box(Modifier.width(3.dp).height(18.dp).background(ink))
                                Text(item.label, Modifier.padding(start = if (active) 9.dp else 12.dp),
                                    color = ink, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    key(page) {
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(page.label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
                            content()
                        }
                    }
                }
            }
        }
    }
}
