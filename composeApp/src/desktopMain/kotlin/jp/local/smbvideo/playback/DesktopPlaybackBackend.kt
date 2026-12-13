package jp.local.smbvideo.playback

import java.io.File
import java.awt.FileDialog
import java.awt.Frame
import java.util.prefs.Preferences
import java.util.concurrent.TimeUnit

/**
 * Desktop playback is deliberately selected at the process boundary so the UI
 * and library layers remain independent from VLC/mpv. VLC stays the packaged
 * default until mpv's runtime is deliberately supplied and accepted for
 * redistribution.
 */
internal enum class DesktopPlaybackBackend {
    VLC,
    MPV;

    companion object {
        fun fromId(id: String): DesktopPlaybackBackend =
            if (id.equals("mpv", ignoreCase = true)) MPV else VLC

        fun selected(
            environment: Map<String, String> = System.getenv(),
            persistedBackend: String = DesktopPlaybackSettings.backend(),
        ): DesktopPlaybackBackend =
            environment["FRAMEFLOW_PLAYER_BACKEND"]?.let(::fromId)
                ?: fromId(persistedBackend)
    }
}

internal object DesktopPlaybackSettings {
    private val preferences = Preferences.userRoot().node("jp/local/frameflow/playback")

    fun backend(): String = preferences.get("backend", if (MpvRuntime.bundledExecutable() != null) "mpv" else "vlc")
    fun setBackend(id: String) {
        preferences.put("backend", DesktopPlaybackBackend.fromId(id).name.lowercase())
        preferences.flush()
    }
    fun mpvPath(): String? = preferences.get("mpvPath", null)
    fun setMpvPath(path: String) {
        preferences.put("mpvPath", path)
        preferences.flush()
    }
}

internal object MpvRuntime {
    fun bundledExecutable(): File? = System.getProperty("compose.application.resources.dir")
        ?.let { File(it, "mpv/mpv.exe") }?.takeIf(File::isFile)
    fun executable(
        environment: Map<String, String> = System.getenv(),
        properties: Map<String, String> = System.getProperties().stringPropertyNames()
            .associateWith(System::getProperty),
    ): File? {
        val explicit = environment["FRAMEFLOW_MPV_PATH"] ?: properties["frameflow.mpv.path"]
            ?: DesktopPlaybackSettings.mpvPath()
        if (!explicit.isNullOrBlank()) File(explicit).takeIf(File::isFile)?.let { return it }

        val appDirectory = runCatching {
            File(MpvRuntime::class.java.protectionDomain.codeSource.location.toURI()).parentFile
        }.getOrNull()
        val packagedResources = properties["compose.application.resources.dir"]?.let(::File)
        return listOfNotNull(
            packagedResources?.resolve("mpv/mpv.exe"),
            appDirectory?.resolve("mpv.exe"),
            File(System.getProperty("user.dir"), "mpv.exe"),
        ).firstOrNull(File::isFile)
    }

    fun validate(candidate: File): Boolean = runCatching {
        if (!candidate.isFile || !candidate.name.equals("mpv.exe", ignoreCase = true)) return false
        val process = ProcessBuilder(candidate.absolutePath, "--version")
            .redirectErrorStream(true)
            .start()
        val finished = process.waitFor(5, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly()
        finished && process.exitValue() == 0 &&
            process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readLine().orEmpty() }
                .contains("mpv", ignoreCase = true)
    }.getOrDefault(false)
}

actual fun platformPlaybackBackendOptions(): List<PlaybackBackendOption> {
    val mpv = MpvRuntime.executable()
    return listOf(
        PlaybackBackendOption("vlc", "VLC", true, "互換性優先の標準エンジン"),
        PlaybackBackendOption(
            "mpv",
            "mpv",
            mpv != null,
            if (mpv != null) "高速な全画面・埋め込み再生" else "mpv.exeを選択してください",
        ),
    )
}

actual fun platformSelectedPlaybackBackend(): String = DesktopPlaybackBackend.selected().name.lowercase()

actual fun platformSelectPlaybackBackend(id: String): Boolean {
    if (id == "mpv" && MpvRuntime.executable() == null) return false
    DesktopPlaybackSettings.setBackend(id)
    return true
}

actual fun platformConfigureMpvRuntime(): Boolean {
    val dialog = FileDialog(null as Frame?, "mpv.exeを選択", FileDialog.LOAD).apply {
        file = "mpv.exe"
        isMultipleMode = false
    }
    dialog.isVisible = true
    val directory = dialog.directory ?: return false
    val name = dialog.file ?: return false
    val selected = File(directory, name)
    if (!MpvRuntime.validate(selected)) return false
    DesktopPlaybackSettings.setMpvPath(selected.absolutePath)
    return true
}
