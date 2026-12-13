package jp.local.smbvideo.playback

/** Only count consecutive observations during active playback. A long gap can be a sleeping PC. */
internal class MpvProgressWatchdog {
    private var previousPosition: Long? = null
    private var lastCheck = 0L
    private var unchangedMs = 0L

    fun stalled(snapshot: PlayerSnapshot, nowMs: Long): Boolean {
        val elapsed = nowMs - lastCheck
        lastCheck = nowMs
        val position = snapshot.positionMs.takeIf { snapshot.isPlaying && !snapshot.ended && snapshot.error == null }
        unchangedMs = if (position != null && position == previousPosition && elapsed in 1..10_000) {
            unchangedMs + elapsed
        } else 0L
        previousPosition = position
        return unchangedMs >= 45_000
    }
}
