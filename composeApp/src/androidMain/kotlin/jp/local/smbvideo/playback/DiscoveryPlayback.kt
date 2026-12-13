package jp.local.smbvideo.playback

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import jp.local.smbvideo.domain.DiscoveryPlanner
import jp.local.smbvideo.domain.HighlightSegment
import jp.local.smbvideo.domain.PlayMode
import jp.local.smbvideo.domain.VideoAsset

/** Runs on the playback service's player thread, independently of the Activity. */
@OptIn(UnstableApi::class)
internal class DiscoveryPlayback(private val player: Player, private val seed: () -> Long = System::currentTimeMillis) {
    private var mode = PlayMode.STANDARD
    private var pool = emptyList<VideoAsset>()
    private var segment: HighlightSegment? = null
    private var segmentItem: String? = null
    private var failed = emptySet<String>()
    fun currentMode(): PlayMode = mode
    fun currentPool(): List<VideoAsset> = pool

    // Keep the current segment and playlist untouched; updated candidates apply
    // the next time an item is selected for highlight playback.
    fun updateHighlights(videos: List<VideoAsset>) {
        val updated = videos.associateBy { it.id }
        pool = pool.map { existing ->
            val replacement = updated[existing.id]
            if (replacement != null && replacement.fingerprint == existing.fingerprint)
                existing.copy(analyzedHighlights = replacement.analyzedHighlights)
            else existing
        }
    }

    fun start(mode: PlayMode, videos: List<VideoAsset>, firstId: String) {
        val available = videos.filterNot { it.uri.startsWith("demo://") }.distinctBy { it.id }
        val first = available.firstOrNull { it.id == firstId } ?: return
        if (mode == PlayMode.STANDARD) { stop(); return }
        this.mode = mode
        pool = available
        failed = emptySet()
        segment = null
        segmentItem = null
        val order = listOf(first) + DiscoveryPlanner.cycle(available.filterNot { it.id == firstId }, seed(), firstId)
        val position = if (player.currentMediaItem?.mediaId == firstId) player.currentPosition else 0L
        player.setMediaItems(order.map(::mediaItem), 0, position)
        player.prepare()
        player.play()
    }

    fun stop() {
        if (mode != PlayMode.STANDARD && player.currentMediaItemIndex in 0 until player.mediaItemCount) {
            val index = player.currentMediaItemIndex
            if (index + 1 < player.mediaItemCount) player.removeMediaItems(index + 1, player.mediaItemCount)
            if (index > 0) player.removeMediaItems(0, index)
        }
        mode = PlayMode.STANDARD
        pool = emptyList()
        failed = emptySet()
        segment = null
        segmentItem = null
    }

    fun skipFailed(): Boolean {
        if (mode == PlayMode.STANDARD) return false
        player.currentMediaItem?.mediaId?.let { failed = failed + it }
        pool = pool.filterNot { it.id in failed }
        if (pool.isEmpty()) { stop(); return false }
        nextCycle()
        return true
    }

    fun tick() {
        if (mode == PlayMode.STANDARD || pool.isEmpty()) return
        if (player.playbackState == Player.STATE_ENDED && player.playWhenReady) {
            nextCycle()
            return
        }
        if (mode != PlayMode.HIGHLIGHTS || player.playbackState != Player.STATE_READY) return
        val id = player.currentMediaItem?.mediaId ?: return
        if (segmentItem != id) {
            val video = pool.firstOrNull { it.id == id } ?: return
            val selected = DiscoveryPlanner.highlight(video, player.duration, seed()) ?: return
            segmentItem = id
            segment = selected
            player.seekTo(selected.startMs)
            return
        }
        val active = segment ?: return
        if (player.isPlaying && player.currentPosition >= active.endMs) {
            if (player.hasNextMediaItem()) player.seekToNextMediaItem() else nextCycle()
        }
    }

    private fun nextCycle() {
        val order = DiscoveryPlanner.cycle(pool, seed(), player.currentMediaItem?.mediaId)
        segment = null
        segmentItem = null
        player.setMediaItems(order.map(::mediaItem), 0, 0)
        player.prepare()
        player.play()
    }

    private fun mediaItem(video: VideoAsset): MediaItem = MediaItem.Builder()
        .setMediaId(video.id).setUri(video.uri)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(video.title).build()).build()
}
