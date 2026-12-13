package jp.local.smbvideo.platform

import android.graphics.BitmapFactory
import jp.local.smbvideo.data.LibraryStore
import jp.local.smbvideo.data.ThumbnailCacheInspection
import jp.local.smbvideo.data.ThumbnailGenerator
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.domain.isBlankThumbnailFrame
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Uses the isolated metadata worker; publication belongs to the cancellable cache job. */
internal class AndroidThumbnailGenerator(private val directory: File, private val store: LibraryStore,
    private val capture: suspend (VideoAsset, SmbCredentials?, File) -> Boolean) : ThumbnailGenerator {
    private val mutex = Mutex()
    private val inspection = ThumbnailCacheInspection(directory) { file ->
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return@ThumbnailCacheInspection null
        try { isBlankThumbnailFrame(bitmap.width, bitmap.height, bitmap::getPixel) }
        finally { bitmap.recycle() }
    }

    override suspend fun generate(video: VideoAsset, credentials: SmbCredentials?): String? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (video.uri.startsWith("demo://")) return@withContext null
            val key = MessageDigest.getInstance("SHA-256")
                .digest((video.id + "\u0000" + video.fingerprint).toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val oldTarget = File(directory, "android-$key.jpg")
            val currentTarget = File(directory, "android-v2-$key.jpg")
            val existing = video.metadata.thumbnailPath?.let(::File)?.takeIf { it.isFile }
                ?: oldTarget.takeIf { it.isFile }
                ?: currentTarget.takeIf { it.isFile }
            val repair = existing?.let { inspection.needsRepair(it) } == true
            if (existing != null && !repair) return@withContext existing.path
            val fallback = existing?.path
            val target = inspection.replacementTarget(currentTarget)
            if (target.isFile) return@withContext target.absolutePath
            val before = store.loadThumbnailCacheInfo()
            if (before.usedBytes >= before.limitBytes) return@withContext fallback
            val temporary = File.createTempFile("pending-android-publish-", ".jpg", directory)
            var published = false
            try {
                if (!capture(video, credentials, temporary) || temporary.length() <= 0) return@withContext fallback
                val current = store.loadThumbnailCacheInfo()
                if (current.usedBytes + temporary.length() > current.limitBytes) return@withContext fallback
                currentCoroutineContext().ensureActive()
                if (!temporary.renameTo(target)) return@withContext fallback
                published = true
                currentCoroutineContext().ensureActive()
                target.absolutePath
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (repair) fallback else throw error
            } finally {
                temporary.delete()
                if (published && !currentCoroutineContext().isActive) target.delete()
            }
        }
    }
}
