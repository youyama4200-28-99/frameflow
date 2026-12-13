package jp.local.smbvideo.platform

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.io.File

/** Reuse the normal fingerprint-checked publication path. Only aggregate counts reach stdout. */
internal fun repairMissingThumbnails() = runBlocking {
    val services = createDesktopAppServices()
    check(services.library.loadPreferences()["thumbnails"] != false) { "Thumbnail generation is disabled" }
    val generator = requireNotNull(services.thumbnails)
    var empty = 0
    var failed = 0
    val requested = mutableMapOf<String, Pair<String, String>>()
    for (video in services.library.loadVideos()) {
        if (video.sizeBytes == 0L) {
            if (video.metadata.thumbnailPath?.let { File(it).isFile } != true) empty++
            continue
        }
        try {
            val credentials = if (video.uri.startsWith("smb://", true)) services.credentials.load(video.sourceId) else null
            val path = generator.generate(video, credentials)
            if (path != null && path == video.metadata.thumbnailPath) continue
            if (path == null) failed++ else {
                services.library.saveThumbnail(video.id, video.fingerprint, path)
                requested[video.id] = video.fingerprint to path
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed++
        }
    }
    val generated = if (requested.isEmpty()) 0 else services.library.loadVideos().count { video ->
        val (fingerprint, path) = requested[video.id] ?: return@count false
        video.fingerprint == fingerprint && video.metadata.thumbnailPath == path && File(path).isFile
    }
    println("THUMBNAIL_REPAIR generated=$generated empty=$empty failed=${failed + requested.size - generated}")
}
