package jp.local.smbvideo.playback

import jp.local.smbvideo.data.HighlightAnalyzer
import jp.local.smbvideo.domain.*
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.*
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.sqrt

/** Low-resolution local analysis; no upload, audio playback, or media names in logs. */
internal class MpvHighlightAnalyzer(
    private val executable: () -> File? = { MpvRuntime.executable() },
    private val sampleCount: Int = 12,
    private val timeoutMs: Long = 90_000,
) : HighlightAnalyzer {
    override suspend fun analyze(video: VideoAsset, credentials: SmbCredentials?,
        onProgress: (Int, Int) -> Unit): List<HighlightSegment> = withContext(Dispatchers.IO) {
        val duration = requireNotNull(video.durationMs?.takeIf { it > 0 }) { "再生して動画の長さを取得してください" }
        val mpv = requireNotNull(executable()) { "mpvを設定してください" }
        require(sampleCount in 2..24)
        val root = Files.createTempDirectory("frameflow-highlight-analysis-").toFile()
        var server: SmbLoopbackMediaServer? = null
        try {
            val source = if (video.uri.startsWith("smb://", true)) {
                requireNotNull(credentials)
                SmbLoopbackMediaServer(video.uri, credentials).also { server = it }.mediaUrl
            } else video.uri
            withTimeout(timeoutMs) {
                val samples = mutableListOf<VisualHighlightSample>()
                var previous: DoubleArray? = null
                for (index in 1..sampleCount) {
                    ensureActive()
                    val position = duration * index / (sampleCount + 1)
                    val output = File(root, index.toString()).apply { mkdir() }
                    val completed = runMpv(mpv, source, 15_000,
                        "--audio=no",
                        "--hwdec=no", "--vd-lavc-threads=1", "--vo=image", "--vo-image-format=jpg",
                        "--vo-image-outdir=${output.absolutePath}", "--frames=2", "--length=2",
                        "--start=${position / 1000.0}",
                        "--vf=lavfi=[scale=160:160:force_original_aspect_ratio=decrease:reset_sar=1]")
                    if (completed) {
                        val frames = output.listFiles().orEmpty().filter { it.extension == "jpg" }
                            .sortedBy { it.name }.take(2).mapNotNull { ImageIO.read(it)?.let(::luminance) }
                        val first = frames.firstOrNull()
                        if (first != null) {
                            val mean = first.average()
                            val contrast = sqrt(first.map { (it - mean) * (it - mean) }.average())
                            val change = frames.getOrNull(1)?.let { next ->
                                first.indices.sumOf { abs(first[it] - next[it]) } / first.size
                            } ?: 0.0
                            val betweenSamples = previous?.let { last ->
                                first.indices.sumOf { abs(first[it] - last[it]) } / first.size
                            }
                            samples += VisualHighlightSample(position, mean, contrast, change,
                                changeFromPreviousSample = betweenSamples)
                            previous = first
                        }
                    }
                    onProgress(index, sampleCount)
                }
                check(samples.size >= maxOf(2, (sampleCount + 1) / 2)) { "映像を十分に読み取れませんでした" }
                val enriched = sampleHighlightAudio(samples, 10_000) { sample ->
                    val pcm = File(root, "sample.pcm")
                    try {
                        val completed = runMpv(mpv, source, 2_000, "--video=no", "--audio-channels=mono",
                            "--audio-samplerate=8000", "--audio-format=s16", "--ao=pcm",
                            "--ao-pcm-waveheader=no", "--ao-pcm-file=${pcm.absolutePath}",
                            "--start=${sample.positionMs / 1000.0}", "--length=2")
                        if (completed) readAudioRms(pcm) else null
                    } finally {
                        pcm.delete()
                    }
                }
                VisualHighlightPlanner.create(duration, enriched)
            }
        } finally {
            server?.close()
            // Only this invocation's freshly allocated private analysis directory.
            root.deleteRecursively()
        }
    }

    private suspend fun runMpv(mpv: File, source: String, timeout: Long, vararg options: String): Boolean {
        val child = ProcessBuilder(mpv.absolutePath,
            "--no-config", "--load-scripts=no", "--ytdl=no", "--terminal=yes", "--msg-level=all=no",
            "--input-terminal=no", "--idle=no", "--keep-open=no", "--sub=no", *options, "--", source)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val shutdownHook = Thread({ child.destroyForcibly() }, "frameflow-analysis-shutdown")
        Runtime.getRuntime().addShutdownHook(shutdownHook)
        try {
            return withTimeoutOrNull(timeout) {
                while (child.isAlive) delay(50)
                child.exitValue() == 0
            } == true
        } finally {
            if (child.isAlive) { child.destroyForcibly(); child.waitFor(2, TimeUnit.SECONDS) }
            runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        }
    }

    private fun readAudioRms(file: File): Double? {
        val byteCount = file.length()
        if (byteCount !in 2L..48_000L || byteCount % 2 != 0L) return null
        val bytes = file.readBytes()
        val squared = (0 until bytes.size step 2).sumOf { index ->
            val pcm = ((bytes[index + 1].toInt() shl 8) or (bytes[index].toInt() and 255)) / 32768.0
            pcm * pcm
        }
        return sqrt(squared / (bytes.size / 2))
    }

    private fun luminance(image: BufferedImage): DoubleArray = DoubleArray(32 * 18) { index ->
        val x = ((index % 32 + .5) * image.width / 32).toInt().coerceAtMost(image.width - 1)
        val y = ((index / 32 + .5) * image.height / 18).toInt().coerceAtMost(image.height - 1)
        val rgb = image.getRGB(x, y)
        ((rgb shr 16) and 255) * .2126 + ((rgb shr 8) and 255) * .7152 + (rgb and 255) * .0722
    }
}

/** A slow seek must not discard audio already measured at other positions. */
internal suspend fun sampleHighlightAudio(
    samples: List<VisualHighlightSample>,
    timeoutMs: Long,
    measure: suspend (VisualHighlightSample) -> Double?,
): List<VisualHighlightSample> {
    if (samples.isEmpty()) return samples
    val enriched = samples.toMutableList()
    // Establish a baseline across the entire timeline before filling adjacent samples.
    val order = (listOf(0, samples.size / 2, samples.lastIndex) + samples.indices).distinct()
    withTimeoutOrNull(timeoutMs) {
        for (index in order) {
            val level = measure(samples[index])
            if (level != null) enriched[index] = samples[index].copy(audioRms = level)
        }
    }
    return enriched
}
