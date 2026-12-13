package jp.local.smbvideo.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import jp.local.smbvideo.MainActivity
import jp.local.smbvideo.domain.PlaybackProgress
import jp.local.smbvideo.domain.PlayMode
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.platform.createAndroidAppServices
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var player: Player
    private lateinit var discovery: DiscoveryPlayback
    private var discoveryToken: Long? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val saves = Channel<PlaybackProgress>(Channel.UNLIMITED)
    private var lastProgress: PlaybackProgress? = null
    private var lastNonzeroProgress: PlaybackProgress? = null
    private var failedVideoId: String? = null
    private var bufferingSince = 0L
    private var audioDisabledForMute = false
    private var lastMutedPosition: Long? = null
    private var lastMutedTime = 0L
    private var lastAudioReset: Long? = null

    override fun onCreate() {
        super.onCreate()
        val services = createAndroidAppServices(applicationContext)
        CoroutineScope(Dispatchers.IO).launch {
            for (progress in saves) {
                try { services.library.saveProgress(progress) }
                catch (_: Exception) { failure.value = "再生位置を保存できませんでした" }
            }
        }
        val credentials: (String) -> SmbCredentials = { uri ->
            // Both engines resolve credentials on an I/O thread.
            runBlocking(Dispatchers.IO) {
                val source = services.library.loadSources().filter { uri.startsWith(it.share.uri) }
                    .maxByOrNull { it.share.uri.length } ?: throw IOException("共有の設定がありません")
                services.credentials.load(source.share.uri) ?: throw IOException("認証情報がありません")
            }
        }
        player = createLibVlcPlayer(this, credentials) ?: ExoPlayer.Builder(this, DefaultRenderersFactory(this).setEnableDecoderFallback(true))
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, SmbDataSource.Factory(credentials)))
                .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(2)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        discovery = DiscoveryPlayback(player)
        instance = this
        lastAudibleVolume = player.volume
        player.addListener(object : Player.Listener {
            override fun onVolumeChanged(volume: Float) {
                if (volume > 0f) lastAudibleVolume = volume
            }
            override fun onPlayerError(error: PlaybackException) {
                // Discovery can replace the queue immediately, so save the failed item first.
                failedVideoId = player.currentMediaItem?.mediaId
                saveCurrent()
                if (discovery.skipFailed()) return
                failure.value = "再生できません（${error.errorCodeName}）。別の動画を選ぶか、再生ボタンで再試行してください"
                player.playWhenReady = false
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                bufferingSince = 0L
                if (playbackState == Player.STATE_READY) {
                    if (failedVideoId == player.currentMediaItem?.mediaId) failedVideoId = null
                    failure.value = null
                }
                if (playbackState == Player.STATE_ENDED) saveCurrent()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                lastMutedPosition = null
                saveCurrent()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { bufferingSince = 0L }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                lastMutedPosition = null
                bufferingSince = 0L
                val previous = lastProgress
                if (previous != null && oldPosition.mediaItem?.mediaId == previous.videoId &&
                    previous.videoId != failedVideoId) {
                    saves.trySend(previous.copy(positionMs = oldPosition.positionMs.coerceAtLeast(0),
                        completed = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION || previous.completed,
                        lastPlayedAtEpochMs = System.currentTimeMillis()))
                }
                saveCurrent()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { failure.value = null }
        })
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        session = MediaSession.Builder(this, player)
            .setSessionActivity(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setCallback(object : MediaSession.Callback {
                override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
                    @Suppress("DEPRECATION")
                    val event = intent.getParcelableExtra<android.view.KeyEvent>(Intent.EXTRA_KEY_EVENT)
                    if (event?.action == android.view.KeyEvent.ACTION_DOWN && event.keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PAUSE && controllerInfo.packageName != packageName) {
                        externalPauseEvents++
                    }
                    return false
                }
            })
            .build()
        scope.launch {
            while (isActive) {
                discovery.tick()
                delay(250)
            }
        }
        val power = getSystemService(PowerManager::class.java)
        val audio = getSystemService(AudioManager::class.java)
        scope.launch {
            while (isActive) {
                updateMutedAudio(power, audio)
                delay(if (lastMutedPosition != null) 250L else 1_000L)
            }
        }
        scope.launch {
            while (isActive) {
                saveCurrent()
                val now = android.os.SystemClock.elapsedRealtime()
                if (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING) {
                    if (bufferingSince == 0L) bufferingSince = now
                    if (now - bufferingSince > 45_000) {
                        bufferingSince = 0
                        if (!discovery.skipFailed()) {
                            player.pause()
                            player.stop()
                            failure.value = "45秒間再生を開始・再開できませんでした。接続または動画を確認して再試行してください"
                        }
                    }
                } else bufferingSince = 0
                delay(5_000)
            }
        }
    }

    private fun updateMutedAudio(power: PowerManager, audio: AudioManager) {
        // Some devices suspend a silent AudioTrack after a minute, freezing the video clock.
        val mutedVideo = player.playWhenReady &&
            player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) &&
            (player.volume == 0f || audio.isStreamMute(AudioManager.STREAM_MUSIC) ||
                audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0)
        val screenOn = power.isInteractive
        val audioSelected = player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
        var reset = false
        if (mutedVideo && screenOn && player is ExoPlayer && player.isPlaying && audioSelected &&
            player.playbackParameters.speed == 1f && !player.isPlayingAd) {
            val now = android.os.SystemClock.elapsedRealtime()
            val position = player.currentPosition
            val previous = lastMutedPosition
            val elapsed = now - lastMutedTime
            // A suspended audio clock can stall muted video even with the screen on.
            // Drop audio for one poll, then reselect it without seeking the video.
            if (previous != null && elapsed in 225..450 && position - previous < elapsed / 3 &&
                lastAudioReset?.let { now - it >= 30_000 } != false) {
                reset = true
                lastAudioReset = now
            }
            lastMutedTime = now
            lastMutedPosition = position
        } else {
            lastMutedPosition = null
        }
        val suspendAudio = mutedVideo && (!screenOn || reset)
        if (suspendAudio && !audioDisabledForMute && !audioSelected) return
        if (suspendAudio == audioDisabledForMute) return
        audioDisabledForMute = suspendAudio
        // Change only the type flag, keeping the user's language and track overrides.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, suspendAudio).build()
    }

    private fun saveCurrent() {
        val id = player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() } ?: return
        val duration = player.duration.takeIf { it > 0 } ?: return
        val failed = id == failedVideoId || player.playerError != null
        val position = player.currentPosition.coerceAtLeast(0).let { current ->
            if (failed && current == 0L) lastNonzeroProgress?.takeIf { it.videoId == id }?.positionMs ?: current
            else current
        }
        val progress = PlaybackProgress(id, position, duration,
            !failed && (player.playbackState == Player.STATE_ENDED || position >= duration * 0.95),
            System.currentTimeMillis())
        if (lastProgress?.let { it.videoId == id && it.positionMs == progress.positionMs && it.durationMs == duration && it.completed == progress.completed } == true) return
        lastProgress = progress
        if (position > 0) lastNonzeroProgress = progress
        saves.trySend(progress)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        session.takeIf { controllerInfo.packageName == packageName || controllerInfo.isTrusted }

    override fun onDestroy() {
        if (instance === this) instance = null
        saveCurrent()
        scope.cancel()
        session?.release()
        player.release()
        saves.close() // Drain the last position without tying it to the destroyed Activity.
        session = null
        super.onDestroy()
    }

    companion object {
        private var instance: PlaybackService? = null
        internal fun createVideoView(context: Context) =
            instance?.player?.let { createLibVlcVideoView(it, context) }
        internal fun discoveryState(): Triple<PlayMode, List<VideoAsset>, Long?> {
            val service = instance ?: return Triple(PlayMode.STANDARD, emptyList(), null)
            return Triple(service.discovery.currentMode(), service.discovery.currentPool(), service.discoveryToken)
        }
        /** Called on the player thread after the controller has connected. */
        internal fun startDiscoveryOnce(mode: PlayMode, videos: List<VideoAsset>, firstId: String, token: Long) {
            val service = instance ?: return
            if (service.discoveryToken == token) return
            service.discoveryToken = token
            service.discovery.start(mode, videos, firstId)
        }
        internal fun updateDiscoveryHighlights(videos: List<VideoAsset>, token: Long) {
            val service = instance ?: return
            if (service.discoveryToken == token) service.discovery.updateHighlights(videos)
        }
        internal fun stopDiscovery() { instance?.let { it.discovery.stop(); it.discoveryToken = null } }
        val failure = MutableStateFlow<String?>(null)
        internal var externalPauseEvents: Long = 0
        internal var lastUiCommand: PlayerCommand? = null
        // Belongs to the playback session, not a view that can be recreated while muted.
        internal var lastAudibleVolume: Float = 1f
            private set
    }
}
