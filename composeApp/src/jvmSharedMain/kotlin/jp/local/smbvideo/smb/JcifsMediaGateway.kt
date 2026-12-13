package jp.local.smbvideo.smb

import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import jp.local.smbvideo.domain.GenreClassifier
import jp.local.smbvideo.domain.VideoAsset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Properties

class JcifsMediaGateway : RemoteMediaGateway {
    override suspend fun scan(
        share: SmbShare,
        credentials: SmbCredentials,
        maxDepth: Int,
        onProgress: (ScanProgress) -> Unit,
    ): List<VideoAsset> = withContext(Dispatchers.IO) {
        try {
            require(maxDepth in 0..32) { "探索階層は0〜32で指定してください" }
            val context = JcifsContextFactory.create(credentials)
            val found = mutableListOf<VideoAsset>()
            val counters = ScanCounters()
            try { SmbFile(share.uri, context).use { root ->
                scanDirectory(root, share.uri, 0, maxDepth, found, counters, onProgress)
            } } finally { context.close() }
            found.sortedBy { it.title.lowercase() }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw error.toSmbAccessException()
        }
    }

    private suspend fun scanDirectory(
        directory: SmbFile,
        sourceId: String,
        depth: Int,
        maxDepth: Int,
        destination: MutableList<VideoAsset>,
        counters: ScanCounters,
        onProgress: (ScanProgress) -> Unit,
    ) {
        currentCoroutineContext().ensureActive()
        check(depth <= maxDepth) { "探索階層の上限に達しました。開始フォルダを絞ってください" }
        counters.folders++
        onProgress(ScanProgress(counters.folders, destination.size, directory.canonicalPath))
        val children = directory.listFiles()
        try { children.forEach { child ->
            currentCoroutineContext().ensureActive()
            child.use {
                when {
                    it.isDirectory -> scanDirectory(
                        it,
                        sourceId,
                        depth + 1,
                        maxDepth,
                        destination,
                        counters,
                        onProgress,
                    )
                    it.name.substringAfterLast('.', missingDelimiterValue = "").lowercase() in videoExtensions -> {
                        destination += it.toVideoAsset(sourceId)
                        onProgress(ScanProgress(counters.folders, destination.size, it.canonicalPath))
                    }
                }
            }
        } } finally { children.forEach { runCatching { it.close() } } }
    }

    private fun SmbFile.toVideoAsset(sourceId: String): VideoAsset {
        val cleanTitle = name.trimEnd('/').substringBeforeLast('.')
        val size = length()
        val modified = lastModified()
        return VideoAsset(
            id = sha256(sourceId + "\u0000" + url.toString()),
            title = cleanTitle,
            uri = url.toString(),
            path = canonicalPath,
            sourceId = sourceId,
            fingerprint = sha256("$size:$modified"),
            sizeBytes = size,
            modifiedAtEpochMs = modified,
            genres = GenreClassifier.classify(canonicalPath),
        )
    }

    private data class ScanCounters(var folders: Int = 0)

    private fun sha256(value: String): String = MessageDigest
        .getInstance("SHA-256")
        .digest(value.toByteArray())
        .take(12)
        .joinToString("") { "%02x".format(it) }

    private companion object {
        val videoExtensions = setOf(
            "mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "mts", "wmv",
            "rm", "rmvb", "real",
        )
    }
}

object JcifsContextFactory {
    fun create(credentials: SmbCredentials): CIFSContext {
        val properties = Properties().apply {
            setProperty("jcifs.smb.client.minVersion", "SMB202")
            setProperty("jcifs.smb.client.maxVersion", "SMB311")
            setProperty("jcifs.smb.client.responseTimeout", "30000")
            setProperty("jcifs.smb.client.soTimeout", "35000")
        }
        val base = BaseContext(PropertyConfiguration(properties))
        val authentication = NtlmPasswordAuthenticator(
            credentials.domain,
            credentials.username,
            credentials.password,
        )
        return base.withCredentials(authentication)
    }
}
