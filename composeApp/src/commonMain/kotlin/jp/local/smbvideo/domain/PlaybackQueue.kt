package jp.local.smbvideo.domain

data class QueueAdvance(val queue: List<VideoAsset>, val video: VideoAsset)

/** Failed items remain excluded for the whole session, including later shuffle cycles. */
object PlaybackQueue {
    fun previous(queue: List<VideoAsset>, currentId: String?, failedIds: Set<String>): VideoAsset? {
        val index = queue.indexOfFirst { it.id == currentId }
        return (index - 1 downTo 0).firstOrNull { queue[it].id !in failedIds }?.let(queue::get)
    }

    fun next(
        queue: List<VideoAsset>, currentId: String?, mode: PlayMode,
        cyclePool: List<VideoAsset>, failedIds: Set<String>, seed: Long,
    ): QueueAdvance? {
        val index = queue.indexOfFirst { it.id == currentId }
        queue.drop(index + 1).firstOrNull { it.id !in failedIds }?.let { return QueueAdvance(queue, it) }
        if (mode == PlayMode.STANDARD) return null
        val remaining = cyclePool.filter { it.id !in failedIds }
        if (remaining.isEmpty()) return null
        val nextQueue = DiscoveryPlanner.cycle(remaining, seed, currentId)
        return QueueAdvance(nextQueue, nextQueue.first())
    }
}

/** Keep the active shuffle cycle intact while retracing recently played items across cycle boundaries. */
internal class DiscoveryNavigation {
    private val back = ArrayDeque<String>()
    private val forward = ArrayDeque<String>()

    fun clear() {
        back.clear()
        forward.clear()
    }

    fun advanced(from: String?, to: String) {
        if (from == null || from == to) return
        if (back.size == 100) back.removeFirst()
        back.addLast(from)
    }

    fun previous(current: String?, pool: List<VideoAsset>, failed: Set<String>): VideoAsset? {
        val target = pop(back, current, pool, failed) ?: return null
        if (current != null) forward.addLast(current)
        return target
    }

    fun next(current: String?, pool: List<VideoAsset>, failed: Set<String>) = pop(forward, current, pool, failed)

    private fun pop(ids: ArrayDeque<String>, current: String?, pool: List<VideoAsset>, failed: Set<String>): VideoAsset? {
        while (ids.isNotEmpty()) {
            val id = ids.removeLast()
            if (id != current && id !in failed) pool.firstOrNull { it.id == id }?.let { return it }
        }
        return null
    }
}
