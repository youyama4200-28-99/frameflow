package jp.local.smbvideo.playback

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import jp.local.smbvideo.data.ThumbnailCacheInspection
import jp.local.smbvideo.data.ThumbnailGenerator
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.domain.isBlankThumbnailFrame
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/** Generates one frame in a separate, headless VLC process, without exposing SMB secrets. */
internal class VlcThumbnailGenerator(
    private val directory: File,
    private val executable: () -> File? = { VlcThumbnailRuntime.executable() },
    private val cacheUsageAndLimit: suspend () -> Pair<Long, Long>,
    private val timeoutMs: Long = 30_000,
    private val onProcessStarted: (Process) -> Unit = {},
) : ThumbnailGenerator {
    private val mutex = Mutex()
    private val inspection = ThumbnailCacheInspection(directory, ::isBlankDesktopThumbnail)

    override suspend fun generate(video: VideoAsset, credentials: SmbCredentials?): String? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (video.uri.startsWith("demo://")) return@withContext null
            video.metadata.thumbnailPath?.let { path ->
                val current = File(path)
                if (current.isFile && !inspection.needsRepair(current)) return@withContext path
            }
            directory.mkdirs()
            val key = MessageDigest.getInstance("SHA-256")
                .digest((video.id + "\u0000" + video.fingerprint).toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val target = inspection.replacementTarget(File(directory, "vlc-v2-$key.jpg"))
            if (target.isFile) return@withContext target.absolutePath
            val previous = File(directory, "vlc-$key.jpg")
            if (previous.isFile && !inspection.needsRepair(previous)) return@withContext previous.absolutePath
            val vlc = executable()?.takeIf(File::isFile) ?: return@withContext null
            val (used, limit) = cacheUsageAndLimit()
            if (used >= limit) return@withContext null
            val staging = Files.createTempDirectory(directory.toPath(), "pending-vlc-").toFile()
            var bridge: SmbLoopbackMediaServer? = null
            var published = false
            try {
                val source = if (video.uri.startsWith("smb://", true)) {
                    if (credentials == null) return@withContext null
                    SmbLoopbackMediaServer(video.uri, credentials).also { bridge = it }.mediaUrl
                } else if (video.uri.startsWith("file:", true)) {
                    // Java emits file:/C:/...; VLC on Windows needs a filesystem path
                    // or a file:/// URI rather than that single-slash form.
                    runCatching { File(java.net.URI(video.uri)).absolutePath }.getOrNull() ?: return@withContext null
                } else video.uri
                val first = capture(vlc, source, staging) ?: return@withContext null
                val duration = video.durationMs
                val sourceImage = if (duration != null && duration > 0 &&
                    isBlankThumbnailFrame(first.width, first.height, first::getRGB)) {
                    capture(vlc, source, staging, startSeconds = duration / 1000.0 * 0.75)
                        ?.takeUnless { isBlankThumbnailFrame(it.width, it.height, it::getRGB) } ?: first
                } else first
                val scale = minOf(1.0, 640.0 / maxOf(sourceImage.width, sourceImage.height))
                val width = (sourceImage.width * scale).toInt().coerceAtLeast(1)
                val height = (sourceImage.height * scale).toInt().coerceAtLeast(1)
                val output = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
                output.createGraphics().let { graphics ->
                    try {
                        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                        graphics.drawImage(sourceImage, 0, 0, width, height, null)
                    } finally { graphics.dispose() }
                }
                val jpeg = File(staging, "output.jpg")
                val writer = ImageIO.getImageWritersByFormatName("jpeg").asSequence().firstOrNull() ?: return@withContext null
                try {
                    ImageIO.createImageOutputStream(jpeg).use { imageOutput ->
                        writer.output = imageOutput
                        val params = writer.defaultWriteParam.apply { compressionMode = javax.imageio.ImageWriteParam.MODE_EXPLICIT; compressionQuality = .9f }
                        writer.write(null, javax.imageio.IIOImage(output, null, null), params)
                    }
                } finally { writer.dispose() }
                val (currentUsed, currentLimit) = cacheUsageAndLimit()
                if (jpeg.length() <= 0 || currentUsed + jpeg.length() > currentLimit) return@withContext null
                currentCoroutineContext().ensureActive()
                Files.move(jpeg.toPath(), target.toPath())
                published = true
                currentCoroutineContext().ensureActive()
                target.absolutePath
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
            finally {
                bridge?.close()
                staging.deleteRecursively()
                if (published && !currentCoroutineContext().isActive) target.delete()
            }
        }
    }

    private suspend fun capture(vlc: File, source: String, staging: File, startSeconds: Double? = null): BufferedImage? {
        currentCoroutineContext().ensureActive()
        val prefix = if (startSeconds == null) "frame" else "later"
        val args = mutableListOf(vlc.absolutePath, "--ignore-config", "--no-one-instance", "--intf=dummy",
            "--vout=dummy", "--no-audio", "--no-osd", "--no-video-title-show", "--avcodec-hw=none",
            "--video-filter=scene", "--scene-format=png", "--scene-ratio=1", "--scene-replace",
            "--scene-prefix=$prefix", "--scene-path=${staging.absolutePath}", "--run-time=2", "--play-and-exit")
        if (startSeconds != null) args += "--start-time=$startSeconds"
        args += listOf("--", source)
        var child: Process? = null
        try {
            val process = ProcessBuilder(args).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
            child = process
            onProcessStarted(process)
            val completed = withTimeoutOrNull(timeoutMs) {
                while (process.isAlive) delay(100)
                process.exitValue() == 0
            }
            return if (completed == true) ImageIO.read(File(staging, "$prefix.png")) else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: java.io.IOException) {
            return null
        } finally {
            child?.let { if (it.isAlive) { it.destroyForcibly(); it.waitFor(2, TimeUnit.SECONDS) } }
        }
    }
}

internal object VlcThumbnailRuntime {
    fun executable(): File? {
        val registry = runCatching {
            Advapi32Util.registryGetStringValue(WinReg.HKEY_LOCAL_MACHINE, "SOFTWARE\\VideoLAN\\VLC", "InstallDir")
        }.getOrNull()
        val paths = listOfNotNull(registry, System.getenv("VLC_HOME"),
            System.getenv("VLC_PLUGIN_PATH")?.let { File(it).parent },
            System.getenv("ProgramFiles")?.let { File(it, "VideoLAN/VLC").path }) +
            System.getenv("PATH").orEmpty().split(File.pathSeparator).filter(String::isNotBlank)
        return paths.map { File(it, "vlc.exe") }.firstOrNull(File::isFile)
    }
}

internal class FallbackThumbnailGenerator(
    private val primary: ThumbnailGenerator,
    private val fallback: ThumbnailGenerator,
) : ThumbnailGenerator {
    override suspend fun generate(video: VideoAsset, credentials: SmbCredentials?): String? =
        primary.generate(video, credentials) ?: fallback.generate(video, credentials)
}
