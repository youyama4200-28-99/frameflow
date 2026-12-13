package jp.local.smbvideo.playback

import jp.local.smbvideo.data.ThumbnailCacheInspection
import jp.local.smbvideo.data.ThumbnailGenerator
import jp.local.smbvideo.data.ownedThumbnailImageName
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.domain.isBlankThumbnailFrame
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.security.MessageDigest
import javax.imageio.ImageIO

/** One isolated decoder, no audio/window, no credentials or media names in logs. */
internal class MpvThumbnailGenerator(
    private val directory: File,
    private val executable: () -> File? = { MpvRuntime.executable() },
    private val maxBytes: Long = 256L * 1024 * 1024,
    private val timeoutMs: Long = 30_000,
    private val cacheLimitBytes: suspend () -> Long = { maxBytes },
) : ThumbnailGenerator {
    private val mutex = Mutex()
    private val inspection = ThumbnailCacheInspection(directory, ::isBlankDesktopThumbnail)

    override suspend fun generate(video: VideoAsset, credentials: SmbCredentials?): String? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (video.uri.startsWith("demo://")) return@withContext null
            video.metadata.thumbnailPath?.let {
                val current = File(it)
                val legacy = current.name.matches(Regex("mpv-[0-9a-f]{64}\\.jpg")) &&
                    current.canonicalFile.parentFile == directory.canonicalFile
                if (current.isFile && !legacy && !inspection.needsRepair(current)) return@withContext it
            }
            directory.mkdirs()
            val key = MessageDigest.getInstance("SHA-256")
                .digest((video.id + "\u0000" + video.fingerprint).toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val target = inspection.replacementTarget(File(directory, "mpv-v3-$key.jpg"))
            if (target.isFile) return@withContext target.absolutePath
            val previous = File(directory, "mpv-v2-$key.jpg")
            if (previous.isFile && !inspection.needsRepair(previous)) return@withContext previous.absolutePath
            val mpv = executable() ?: return@withContext null
            // Count only this generator's owned images. Unrelated files in the
            // directory must not prevent new thumbnails from being created.
            fun usedBytes() = directory.listFiles().orEmpty().filter {
                it.isFile && ownedThumbnailImageName.matches(it.name)
            }.sumOf { it.length() }
            if (usedBytes() >= cacheLimitBytes()) return@withContext null
            val temporary = Files.createTempDirectory(directory.toPath(), "pending-").toFile()
            var server: SmbLoopbackMediaServer? = null
            var published = false
            try {
                val source = if (video.uri.startsWith("smb://", true)) {
                    if (credentials == null) return@withContext null
                    SmbLoopbackMediaServer(video.uri, credentials).also { server = it }.mediaUrl
                } else video.uri
                suspend fun capture(start: String?, ignoreIndex: Boolean): Pair<File, BufferedImage>? {
                    val captureDirectory = Files.createTempDirectory(temporary.toPath(), "frame-").toFile()
                    val args = mutableListOf(
                        mpv.absolutePath, "--no-config", "--load-scripts=no", "--ytdl=no",
                        "--terminal=yes", "--msg-level=all=no", "--input-terminal=no", "--idle=no", "--keep-open=no",
                        "--audio=no", "--sub=no", "--hwdec=no", "--vd-lavc-threads=1",
                        "--vo=image", "--vo-image-format=jpg", "--vo-image-jpeg-quality=90",
                        "--vo-image-outdir=${captureDirectory.absolutePath}", "--frames=1",
                        "--vf=lavfi=[scale=640:640:force_original_aspect_ratio=decrease:reset_sar=1]",
                    )
                    if (ignoreIndex) args += "--demuxer-lavf-o=fflags=+ignidx"
                    if (start != null) args += "--start=$start"
                    args += listOf("--", source)
                    val child = ProcessBuilder(args).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD).start()
                    val hook = Thread({ child.destroyForcibly() }, "frameflow-thumbnail-shutdown")
                        .also { Runtime.getRuntime().addShutdownHook(it) }
                    try {
                        val finished = withTimeoutOrNull(timeoutMs) {
                            while (child.isAlive) delay(100)
                            child.exitValue() == 0
                        } == true
                        if (!finished) return null
                        val frame = captureDirectory.listFiles().orEmpty().singleOrNull { it.extension == "jpg" }
                            ?: return null
                        val bitmap = ImageIO.read(frame) ?: return null
                        return frame to bitmap
                    } finally {
                        if (child.isAlive) { child.destroyForcibly(); child.waitFor(2, java.util.concurrent.TimeUnit.SECONDS) }
                        runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
                    }
                }
                // Fragmented MP4s can scan the whole file before decoding their
                // first frame. Thumbnail capture only needs the opening fragments.
                val isMp4 = video.uri.substringBefore('?').substringBefore('#').endsWith(".mp4", ignoreCase = true)
                val firstWithoutIndex = if (isMp4) capture(null, ignoreIndex = true) else null
                val (first, firstBitmap) = firstWithoutIndex ?: capture(null, ignoreIndex = false)
                    ?: return@withContext null
                var image = first
                // A blank title card is rarely a useful library thumbnail. Seek only
                // when needed, and retain the first frame if the later frame fails.
                if (isBlankThumbnailFrame(firstBitmap)) {
                    for (position in listOf("3", "75%")) {
                        val later = capture(position, ignoreIndex = firstWithoutIndex != null)
                        if (later != null && !isBlankThumbnailFrame(later.second)) {
                            image = later.first
                            break
                        }
                    }
                }
                if (usedBytes() + image.length() > cacheLimitBytes()) return@withContext null
                currentCoroutineContext().ensureActive()
                Files.move(image.toPath(), target.toPath())
                published = true
                target.absolutePath
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } finally {
                server?.close()
                // Only files in this invocation's private staging directory are removed.
                temporary.deleteRecursively()
                if (published && !currentCoroutineContext().isActive) target.delete()
            }
        }
    }

    private fun isBlankThumbnailFrame(bitmap: BufferedImage): Boolean =
        isBlankThumbnailFrame(bitmap.width, bitmap.height, bitmap::getRGB)
}

internal fun isBlankDesktopThumbnail(file: File): Boolean? {
    val image = try { ImageIO.read(file) } catch (_: java.io.IOException) { null }
        ?: return null
    return isBlankThumbnailFrame(image.width, image.height, image::getRGB)
}
