package jp.local.smbvideo.data

import jp.local.smbvideo.domain.MediaTechnicalMetadata
import jp.local.smbvideo.domain.MediaGenre
import jp.local.smbvideo.domain.PlaybackProgress
import jp.local.smbvideo.domain.Playlist
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.smb.SmbCredentials
import jp.local.smbvideo.smb.SmbShare
import jp.local.smbvideo.smb.ScanProgress
import kotlinx.coroutines.flow.Flow

data class SyncReport(
    val added: Int,
    val updated: Int,
    val removed: Int,
    val total: Int,
)

data class ThumbnailCacheInfo(
    val usedBytes: Long = 0,
    val imageCount: Int = 0,
    val limitMiB: Int = 256,
) {
    val limitBytes: Long get() = limitMiB * 1024L * 1024L
    val isFull: Boolean get() = usedBytes >= limitBytes
    companion object {
        val allowedLimitsMiB = listOf(64, 128, 256, 512, 1024, 2048, 4096)
    }
}

interface LibraryStore {
    suspend fun loadPreferences(): Map<String, Boolean>
    suspend fun setPreference(key: String, enabled: Boolean)
    suspend fun clearHistoryAndDisableRecording()
    suspend fun clearThumbnailCache(): Int
    /** Reclaims only old, unreferenced cache files owned by this app. */
    suspend fun pruneOrphanThumbnails(): Int = 0
    suspend fun loadThumbnailCacheInfo(): ThumbnailCacheInfo
    suspend fun setThumbnailCacheLimit(limitMiB: Int)
    suspend fun saveThumbnail(videoId: String, fingerprint: String, path: String)
    suspend fun saveSource(source: ScanSource)
    suspend fun loadSources(): List<ScanSource>
    /** Returns false when the source no longer exists; leaves other sources untouched. */
    suspend fun setSourceAutoScan(sourceId: String, enabled: Boolean): Boolean
    /** Removes library records only. Remote media is never deleted. */
    suspend fun removeSource(sourceId: String): Int
    suspend fun isAutoScanEnabled(): Boolean = loadPreferences()["autoScan"]
        ?: loadSources().let { it.isEmpty() || it.any { source -> source.autoScan } }
    /** Master switch; never changes individual source eligibility. */
    suspend fun setAutoScan(enabled: Boolean)
    suspend fun recordScan(sourceId: String, successAt: Long?, error: String?)
    suspend fun reconcile(sourceId: String, assets: List<VideoAsset>): SyncReport
    suspend fun loadVideos(): List<VideoAsset>
    suspend fun updateMetadata(videoId: String, durationMs: Long?, metadata: MediaTechnicalMetadata)
    suspend fun saveProgress(progress: PlaybackProgress)
    suspend fun loadProgress(videoId: String): PlaybackProgress?
    suspend fun loadAllProgress(): Map<String, PlaybackProgress>
    fun observeProgress(): Flow<Map<String, PlaybackProgress>>
    suspend fun setFavorite(videoId: String, favorite: Boolean)
    suspend fun setGenres(videoId: String, genres: Set<jp.local.smbvideo.domain.MediaGenre>?)
    suspend fun setFolderGenres(videoId: String, genres: Set<jp.local.smbvideo.domain.MediaGenre>?)
    suspend fun pendingGenreVideos(sourceId: String, modelVersion: String, includeLiveAction: Boolean = false): List<VideoAsset>
    suspend fun saveGenreInference(video: VideoAsset, modelVersion: String, genre: MediaGenre?, includeLiveAction: Boolean = false): Boolean
    suspend fun saveAnalyzedHighlights(videoId: String, fingerprint: String,
        segments: List<jp.local.smbvideo.domain.HighlightSegment>): Boolean
    suspend fun loadPlaylists(): List<Playlist>
    suspend fun createPlaylist(name: String): Playlist
    suspend fun addToPlaylist(playlistId: String, videoId: String)
    suspend fun removeFromPlaylist(playlistId: String, videoId: String)
}

data class ScanSource(
    val share: SmbShare,
    val autoScan: Boolean = true,
    val lastSuccessMs: Long? = null,
    val lastError: String? = null,
)

interface LibraryScanner {
    suspend fun refresh(sourceId: String, onProgress: (ScanProgress) -> Unit = {}): SyncReport
    suspend fun scan(share: SmbShare, credentials: SmbCredentials, onProgress: (ScanProgress) -> Unit = {}): SyncReport
    suspend fun scanDue(): Boolean
    suspend fun editSource(previousSourceId: String, share: SmbShare, credentials: SmbCredentials,
        onProgress: (ScanProgress) -> Unit = {}): SyncReport
    suspend fun forgetSource(sourceId: String): Int
}

interface CredentialVault {
    suspend fun save(sourceId: String, credentials: SmbCredentials)
    suspend fun load(sourceId: String): SmbCredentials?
    suspend fun delete(sourceId: String)
}

interface MediaInspector {
    suspend fun inspect(video: VideoAsset, credentials: SmbCredentials?): InspectedMedia
}

fun interface ThumbnailGenerator {
    suspend fun generate(video: VideoAsset, credentials: SmbCredentials?): String?
}

interface HighlightAnalyzer {
    suspend fun analyze(video: VideoAsset, credentials: SmbCredentials?,
        onProgress: (Int, Int) -> Unit = { _, _ -> }): List<jp.local.smbvideo.domain.HighlightSegment>
}

interface VideoGenreAnalyzer {
    val model: VideoGenreModel? get() = SIGLIP
    suspend fun analyze(video: VideoAsset, credentials: SmbCredentials?): VideoGenreAnalysis

    companion object {
        // Change this when the checkpoint or the prompts/scoring contract changes.
        val SIGLIP = VideoGenreModel(
            "siglip-base-patch16-224@7fd15f0689c79d79e38b1c2e2e2370a7bf2761ed:genre-v1", "SigLIP",
        )
        val TINYCLIP = VideoGenreModel(
            "TinyCLIP-ViT-39M-16-Text-19M-YFCC15M@07a4b0bc751cb64fecd2b661c048c1dd98d69444:clip-softmax-v2", "TinyCLIP",
        )
    }
}

data class VideoGenreModel(val version: String, val displayName: String)

data class VideoGenreAnalysis(val sampledFrames: Int, val suggestedGenre: MediaGenre?)

class VideoGenreRuntimeMissingException : IllegalStateException()

data class InspectedMedia(
    val durationMs: Long? = null,
    val metadata: MediaTechnicalMetadata = MediaTechnicalMetadata(),
)

data class AppServices(
    val library: LibraryStore,
    val credentials: CredentialVault,
    val inspector: MediaInspector,
    val scanner: LibraryScanner,
    val playerOwnsProgress: Boolean = false,
    val thumbnails: ThumbnailGenerator? = null,
    val highlightAnalyzer: HighlightAnalyzer? = null,
    val videoGenreAnalyzer: VideoGenreAnalyzer? = null,
) {
    internal val sourceGenreClassifier = videoGenreAnalyzer?.let { SourceGenreClassifier(library, credentials, it) }
}
