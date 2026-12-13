package jp.local.smbvideo.playback

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.imageio.ImageIO

actual suspend fun platformLoadThumbnail(path: String): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching { ImageIO.read(File(path))?.toComposeImageBitmap() }.getOrNull()
}
