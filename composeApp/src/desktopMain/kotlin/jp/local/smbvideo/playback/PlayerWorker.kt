package jp.local.smbvideo.playback

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Serial native calls, including release, without blocking the UI or interrupting native code. */
internal class PlayerWorker {
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "frameflow-player").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val closed = AtomicBoolean(false)

    suspend fun <T> call(block: () -> T): T = withContext(dispatcher) {
        check(!closed.get()) { "Player is closed" }
        block()
    }

    fun close(release: () -> Unit) {
        if (closed.compareAndSet(false, true)) {
            // A running native call must finish before its player is released.
            executor.execute { runCatching(release) }
            dispatcher.close()
        }
    }
}
