package jp.local.smbvideo.data

import jp.local.smbvideo.domain.GenreClassifier
import jp.local.smbvideo.domain.MediaGenre
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class SourceGenreProgress(
    val total: Int,
    val classified: Int = 0,
    val undecided: Int = 0,
    val failed: Int = 0,
    val skipped: Int = 0,
) {
    val processed: Int get() = classified + undecided + failed + skipped
}

internal class SourceGenreCredentialsMissingException : IllegalStateException()

internal class SourceGenreClassifier(
    private val library: LibraryStore,
    private val credentials: CredentialVault,
    private val analyzer: VideoGenreAnalyzer,
) {
    private val batch = Mutex()

    suspend fun classify(
        sourceId: String,
        includeLiveAction: Boolean = false,
        onProgress: (SourceGenreProgress) -> Unit = {},
    ): SourceGenreProgress = batch.withLock {
        val modelVersion = analyzer.model?.version ?: throw VideoGenreRuntimeMissingException()
        val videos = library.pendingGenreVideos(sourceId, modelVersion, includeLiveAction)
        var progress = SourceGenreProgress(videos.size)
        onProgress(progress)
        if (videos.isEmpty()) return@withLock progress
        val credential = credentials.load(sourceId) ?: throw SourceGenreCredentialsMissingException()
        for (video in videos) {
            currentCoroutineContext().ensureActive()
            progress = try {
                val analysis = analyzer.analyze(video, credential)
                currentCoroutineContext().ensureActive()
                val genre = analysis.suggestedGenre?.takeUnless {
                    it == MediaGenre.OTHER ||
                        (includeLiveAction && it == MediaGenre.LIVE_ACTION && GenreClassifier.classify(video.path) == setOf(it))
                }
                when {
                    !library.saveGenreInference(video, modelVersion, genre, includeLiveAction) -> progress.copy(skipped = progress.skipped + 1)
                    genre == null -> progress.copy(undecided = progress.undecided + 1)
                    else -> progress.copy(classified = progress.classified + 1)
                }
            } catch (_: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                progress.copy(failed = progress.failed + 1)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (missing: VideoGenreRuntimeMissingException) {
                throw missing
            } catch (_: Exception) {
                progress.copy(failed = progress.failed + 1)
            }
            onProgress(progress)
        }
        progress
    }
}
