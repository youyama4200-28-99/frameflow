package jp.local.smbvideo.playback

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

actual suspend fun platformLoadThumbnail(path: String): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
}
