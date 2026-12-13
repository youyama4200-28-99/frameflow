package jp.local.smbvideo.presentation.player

import jp.local.smbvideo.data.LibraryStore
import jp.local.smbvideo.domain.PlaybackProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class PlaybackHistoryAccess(private val scope: CoroutineScope, private val library: LibraryStore) {
    // Accessed on the library screen's dispatcher. Unrelated videos do not wait on one another.
    private val pending = mutableMapOf<String, Mutex>()
    private var clearing = false

    // Join the FIFO mutex before the UI can select another video. The store dispatches disk I/O.
    fun save(progress: PlaybackProgress): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        if (!clearing) ordered(progress.videoId) { library.saveProgress(progress) }
    }

    suspend fun load(videoId: String): PlaybackProgress? =
        ordered(videoId) { library.loadProgress(videoId) }

    suspend fun clearHistoryAndDisableRecording() {
        clearing = true
        try {
            // Finish checkpoints accepted before deletion so they cannot reappear after recording is enabled again.
            for (mutex in pending.values.toList()) mutex.withLock { }
            library.clearHistoryAndDisableRecording()
        } finally {
            clearing = false
        }
    }

    private suspend fun <T> ordered(videoId: String, operation: suspend () -> T): T {
        val mutex = pending.getOrPut(videoId) { Mutex() }
        try {
            return mutex.withLock { operation() }
        } finally {
            if (!mutex.isLocked && pending[videoId] === mutex) pending.remove(videoId)
        }
    }
}
