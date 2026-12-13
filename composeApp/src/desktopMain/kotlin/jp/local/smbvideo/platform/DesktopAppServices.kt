package jp.local.smbvideo.platform

import com.sun.jna.platform.win32.Crypt32Util
import jp.local.smbvideo.data.AppServices
import jp.local.smbvideo.data.CredentialVault
import jp.local.smbvideo.data.InspectedMedia
import jp.local.smbvideo.data.JdbcLibraryStore
import jp.local.smbvideo.data.MediaInspector
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Base64
import java.util.prefs.Preferences

fun createDesktopAppServices(): AppServices {
    val appDirectory = File(System.getProperty("user.home"), ".frameflow").apply { mkdirs() }
    val genreAnalyzer = jp.local.smbvideo.playback.OfflineVideoGenreAnalyzer()
    val library = JdbcLibraryStore(
        File(appDirectory, "library.db").absolutePath, File(appDirectory, "thumbnails"), genreAnalyzer.model?.version,
    )
    val vault = WindowsCredentialVault()
    val thumbnailDirectory = File(appDirectory, "thumbnails")
    val mpvThumbnails = jp.local.smbvideo.playback.MpvThumbnailGenerator(thumbnailDirectory,
        cacheLimitBytes = { library.loadThumbnailCacheInfo().limitBytes })
    val vlcThumbnails = jp.local.smbvideo.playback.VlcThumbnailGenerator(thumbnailDirectory,
        cacheUsageAndLimit = { library.loadThumbnailCacheInfo().let { it.usedBytes to it.limitBytes } })
    return AppServices(
        library = library,
        credentials = vault,
        inspector = DesktopMediaInspector(),
        scanner = jp.local.smbvideo.data.DifferentialScanner(library, vault),
        thumbnails = jp.local.smbvideo.playback.FallbackThumbnailGenerator(mpvThumbnails, vlcThumbnails),
        highlightAnalyzer = jp.local.smbvideo.playback.MpvHighlightAnalyzer(),
        videoGenreAnalyzer = genreAnalyzer,
    )
}

internal class WindowsCredentialVault : CredentialVault {
    private val preferences = Preferences.userRoot().node("jp/local/frameflow/credentials")

    override suspend fun save(sourceId: String, credentials: SmbCredentials) = withContext(Dispatchers.IO) {
        val plain = listOf(credentials.username, credentials.password, credentials.domain)
            .joinToString("\u0000").toByteArray(Charsets.UTF_8)
        val protected = Crypt32Util.cryptProtectData(plain)
        plain.fill(0)
        preferences.put(key(sourceId), Base64.getEncoder().encodeToString(protected))
        preferences.flush()
    }

    override suspend fun load(sourceId: String): SmbCredentials? = withContext(Dispatchers.IO) {
        val encoded = preferences.get(key(sourceId), null) ?: return@withContext null
        runCatching {
            val decrypted = Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(encoded))
            val fields = String(decrypted, Charsets.UTF_8).split('\u0000')
            decrypted.fill(0)
            SmbCredentials(fields[0], fields[1], fields.getOrElse(2) { "" })
        }.getOrNull()
    }

    override suspend fun delete(sourceId: String) = withContext(Dispatchers.IO) {
        preferences.remove(key(sourceId))
        preferences.flush()
    }

    private fun key(sourceId: String): String = "source_" + java.security.MessageDigest
        .getInstance("SHA-256")
        .digest(sourceId.toByteArray(Charsets.UTF_8))
        .take(16)
        .joinToString("") { "%02x".format(it) }
}

private class DesktopMediaInspector : MediaInspector {
    override suspend fun inspect(video: VideoAsset, credentials: SmbCredentials?): InspectedMedia = InspectedMedia(
        durationMs = video.durationMs,
        metadata = video.metadata.copy(videoCodec = video.metadata.videoCodec ?: video.uri.substringAfterLast('.').uppercase()),
    )
}
