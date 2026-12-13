package jp.local.smbvideo.playback

import jp.local.smbvideo.data.VideoGenreAnalysis
import jp.local.smbvideo.data.VideoGenreAnalyzer
import jp.local.smbvideo.data.VideoGenreModel
import jp.local.smbvideo.data.VideoGenreRuntimeMissingException
import jp.local.smbvideo.domain.MediaGenre
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.TimeUnit

internal class OfflineVideoGenreAnalyzer : VideoGenreAnalyzer {
    private val analysisLock = Mutex()
    private val appData = environmentPath("LOCALAPPDATA") ?: File(System.getProperty("user.home"))
    private val frameFlow = appData.resolve("FrameFlow")
    private val python = environmentPath("FRAMEFLOW_GENRE_PYTHON")
        ?: frameFlow.resolve("genre-runtime/Scripts/python.exe")
    private val installed = if (python.isFile) {
        val explicit = environmentPath("FRAMEFLOW_GENRE_MODEL")
        ModelKind.entries.firstNotNullOfOrNull { kind ->
            val directory = explicit ?: frameFlow.resolve("models/${kind.directoryName}")
            kind.takeIf { it.fits(directory) }?.let { InstalledModel(it, directory) }
        }
    } else null
    override val model: VideoGenreModel? = installed?.kind?.identity

    override suspend fun analyze(video: VideoAsset, credentials: SmbCredentials?): VideoGenreAnalysis =
        analysisLock.withLock {
            withContext(Dispatchers.IO) {
                val runtime = installed ?: throw VideoGenreRuntimeMissingException()
                if (!python.isFile || !runtime.kind.fits(runtime.directory)) {
                    throw VideoGenreRuntimeMissingException()
                }

                val work = Files.createTempDirectory("frameflow-genre-").toFile()
                val script = work.resolve("classify-video-genre.py")
                val response = work.resolve("result.json")
                var server: SmbLoopbackMediaServer? = null
                try {
                    checkNotNull(javaClass.getResourceAsStream("/genre/${script.name}")).use { input ->
                        script.outputStream().use { output -> input.copyTo(output) }
                    }
                    val command = mutableListOf(
                        python.absolutePath, "-I", script.absolutePath, "--model", runtime.directory.absolutePath,
                        "--model-kind", runtime.kind.directoryName,
                    )
                    val source = when {
                        video.uri.startsWith("smb://", ignoreCase = true) -> {
                            command += "--frameflow-loopback"
                            SmbLoopbackMediaServer(video.uri, requireNotNull(credentials)).also { server = it }.mediaUrl
                        }
                        video.uri.startsWith("file:", ignoreCase = true) -> File(URI(video.uri)).absolutePath
                        else -> File(video.uri).absolutePath
                    }
                    command += listOf("--", source)
                    val process = ProcessBuilder(command)
                        .directory(work)
                        .redirectOutput(response)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start()
                    try {
                        process.outputStream.close()
                        withTimeout(10 * 60_000L) {
                            while (process.isAlive) delay(100)
                        }
                        check(process.exitValue() == 0 && response.length() in 1L..64 * 1024L)
                        val result = Json.parseToJsonElement(response.readText()).jsonObject
                        val genre = result.getValue("suggestedGenre").jsonPrimitive.contentOrNull?.let(MediaGenre::valueOf)
                        VideoGenreAnalysis(result.getValue("frames").jsonPrimitive.int, genre)
                    } finally {
                        if (process.isAlive) {
                            process.descendants().use { children -> children.forEach { it.destroyForcibly() } }
                            process.destroyForcibly()
                            process.waitFor(2, TimeUnit.SECONDS)
                        }
                    }
                } finally {
                    server?.close()
                    response.delete()
                    script.delete()
                    work.delete()
                }
            }
        }

    private data class InstalledModel(val kind: ModelKind, val directory: File)

    private fun environmentPath(name: String): File? =
        System.getenv(name)?.takeIf(String::isNotBlank)?.let(::File)

    private enum class ModelKind(val directoryName: String, val identity: VideoGenreModel, val weightBytes: Long) {
        TINYCLIP("tinyclip", VideoGenreAnalyzer.TINYCLIP, 332_443_148),
        SIGLIP("siglip", VideoGenreAnalyzer.SIGLIP, 812_672_320);

        fun fits(directory: File): Boolean =
            directory.resolve("model.safetensors").length() == weightBytes &&
                listOf("config.json", "preprocessor_config.json", "tokenizer.json").all { directory.resolve(it).isFile }
    }
}
