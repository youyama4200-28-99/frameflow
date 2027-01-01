package jp.local.smbvideo

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Constraints
import jp.local.smbvideo.domain.LibraryView
import jp.local.smbvideo.domain.PlayMode
import jp.local.smbvideo.domain.DiscoveryPlanner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.CompositionLocalProvider
import jp.local.smbvideo.playback.FloatingActions
import jp.local.smbvideo.playback.FloatingPlayerSize
import jp.local.smbvideo.domain.DiscoveryNavigation
import jp.local.smbvideo.domain.PlaybackQueue
import jp.local.smbvideo.playback.LocalFloatingActions
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.local.smbvideo.domain.HighlightPlanner
import jp.local.smbvideo.domain.HighlightSegment
import jp.local.smbvideo.domain.MediaGenre
import jp.local.smbvideo.domain.MediaTechnicalMetadata
import jp.local.smbvideo.domain.PlaybackProgress
import jp.local.smbvideo.domain.Playlist
import jp.local.smbvideo.domain.SmartShufflePlanner
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.presentation.player.trackMenuEntries
import jp.local.smbvideo.data.AppServices
import jp.local.smbvideo.data.ScanSource
import jp.local.smbvideo.playback.PlatformVideoPlayer
import jp.local.smbvideo.playback.PlatformPlayerBackHandler
import jp.local.smbvideo.playback.PlatformPlayerWindowControls
import jp.local.smbvideo.playback.PlatformPlaybackMenuExtras
import jp.local.smbvideo.playback.PlayerAction
import jp.local.smbvideo.playback.PlayerCommand
import jp.local.smbvideo.playback.PlayerSnapshot
import jp.local.smbvideo.playback.platformEpochMillis
import jp.local.smbvideo.playback.platformHover
import jp.local.smbvideo.playback.platformNativePlaybackOverlay
import jp.local.smbvideo.playback.platformLoadThumbnail
import jp.local.smbvideo.playback.platformPlaybackBackendOptions
import jp.local.smbvideo.playback.platformSelectedPlaybackBackend
import jp.local.smbvideo.playback.platformSelectPlaybackBackend
import jp.local.smbvideo.playback.platformConfigureMpvRuntime
import jp.local.smbvideo.playback.videoAspectRatio
import jp.local.smbvideo.presentation.player.PlayerPanelIntent
import jp.local.smbvideo.presentation.player.PlaybackHistoryAccess
import jp.local.smbvideo.presentation.player.PlayerPanelUiState
import jp.local.smbvideo.presentation.player.PlayerPanelViewModel
import jp.local.smbvideo.presentation.player.PlaybackVolumeControl
import jp.local.smbvideo.presentation.player.PlaybackControlsOverlay
import jp.local.smbvideo.presentation.menu.LibraryListTotalsDialog
import jp.local.smbvideo.presentation.menu.LibraryMenuIntent
import jp.local.smbvideo.presentation.menu.LibraryMenuSection
import jp.local.smbvideo.presentation.menu.LibraryMenuViewModel
import jp.local.smbvideo.smb.ScanProgress
import jp.local.smbvideo.smb.SmbCredentials
import jp.local.smbvideo.smb.SmbShare
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val Midnight = Color(0xFF090E1A)
private val Panel = Color(0xFF111A2B)
private val PanelRaised = Color(0xFF18243A)
private val Cyan = Color(0xFF53D6C7)
private val SoftWhite = Color(0xFFEAF2FF)
private val Muted = Color(0xFF95A5BE)

@Composable
fun SmbVideoApp(services: AppServices, pictureInPicture: Boolean = false, initialVideoId: String? = null,
    compactWindow: Boolean = false, onToggleCompact: (() -> Unit)? = null,
    fullscreenWindow: Boolean = false, onToggleFullscreen: (() -> Unit)? = null, desktopLibrary: Boolean = false) {
    val colors = androidx.compose.material3.darkColorScheme(
        primary = Cyan,
        onPrimary = Midnight,
        background = Midnight,
        onBackground = SoftWhite,
        surface = Panel,
        onSurface = SoftWhite,
        surfaceVariant = PanelRaised,
        onSurfaceVariant = Muted,
    )

    val font = remember { jp.local.smbvideo.playback.platformUiFont() }
    val base = androidx.compose.material3.Typography()
    val typography = base.copy(
        bodyLarge = base.bodyLarge.copy(fontFamily = font), bodyMedium = base.bodyMedium.copy(fontFamily = font), bodySmall = base.bodySmall.copy(fontFamily = font),
        titleLarge = base.titleLarge.copy(fontFamily = font), titleMedium = base.titleMedium.copy(fontFamily = font), titleSmall = base.titleSmall.copy(fontFamily = font),
        labelLarge = base.labelLarge.copy(fontFamily = font), labelMedium = base.labelMedium.copy(fontFamily = font), labelSmall = base.labelSmall.copy(fontFamily = font))
    MaterialTheme(colorScheme = colors, typography = typography) {
        LibraryScreen(services, pictureInPicture, initialVideoId, compactWindow, onToggleCompact, fullscreenWindow, onToggleFullscreen, desktopLibrary)
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
private fun LibraryScreen(services: AppServices, pictureInPicture: Boolean, initialVideoId: String?, compactWindow: Boolean,
    onToggleCompact: (() -> Unit)?, fullscreenWindow: Boolean, onToggleFullscreen: (() -> Unit)?, desktopLibrary: Boolean) {
    val scope = rememberCoroutineScope()
    val historyAccess = remember(scope, services.library) { PlaybackHistoryAccess(scope, services.library) }
    var videos by remember { mutableStateOf<List<VideoAsset>>(emptyList()) }
    var selected by remember { mutableStateOf<VideoAsset?>(null) }
    var selectedGenre by remember { mutableStateOf<MediaGenre?>(null) }
    var selectedSourceId by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var showConnection by remember { mutableStateOf(false) }
    var editingSource by remember { mutableStateOf<ScanSource?>(null) }
    var genreBatchSource by remember { mutableStateOf<ScanSource?>(null) }
    var removingSource by remember { mutableStateOf<ScanSource?>(null) }
    var connectionError by remember { mutableStateOf<String?>(null) }
    var showPlaylistDialog by remember { mutableStateOf(false) }
    var showLibraryListTotals by remember { mutableStateOf(false) }
    var isScanning by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("ライブラリを読み込み中…") }
    var queue by remember { mutableStateOf<List<VideoAsset>>(emptyList()) }
    val playback by remember(services.library) { services.library.observeProgress() }.collectAsState(emptyMap())
    var playlists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var selectedCredentials by remember { mutableStateOf<SmbCredentials?>(null) }
    var resumePositionMs by remember { mutableStateOf(0L) }
    var playerSnapshot by remember { mutableStateOf(PlayerSnapshot()) }
    var playerCommand by remember { mutableStateOf<PlayerCommand?>(null) }
    var commandSequence by remember { mutableStateOf(0L) }
    var lastSavedPosition by remember { mutableStateOf(0L) }
    var scanningJob by remember { mutableStateOf<Job?>(null) }
    var scanProgress by remember { mutableStateOf<ScanProgress?>(null) }
    var libraryView by remember { mutableStateOf(LibraryView.ALL) }
    var historyEnabled by remember { mutableStateOf(true) }
    var resumeEnabled by remember { mutableStateOf(true) }
    var showThumbnails by remember { mutableStateOf(true) }
    var showThumbnailSettings by remember { mutableStateOf(false) }
    var pendingDeletion by remember { mutableStateOf<String?>(null) }
    var maintenanceBusy by remember { mutableStateOf(false) }
    var thumbnailJob by remember { mutableStateOf<Job?>(null) }
    var preferencesLoaded by remember { mutableStateOf(false) }
    var selectedPlaylistId by remember { mutableStateOf<String?>(null) }
    var lastAutoAdvancedId by remember { mutableStateOf<String?>(null) }
    var persistedMetadataKey by remember { mutableStateOf<String?>(null) }
    var autoScan by remember { mutableStateOf(true) }
    var sourcesLoaded by remember { mutableStateOf(false) }
    var sources by remember { mutableStateOf<List<ScanSource>>(emptyList()) }
    val playerPanelViewModel = remember { PlayerPanelViewModel() }
    val floatingSize = remember { FloatingPlayerSize() }
    val navigation = remember { DiscoveryNavigation() }
    val playerPanelUiState by playerPanelViewModel.state.collectAsState()
    val menuViewModel = remember { LibraryMenuViewModel() }
    val menuUiState by menuViewModel.state.collectAsState()
    val expandedPlayer = playerPanelUiState.windowExpanded || compactWindow || fullscreenWindow
    var shareWarning by remember { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf(PlayMode.STANDARD) }
    var generation by remember { mutableStateOf(0L) }
    var readyVideoId by remember(selected?.id, generation) { mutableStateOf<String?>(null) }
    var cyclePool by remember { mutableStateOf<List<VideoAsset>>(emptyList()) }
    var failedInSession by remember { mutableStateOf<Set<String>>(emptySet()) }
    var activeSegment by remember { mutableStateOf<HighlightSegment?>(null) }
    var segmentSeekConfirmed by remember { mutableStateOf(false) }
    var genreEditor by remember { mutableStateOf<VideoAsset?>(null) }
    var analysisVideo by remember { mutableStateOf<VideoAsset?>(null) }
    var day by remember { mutableStateOf(jp.local.smbvideo.playback.platformDayKey()) }
    val todayOnly = libraryView == LibraryView.TODAY
    val searchResults = remember(videos, query) {
        if (query.isBlank()) videos else videos.filter { video ->
            video.title.contains(query, ignoreCase = true) || video.path.contains(query, ignoreCase = true)
        }
    }
    val dailyPicks = remember(day, searchResults, playback, selectedSourceId, todayOnly) {
        if (todayOnly) DiscoveryPlanner.daily(searchResults, playback, day, selectedSourceId) else emptyList()
    }
    var libraryOpen by remember { mutableStateOf(false) }
    var playerMinimized by remember { mutableStateOf(false) }
    // Heavyweight Windows video surfaces paint above Compose dialogs. Keep the
    // player alive but shrink its native surface while a dialog needs focus.
    var showSettings by remember { mutableStateOf(false) }
    var settingsPage by remember { mutableStateOf(SettingsPage.PLAYBACK) }
    val dialogVisible = pendingDeletion != null || genreEditor != null || showPlaylistDialog ||
        showLibraryListTotals || showConnection || showThumbnailSettings || removingSource != null ||
        analysisVideo != null || genreBatchSource != null
    val playerCollapsed = playerMinimized || dialogVisible || showSettings
    var playbackBackendOptions by remember { mutableStateOf(platformPlaybackBackendOptions()) }
    var playbackBackendId by remember { mutableStateOf(platformSelectedPlaybackBackend()) }
    LaunchedEffect(Unit) { while (true) { day = jp.local.smbvideo.playback.platformDayKey(); delay(60_000) } }
    fun startSession(items: List<VideoAsset>, selectedMode: PlayMode) {
        val candidates = DiscoveryPlanner.candidates(items)
        if (candidates.isEmpty()) {
            status = "再生できる動画がありません"
            return
        }
        mode = selectedMode
        navigation.clear()
        cyclePool = candidates
        failedInSession = emptySet()
        queue = DiscoveryPlanner.cycle(candidates, currentSeed(), selected?.id)
        selected = queue.first()
        generation++
        activeSegment = null
        status = "${selectedMode.label} · ${queue.size}本"
    }
    fun switchVideo(target: VideoAsset) {
        selected = videos.firstOrNull { it.id == target.id } ?: target
        generation++
        activeSegment = null
    }
    fun previousVideo() {
        val previous = if (mode == PlayMode.STANDARD) {
            PlaybackQueue.previous(queue, selected?.id, failedInSession)
        } else navigation.previous(selected?.id, cyclePool, failedInSession)
        previous?.let(::switchVideo)
    }
    fun advanceSession(): Boolean {
        val discovery = mode != PlayMode.STANDARD && !services.playerOwnsProgress
        val replay = if (discovery) navigation.next(selected?.id, cyclePool, failedInSession) else null
        val target = replay ?: run {
            val next = PlaybackQueue.next(
                queue, selected?.id, mode, cyclePool, failedInSession, currentSeed(),
            ) ?: return false
            queue = next.queue
            next.video
        }
        if (discovery) navigation.advanced(selected?.id, target.id)
        switchVideo(target)
        return true
    }

    LaunchedEffect(Unit) {
        while (true) {
            sources = services.library.loadSources()
            autoScan = services.library.isAutoScanEnabled()
            sourcesLoaded = true
            if (sources.isNotEmpty() && !isScanning) {
                val refreshed = services.library.loadVideos()
                videos = refreshed
                shareWarning = sources.count { autoScan && it.autoScan && it.lastError != null }.takeIf { it > 0 }?.let { "共有スキャン：${it}件でエラー（再生状態とは別）" }
            }
            delay(15_000)
        }
    }

    LaunchedEffect(Unit) {
        val preferences = services.library.loadPreferences()
        historyEnabled = preferences["history"] ?: true
        resumeEnabled = preferences["resume"] ?: true
        showThumbnails = preferences["thumbnails"] ?: true
        preferencesLoaded = true
        videos = services.library.loadVideos().ifEmpty { sampleLibrary() }
        queue = videos
        selected = videos.firstOrNull { it.id == initialVideoId } ?: videos.firstOrNull()
        playlists = services.library.loadPlaylists()
        status = if (videos.any { it.sourceId != "demo" }) "保存済みライブラリを読み込みました" else "デモライブラリを表示中"
    }

    LaunchedEffect(selected?.id, generation) {
        val video = selected ?: return@LaunchedEffect
        lastAutoAdvancedId = null
        activeSegment = null
        segmentSeekConfirmed = false
        readyVideoId = null
        selectedCredentials = if (video.sourceId == "demo") null else services.credentials.load(video.sourceId)
        resumePositionMs = if (resumeEnabled && mode == PlayMode.STANDARD) historyAccess.load(video.id)?.takeUnless { it.completed }?.positionMs ?: 0L else 0L
        lastSavedPosition = resumePositionMs
        playerSnapshot = PlayerSnapshot(positionMs = resumePositionMs, durationMs = video.durationMs ?: 0)
        readyVideoId = video.id
        if (video.sourceId != "demo" && video.durationMs == null) {
            try {
                val inspected = services.inspector.inspect(video, selectedCredentials)
                services.library.updateMetadata(video.id, inspected.durationMs, inspected.metadata.copy(thumbnailPath = null))
                videos = services.library.loadVideos()
                selected = videos.firstOrNull { it.id == video.id } ?: selected
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "この動画の情報を読み取れません。再生または別の動画を選択できます" }
        }
    }

    LaunchedEffect(services, preferencesLoaded, showThumbnails, maintenanceBusy, pendingDeletion) {
        val generator = services.thumbnails ?: return@LaunchedEffect
        if (!preferencesLoaded || !showThumbnails || maintenanceBusy || pendingDeletion != null) return@LaunchedEffect
        thumbnailJob = currentCoroutineContext()[Job]
        delay(3_000)
        while (true) {
            try { services.library.pruneOrphanThumbnails() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Cache maintenance never blocks playback. */ }
            for (video in services.library.loadVideos()) {
                try {
                    val credentials = if (video.uri.startsWith("smb://", true)) services.credentials.load(video.sourceId) else null
                    val path = generator.generate(video, credentials)
                    if (path != null && path != video.metadata.thumbnailPath) {
                        services.library.saveThumbnail(video.id, video.fingerprint, path)
                        videos = services.library.loadVideos()
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* One unavailable file must not stop the queue. */ }
                delay(150)
            }
            delay(60_000)
        }
    }

    val hasLibraryFilters = query.isNotBlank() || selectedGenre != null || selectedSourceId != null ||
        libraryView != LibraryView.ALL || selectedPlaylistId != null
    fun selectView(view: LibraryView, playlistId: String? = null) {
        libraryView = view
        selectedPlaylistId = playlistId
        selectedGenre = null
        libraryOpen = false
    }
    fun clearLibraryFilters() {
        query = ""
        selectedSourceId = null
        selectView(LibraryView.ALL)
    }
    val filtered = remember(searchResults, selectedGenre, selectedSourceId, libraryView, selectedPlaylistId, playlists, playback, dailyPicks) {
        val playlistIds = playlists.firstOrNull { it.id == selectedPlaylistId }?.videoIds?.toSet()
        libraryView.filterVideos(
            if (todayOnly) dailyPicks else searchResults,
            playback, selectedGenre, selectedSourceId, playlistIds,
        )
    }

    LaunchedEffect(playerSnapshot.error, generation) {
        if (playerSnapshot.error == null) return@LaunchedEffect
        val failedId = selected?.id ?: return@LaunchedEffect
        delay(3_000)
        if (selected?.id != failedId || playerSnapshot.error == null) return@LaunchedEffect
        failedInSession = failedInSession + failedId
        val candidates = if (mode == PlayMode.STANDARD) queue else cyclePool
        if (candidates.all { it.id in failedInSession } || !advanceSession()) {
            mode = PlayMode.STANDARD
            cyclePool = emptyList()
            status = "再生できる次の動画がないため、連続再生を停止しました"
        } else {
            status = "再生できない動画を飛ばして次へ進みました"
        }
    }

    val collapsePlayer: () -> Unit = {
        if (fullscreenWindow) onToggleFullscreen?.invoke()
        playerPanelViewModel.dispatch(PlayerPanelIntent.Collapse)
    }
    PlatformPlayerBackHandler(
        enabled = !pictureInPicture && !dialogVisible && expandedPlayer,
        onBack = collapsePlayer,
    )

    if (pictureInPicture) {
        PlatformVideoPlayer(selected?.takeIf { it.id == readyVideoId }, queue, selectedCredentials,
            resumePositionMs, playerCommand, {
                playerSnapshot = it
                if (generation == 0L && it.discoveryMode != PlayMode.STANDARD && it.discoveryToken != null) {
                    mode = it.discoveryMode; cyclePool = it.discoveryPool; queue = it.discoveryPool; generation = it.discoveryToken
                }
                videos.firstOrNull { v -> v.id == it.videoId }?.let { current -> selected = current }
            }, Modifier.fillMaxSize(), restartToken = generation, backendId = playbackBackendId,
            discoveryMode = if (services.playerOwnsProgress) mode else PlayMode.STANDARD, discoveryPool = cyclePool)
        return
    }

    val floatingAspectRatio = playerSnapshot.videoAspectRatio.takeIf { playerSnapshot.videoId == selected?.id }
        ?: selected?.metadataAspectRatio()
        ?: (16f / 9f)
    val playerPanel: @Composable (Modifier) -> Unit = { panelModifier ->
                    SelectedVideoPanel(
                        video = selected?.takeIf { it.id == readyVideoId },
                        credentials = selectedCredentials,
                        resumePositionMs = resumePositionMs,
                        snapshot = playerSnapshot,
                        command = playerCommand,
                        queue = if (mode == PlayMode.STANDARD) queue else listOfNotNull(selected),
                        discoveryMode = if (services.playerOwnsProgress) mode else PlayMode.STANDARD,
                        discoveryPool = cyclePool,
                        isInActivePlaylist = playlists.firstOrNull { it.id == selectedPlaylistId }?.videoIds?.contains(selected?.id) == true,
                        highlights = HighlightPlanner.create(selected?.copy(durationMs = playerSnapshot.durationMs.takeIf { it > 0 } ?: selected?.durationMs) ?: VideoAsset("", "", "", "")),
                        expanded = expandedPlayer,
                        windowExpanded = playerPanelUiState.windowExpanded,
                        fullscreen = fullscreenWindow,
                        minimized = playerCollapsed,
                        floatingAspectRatio = floatingAspectRatio,
                        floatingSize = floatingSize,
                        onPreviousVideo = ::previousVideo,
                        onNextVideo = { advanceSession() },
                        generation = generation,
                        modeLabel = mode.label,
                        panelUiState = playerPanelUiState,
                        onPanelIntent = playerPanelViewModel::dispatch,
                        onToggleWindowExpanded = {
                            if (fullscreenWindow) {
                                onToggleFullscreen?.invoke()
                                if (!playerPanelUiState.windowExpanded) {
                                    playerPanelViewModel.dispatch(PlayerPanelIntent.ToggleWindowExpanded)
                                }
                            } else {
                                playerPanelViewModel.dispatch(PlayerPanelIntent.ToggleWindowExpanded)
                            }
                        },
                        onToggleFullscreen = {
                            onToggleFullscreen?.invoke()
                                ?: playerPanelViewModel.dispatch(PlayerPanelIntent.ToggleWindowExpanded)
                        },
                        onCollapse = collapsePlayer,
                        onDrag = { delta -> playerPanelViewModel.dispatch(PlayerPanelIntent.DragBy(delta.x, delta.y)) },
                        onToggleMinimized = { playerMinimized = !playerMinimized },
                        compact = compactWindow,
                        onToggleCompact = onToggleCompact,
                        backendId = playbackBackendId,
                        onStopShuffle = { mode = PlayMode.STANDARD; cyclePool = emptyList(); queue = listOfNotNull(selected); activeSegment = null },
                        onEditGenres = { genreEditor = it },
                        onCommand = { action -> playerCommand = PlayerCommand(++commandSequence, action) },
                        onSnapshot = { snapshot ->
                            if (!services.playerOwnsProgress &&
                                !snapshot.matchesDesktopSession(selected?.id, readyVideoId, generation)) return@SelectedVideoPanel
                            playerSnapshot = snapshot
                            if (services.playerOwnsProgress && generation == 0L && snapshot.discoveryMode != PlayMode.STANDARD && snapshot.discoveryToken != null) {
                                mode = snapshot.discoveryMode; cyclePool = snapshot.discoveryPool; queue = snapshot.discoveryPool; generation = snapshot.discoveryToken
                            }
                            val current = videos.firstOrNull { it.id == snapshot.videoId } ?: selected
                            if (services.playerOwnsProgress && current != null && current.id != selected?.id) selected = current
                            if (!services.playerOwnsProgress && mode == PlayMode.HIGHLIGHTS && current != null && snapshot.videoId == current.id && snapshot.durationMs > 0 && snapshot.isPlaying) {
                                if (activeSegment == null) {
                                    activeSegment = DiscoveryPlanner.highlight(current, snapshot.durationMs, generation + currentSeed())
                                    activeSegment?.let { playerCommand = PlayerCommand(++commandSequence, PlayerAction.SeekTo(it.startMs)) }
                                } else activeSegment?.let { segment ->
                                    if (snapshot.positionMs >= segment.startMs && snapshot.positionMs < segment.endMs) segmentSeekConfirmed = true
                                    if (segmentSeekConfirmed && snapshot.positionMs >= segment.endMs && lastAutoAdvancedId != current.id) {
                                        lastAutoAdvancedId = current.id
                                        advanceSession()
                                    }
                                }
                            }
                            if (!services.playerOwnsProgress && current != null && snapshot.ended && lastAutoAdvancedId != current.id
                            ) {
                                lastAutoAdvancedId = current.id
                                advanceSession()
                            }
                            val metadataKey = current?.let {
                                "${it.id}:${snapshot.durationMs}:${snapshot.audioTracks.size}:${snapshot.subtitleTracks.size}:${snapshot.thumbnailPath}"
                            }
                            if (current != null && current.sourceId != "demo" && snapshot.durationMs > 0 &&
                                metadataKey != persistedMetadataKey
                            ) {
                                persistedMetadataKey = metadataKey
                                scope.launch {
                                    services.library.updateMetadata(
                                        current.id,
                                        snapshot.durationMs,
                                        current.metadata.copy(
                                            audioTracks = snapshot.audioTracks,
                                            subtitleTracks = snapshot.subtitleTracks,
                                            // Only the cancellable cache job publishes thumbnails.
                                            thumbnailPath = null,
                                        ),
                                    )
                                }
                            }
                            if (historyEnabled && !services.playerOwnsProgress && mode != PlayMode.HIGHLIGHTS && current != null && current.sourceId != "demo" && snapshot.durationMs > 0 &&
                                kotlin.math.abs(snapshot.positionMs - lastSavedPosition) >= 5_000
                            ) {
                                lastSavedPosition = snapshot.positionMs
                                historyAccess.save(
                                    PlaybackProgress(
                                        current.id,
                                        snapshot.positionMs,
                                        snapshot.durationMs,
                                        snapshot.positionMs >= snapshot.durationMs * 0.95,
                                        platformEpochMillis(),
                                    ),
                                )
                            }
                        },
                        onFavorite = { video ->
                            scope.launch {
                                services.library.setFavorite(video.id, !video.favorite)
                                videos = services.library.loadVideos()
                                if (selected?.id == video.id) selected = videos.firstOrNull { it.id == video.id }
                            }
                        },
                        onAddToPlaylist = { video ->
                            scope.launch {
                                val activePlaylist = playlists.firstOrNull { it.id == selectedPlaylistId }
                                val playlist = activePlaylist
                                    ?: playlists.firstOrNull()
                                    ?: services.library.createPlaylist("あとで見る")
                                if (video.id in playlist.videoIds) {
                                    services.library.removeFromPlaylist(playlist.id, video.id)
                                    status = "「${playlist.name}」から外しました"
                                } else {
                                    services.library.addToPlaylist(playlist.id, video.id)
                                    status = "「${playlist.name}」に追加しました"
                                }
                                playlists = services.library.loadPlaylists()
                            }
                        },
                        onHighlights = if (services.highlightAnalyzer == null) null else { video ->
                            analysisVideo = video.copy(durationMs = playerSnapshot.durationMs.takeIf { it > 0 } ?: video.durationMs)
                        },
                        modifier = panelModifier,
                    )
    }

    val menuListState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    var menuSearchFocused by remember { mutableStateOf(false) }
    LaunchedEffect(libraryOpen, expandedPlayer) {
        if (!libraryOpen || expandedPlayer) {
            if (menuSearchFocused) focusManager.clearFocus()
        }
    }
    val engineOptions: @Composable () -> Unit = {
        playbackBackendOptions.forEach { option ->
            MenuOption(
                "${option.label} — ${option.detail}",
                selected = playbackBackendId == option.id,
                enabled = option.available,
            ) {
                if (platformSelectPlaybackBackend(option.id)) {
                    playbackBackendId = option.id
                    generation++
                    playerSnapshot = PlayerSnapshot(videoId = selected?.id)
                    status = "再生エンジンを${option.label}へ切り替えました"
                    libraryOpen = false
                }
            }
        }
        if (playbackBackendOptions.firstOrNull { it.id == "mpv" }?.available == false) {
            MenuOption("mpv.exeを選択") {
                if (platformConfigureMpvRuntime()) {
                    playbackBackendOptions = platformPlaybackBackendOptions()
                    if (platformSelectPlaybackBackend("mpv")) {
                        playbackBackendId = "mpv"
                        generation++
                        status = "mpvを登録して再生エンジンへ設定しました"
                        libraryOpen = false
                    }
                } else status = "mpv.exeは変更されませんでした"
            }
        }
    }
    val sourceOptions: @Composable (Boolean) -> Unit = { manage ->
        if (sources.isEmpty()) {
            Text("登録済みの接続先はありません", color = Muted,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        }
        if (!manage && selectedSourceId != null) {
            MenuOption("接続先の絞り込みを解除") { selectedSourceId = null; libraryOpen = false }
        }
        sources.forEach { source ->
            val share = source.share
            val registered = videos.count { it.sourceId == share.uri }
            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text("${share.host} / ${share.shareName}" +
                    share.folder.takeIf { it.isNotBlank() }?.let { " / $it" }.orEmpty(),
                    color = SoftWhite, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp))
                Text("${registered}本 · " + when {
                    source.lastError != null -> "最終スキャンでエラー"
                    source.lastSuccessMs != null -> "接続成功歴あり"
                    else -> "接続成功歴なし"
                } + if (!autoScan) " · 全体の自動更新は停止中" else "",
                    color = Muted, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 12.dp))
                source.lastError?.let { error ->
                    Text(error, color = Muted, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 12.dp))
                }
                if (!manage) {
                    MenuOption("この接続の動画を表示（${registered}本）",
                        selected = selectedSourceId == share.uri) {
                        selectedSourceId = share.uri
                        libraryOpen = false
                    }
                }
                if (manage || !desktopLibrary) {
                    MenuOption(if (source.autoScan) "この接続の自動更新：オン" else "この接続の自動更新：オフ",
                        selected = source.autoScan, enabled = !maintenanceBusy) {
                        maintenanceBusy = true
                        scope.launch {
                            try {
                                val changed = services.library.setSourceAutoScan(share.uri, !source.autoScan)
                                sources = services.library.loadSources()
                                status = if (changed) "接続先の自動更新設定を保存しました"
                                    else "接続先が見つかりませんでした"
                            } catch (cancelled: CancellationException) { throw cancelled
                            } catch (_: Exception) {
                                status = "接続先の自動更新設定を保存できませんでした"
                            } finally { maintenanceBusy = false }
                        }
                    }
                    MenuOption("接続を編集", enabled = !maintenanceBusy && !isScanning) {
                        editingSource = source; connectionError = null; showConnection = true
                    }
                    if (services.sourceGenreClassifier != null && registered > 0) {
                        MenuOption("未分類動画を映像から判定", enabled = !maintenanceBusy && !isScanning) {
                            genreBatchSource = source
                        }
                    }
                    MenuOption("この接続の登録を削除", enabled = !maintenanceBusy && !isScanning) {
                        removingSource = source
                    }
                }
            }
        }
    }
    val managementOptions: @Composable (SettingsPage?) -> Unit = { page ->
        if (page == null || page == SettingsPage.LIBRARY) {
            MenuOption("SMB共有を追加", enabled = !maintenanceBusy && !isScanning) { editingSource = null; connectionError = null; showConnection = true }
        }
        if (page == null || page == SettingsPage.HISTORY) {
            MenuOption(if (historyEnabled) "履歴の保存：オン" else "履歴の保存：オフ", selected = historyEnabled, enabled = !maintenanceBusy) {
                val enabled = !historyEnabled
                maintenanceBusy = true
                scope.launch {
                    try { services.library.setPreference("history", enabled); historyEnabled = enabled }
                    catch (_: Exception) { status = "設定を保存できませんでした" }
                    finally { maintenanceBusy = false }
                }
            }
        }
        if (page == null || page == SettingsPage.PLAYBACK) {
            MenuOption(if (resumeEnabled) "続きから再生：オン" else "続きから再生：オフ", selected = resumeEnabled, enabled = !maintenanceBusy) {
                val enabled = !resumeEnabled
                maintenanceBusy = true
                scope.launch {
                    try { services.library.setPreference("resume", enabled); resumeEnabled = enabled }
                    catch (_: Exception) { status = "設定を保存できませんでした" }
                    finally { maintenanceBusy = false }
                }
            }
        }
        if (page == null || page == SettingsPage.THUMBNAILS) {
            MenuOption(if (showThumbnails) "サムネイル表示：オン" else "サムネイル表示：オフ", selected = showThumbnails, enabled = !maintenanceBusy) {
                val enabled = !showThumbnails
                maintenanceBusy = true
                scope.launch {
                    try {
                        if (!enabled) thumbnailJob?.cancelAndJoin()
                        services.library.setPreference("thumbnails", enabled); showThumbnails = enabled
                    }
                    catch (_: Exception) { status = "設定を保存できませんでした" }
                    finally { maintenanceBusy = false }
                }
            }
            if (services.thumbnails != null) {
                MenuOption("サムネイルの容量", enabled = !maintenanceBusy) { showThumbnailSettings = true }
            }
            MenuOption("サムネイルキャッシュを削除", enabled = !maintenanceBusy) { pendingDeletion = "thumbnails" }
        }
        if (page == null || page == SettingsPage.VIDEO) {
            if (services.highlightAnalyzer != null) {
                MenuOption("選択動画のハイライトを解析", enabled = selected?.sourceId != "demo" && selected != null &&
                    (playerSnapshot.durationMs > 0 || (selected?.durationMs ?: 0) > 0)) {
                    analysisVideo = selected?.copy(durationMs = playerSnapshot.durationMs.takeIf { it > 0 } ?: selected?.durationMs)
                }
            }
        }
        if (page == null || page == SettingsPage.HISTORY) {
            MenuOption("履歴を削除して記録を停止", enabled = !maintenanceBusy) { pendingDeletion = "history" }
        }
        if (page == null || page == SettingsPage.LIBRARY) {
            MenuOption(if (autoScan) "自動更新：オン" else "自動更新：オフ", selected = autoScan) {
                val enabled = !autoScan
                scope.launch {
                    try {
                        services.library.setAutoScan(enabled)
                        autoScan = enabled
                        status = if (enabled) "自動差分スキャンを有効にしました（個別停止した接続は除外）" else "自動差分スキャンを停止しました（実行中の処理は完了後に停止）"
                    } catch (_: Exception) {
                        status = "自動更新設定を保存できませんでした"
                    }
                }
            }
        }
        if (page == SettingsPage.VIDEO) {
            MenuOption("選択動画のジャンルを編集", enabled = selected != null && selected?.sourceId != "demo") {
                genreEditor = selected
            }
            if (services.sourceGenreClassifier != null) {
                sources.forEach { source ->
                    MenuOption("未分類動画を判定 · ${source.share.host} / ${source.share.shareName}",
                        enabled = !maintenanceBusy && !isScanning && videos.any { it.sourceId == source.share.uri }) {
                        genreBatchSource = source
                    }
                }
            }
        }
        shareWarning?.let { Text(it, color = Muted) }
        Text(status, color = Muted, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
    }
    if (showSettings && !dialogVisible) {
        LibrarySettings(settingsPage, { settingsPage = it }, { showSettings = false }) {
            if (settingsPage == SettingsPage.PLAYBACK) engineOptions()
            if (settingsPage == SettingsPage.LIBRARY) sourceOptions(true)
            managementOptions(settingsPage)
        }
    }

    fun showLibrary() {
        if (compactWindow) onToggleCompact?.invoke()
        if (playerPanelUiState.windowExpanded) playerPanelViewModel.dispatch(PlayerPanelIntent.Collapse)
    }
    val messages = remember { androidx.compose.material3.SnackbarHostState() }
    fun refreshSource(sourceId: String?) {
        if (isScanning || maintenanceBusy) return
        if (sourceId == null) {
            editingSource = null
            connectionError = null
            showConnection = true
            return
        }
        isScanning = true
        scanningJob = scope.launch {
            val message = try {
                val report = services.scanner.refresh(sourceId)
                videos = services.library.loadVideos()
                "更新完了 · 追加${report.added}本、更新${report.updated}本、未検出${report.removed}本"
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (error: Exception) {
                (error as? jp.local.smbvideo.smb.SmbAccessException)?.message ?: "更新できませんでした。接続先を確認してください"
            } finally {
                isScanning = false
                scanningJob = null
            }
            status = message
            messages.currentSnackbarData?.dismiss()
            scope.launch { messages.showSnackbar(message) }
            // Refresh connection status immediately, including failed scans.
            try { sources = services.library.loadSources() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* The next periodic refresh will retry. */ }
        }
    }
    val latestPanel by rememberUpdatedState(playerPanel)

    Scaffold(
        contentWindowInsets = if (fullscreenWindow) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        modifier = Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || event.key != Key.Escape) return@onPreviewKeyEvent false
            when {
                !expandedPlayer && libraryOpen -> { libraryOpen = false; true }
                fullscreenWindow -> { onToggleFullscreen?.invoke(); true }
                playerPanelUiState.windowExpanded -> {
                    playerPanelViewModel.dispatch(PlayerPanelIntent.ToggleWindowExpanded)
                    true
                }
                else -> false
            }
        },
        snackbarHost = { androidx.compose.material3.SnackbarHost(messages) },
        topBar = {
            if (desktopLibrary && !fullscreenWindow) {
                PlatformLibraryBar(LibraryBarActions(
                    query = query, search = { query = it }, showLibrary = { showLibrary(); libraryOpen = false },
                    menuOpen = libraryOpen && !expandedPlayer,
                    toggleMenu = { showLibrary(); libraryOpen = !libraryOpen || expandedPlayer },
                    settings = { libraryOpen = false; showSettings = true },
                    sources = sources, selectedSource = selectedSourceId, scanning = isScanning,
                    busy = maintenanceBusy || !preferencesLoaded || !sourcesLoaded, refresh = ::refreshSource,
                    compact = compactWindow, toggleCompact = onToggleCompact, fullscreen = onToggleFullscreen,
                ))
            }
        },
        containerColor = Midnight,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val menuReveal by animateFloatAsState(if (libraryOpen && !expandedPlayer) 1f else 0f, label = "menuReveal")

            val chooseVideo: (VideoAsset) -> Unit = { video ->
                navigation.clear()
                mode = PlayMode.STANDARD
                cyclePool = emptyList()
                failedInSession = emptySet()
                selected = video
                playerMinimized = false
                queue = filtered
                generation++
            }
            val browsePanel: @Composable (Modifier) -> Unit = { browseModifier ->
                if (filtered.isEmpty()) {
                    if (hasLibraryFilters && videos.isNotEmpty()) {
                        Column(browseModifier.padding(top = if (desktopLibrary) 12.dp else 52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("条件に一致する動画がありません", color = Muted)
                            TextButton(onClick = ::clearLibraryFilters) { Text("絞り込みをすべて解除") }
                        }
                    } else {
                        Box(browseModifier.padding(top = 20.dp)) {
                            EmptyLibrary(onConnect = { showConnection = true })
                        }
                    }
                } else {
                    val grid = rememberLazyGridState()
                    // A new filter should show its first match. Keep the scroll position
                    // when only thumbnail data, scan results or playback progress change.
                    LaunchedEffect(grid, query, selectedGenre, selectedSourceId, libraryView, selectedPlaylistId) {
                        grid.scrollToItem(0)
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(190.dp),
                        state = grid,
                        modifier = browseModifier.clipToBounds(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = if (desktopLibrary) 12.dp else 52.dp, bottom = 360.dp),
                    ) {
                        gridItems(filtered, key = { "tile:${it.id}" }) { video ->
                            VideoTile(
                                video = video,
                                progress = playback[video.id],
                                selected = selected?.id == video.id,
                                showThumbnails = showThumbnails,
                                onClick = { chooseVideo(video) },
                            )
                        }
                    }
                }
            }
            val menuPanel: @Composable (Modifier) -> Unit = { menuModifier ->
                Surface(
                    color = Panel,
                    shadowElevation = 14.dp,
                    shape = RoundedCornerShape(topEnd = 20.dp, bottomEnd = 20.dp),
                    modifier = menuModifier.clipToBounds(),
                ) {
                    LazyColumn(
                        Modifier.fillMaxSize().padding(start = 16.dp, top = if (desktopLibrary) 12.dp else 52.dp, end = 16.dp, bottom = 16.dp),
                        state = menuListState,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "menu-title") {
                            if (desktopLibrary) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text("メニュー", Modifier.weight(1f), fontSize = 23.sp, fontWeight = FontWeight.Bold)
                                    TextButton(onClick = { showLibraryListTotals = true }) { Text("一覧の集計") }
                                }
                            } else {
                                Text("メニュー", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (!desktopLibrary) item(key = "menu-search") {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                label = { Text("タイトル・フォルダを検索") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                                    .onFocusChanged { menuSearchFocused = it.isFocused },
                                trailingIcon = if (query.isEmpty()) null else ({
                                    TextButton(onClick = { query = "" }) { Text("消去") }
                                }),
                            )
                        }
                        item(key = "view-section") {
                            AccordionMenuSection(
                                desktop = desktopLibrary,
                                title = "表示",
                                expanded = LibraryMenuSection.VIEW in menuUiState.expandedSections,
                                onToggle = { menuViewModel.dispatch(LibraryMenuIntent.ToggleSection(LibraryMenuSection.VIEW)) },
                            ) {
                                MenuOption("すべて", !hasLibraryFilters, onClick = ::clearLibraryFilters)
                                MenuOption("お気に入り", libraryView == LibraryView.FAVORITES) {
                                    selectView(LibraryView.FAVORITES)
                                }
                                MenuOption("視聴履歴", libraryView == LibraryView.HISTORY) {
                                    selectView(LibraryView.HISTORY)
                                }
                                MenuOption("未視聴", libraryView == LibraryView.UNWATCHED) {
                                    selectView(LibraryView.UNWATCHED)
                                }
                                MenuOption("今日のおすすめ", todayOnly) {
                                    selectView(LibraryView.TODAY)
                                }
                            }
                        }
                        item(key = "playlist-section") {
                            AccordionMenuSection(
                                desktop = desktopLibrary,
                                title = "プレイリスト",
                                expanded = LibraryMenuSection.PLAYLISTS in menuUiState.expandedSections,
                                onToggle = { menuViewModel.dispatch(LibraryMenuIntent.ToggleSection(LibraryMenuSection.PLAYLISTS)) },
                            ) {
                                playlists.forEach { playlist ->
                                    MenuOption(playlist.name, selectedPlaylistId == playlist.id) {
                                        selectView(LibraryView.ALL, playlist.id)
                                    }
                                }
                                MenuOption("新しいリストを作成") { showPlaylistDialog = true }
                            }
                        }
                        item(key = "genre-section") {
                            AccordionMenuSection(
                                desktop = desktopLibrary,
                                title = "ジャンル",
                                expanded = LibraryMenuSection.GENRES in menuUiState.expandedSections,
                                onToggle = { menuViewModel.dispatch(LibraryMenuIntent.ToggleSection(LibraryMenuSection.GENRES)) },
                            ) {
                                MenuOption("すべてのジャンル", selectedGenre == null) { selectedGenre = null; libraryOpen = false }
                                MediaGenre.entries.forEach { genre ->
                                    MenuOption(genre.displayName, selectedGenre == genre) {
                                        selectedGenre = genre
                                        if (todayOnly) libraryView = LibraryView.ALL
                                        libraryOpen = false
                                    }
                                }
                            }
                        }
                        item(key = "play-section") {
                            AccordionMenuSection(
                                desktop = desktopLibrary,
                                title = "連続再生",
                                expanded = LibraryMenuSection.PLAYBACK in menuUiState.expandedSections,
                                onToggle = { menuViewModel.dispatch(LibraryMenuIntent.ToggleSection(LibraryMenuSection.PLAYBACK)) },
                            ) {
                                MenuOption("連続シャッフル", enabled = filtered.isNotEmpty()) {
                                    startSession(filtered, PlayMode.SHUFFLE); playerMinimized = false; libraryOpen = false
                                }
                                MenuOption("ハイライトのみ連続", enabled = filtered.isNotEmpty()) {
                                    startSession(filtered, PlayMode.HIGHLIGHTS); playerMinimized = false; libraryOpen = false
                                }
                            }
                        }
                        if (!desktopLibrary) item(key = "player-section") {
                            AccordionMenuSection(
                                desktop = desktopLibrary,
                                title = "再生エンジン",
                                expanded = LibraryMenuSection.PLAYER in menuUiState.expandedSections,
                                onToggle = { menuViewModel.dispatch(LibraryMenuIntent.ToggleSection(LibraryMenuSection.PLAYER)) },
                            ) {
                                engineOptions()
                            }
                        }
                        item(key = "sources-section") {
                            AccordionMenuSection(
                                desktop = desktopLibrary,
                                title = "接続先（${sources.size}）",
                                expanded = LibraryMenuSection.SOURCES in menuUiState.expandedSections,
                                onToggle = { menuViewModel.dispatch(LibraryMenuIntent.ToggleSection(LibraryMenuSection.SOURCES)) },
                            ) {
                                sourceOptions(false)
                            }
                        }
                        if (!desktopLibrary) item(key = "manage-section") {
                            AccordionMenuSection(
                                desktop = desktopLibrary,
                                title = "設定・管理",
                                expanded = LibraryMenuSection.MANAGEMENT in menuUiState.expandedSections,
                                onToggle = { menuViewModel.dispatch(LibraryMenuIntent.ToggleSection(LibraryMenuSection.MANAGEMENT)) },
                            ) {
                                managementOptions(null)
                            }
                        }
                    }
                }
            }

            // Keep the native video surface under one parent while switching between
            // in-app PiP, compact-window and fullscreen layouts.
            Layout(
                modifier = Modifier.fillMaxSize().padding(if (expandedPlayer) 0.dp else 16.dp),
                content = {
                    browsePanel(Modifier.fillMaxSize())
                    menuPanel(Modifier.fillMaxSize())
                    latestPanel(Modifier.fillMaxSize())
                },
            ) { children, constraints ->
                val width = constraints.maxWidth
                val height = constraints.maxHeight
                val margin = 12.dp.roundToPx()
                val menuOpenWidth = 350.dp.roundToPx().coerceAtMost((width * .82f).roundToInt())
                // Keep hidden lazy layouts measured with valid bounds. Measuring a
                // LazyVerticalGrid at 0x0 while a SwingPanel is being resized can
                // cancel Desktop Compose rendering and leave the window white.
                val menuWidth = menuOpenWidth
                val preferredPlayerWidth = when {
                    expandedPlayer -> width
                    playerCollapsed -> 58.dp.roundToPx()
                    width < 720.dp.roundToPx() -> (width * .85f).roundToInt()
                    else -> (width * .47f).roundToInt().coerceIn(430.dp.roundToPx(), 650.dp.roundToPx()).coerceAtMost(width)
                }
                val overlay = platformNativePlaybackOverlay() && playerSnapshot.error == null
                val playerPadding = if (overlay) 0 else 8.dp.roundToPx() * 2
                val footerHeight = if (overlay) 0 else if (playerSnapshot.error == null) 54.dp.roundToPx() else 62.dp.roundToPx()
                val verticalChrome = playerPadding + footerHeight
                val playerWidth = if (expandedPlayer || playerCollapsed) {
                    preferredPlayerWidth.coerceAtMost(width)
                } else {
                    // Reserve room to move a portrait mini-player even in a landscape window.
                    val floatingHeightLimit = (height * .70f).roundToInt()
                    val fittingVideoWidth = (floatingHeightLimit - verticalChrome).coerceAtLeast(1).toDouble() * floatingAspectRatio
                    val maximumWidth = (fittingVideoWidth + playerPadding).coerceAtMost(width.toDouble()).roundToInt()
                    val automatic = preferredPlayerWidth.coerceAtMost(maximumWidth)
                    if (overlay) floatingSize.measure(automatic, width, height, floatingAspectRatio, 300.dp.roundToPx())
                    else automatic
                }
                val playerHeight = when {
                    expandedPlayer -> height
                    playerCollapsed -> 58.dp.roundToPx().coerceAtMost(height)
                    else -> (((playerWidth - playerPadding).coerceAtLeast(0).toDouble() / floatingAspectRatio) + verticalChrome)
                        .coerceAtMost(height.toDouble()).roundToInt()
                }
                val browseStart = if (desktopLibrary && width >= 840.dp.roundToPx()) {
                    ((menuOpenWidth + margin) * menuReveal).roundToInt()
                } else 0
                val browse = children[0].measure(Constraints.fixed(width - browseStart, height))
                val menu = children[1].measure(Constraints.fixed(menuWidth, height))
                val player = children[2].measure(Constraints.fixed(playerWidth, playerHeight))
                layout(width, height) {
                    if (!expandedPlayer) browse.placeRelative(browseStart, 0)
                    if (!expandedPlayer && menuReveal > 0f) {
                        menu.placeRelative((-(menuOpenWidth * (1f - menuReveal))).roundToInt(), 0)
                    }
                    val x = if (expandedPlayer) 0 else (width - playerWidth - margin +
                        playerPanelUiState.dragOffsetX.roundToInt()).coerceIn(0, (width - playerWidth).coerceAtLeast(0))
                    val y = if (expandedPlayer) 0 else (height - playerHeight - margin +
                        playerPanelUiState.dragOffsetY.roundToInt()).coerceIn(0, (height - playerHeight).coerceAtLeast(0))
                    if (overlay && !expandedPlayer && !playerCollapsed) {
                        floatingSize.placed(androidx.compose.ui.unit.IntRect(x, y, x + playerWidth, y + playerHeight), width, height, margin)
                    }
                    player.placeRelative(x, y)
                }
            }
            if (!expandedPlayer && !desktopLibrary) {
                Surface(
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 12.dp),
                    color = Panel.copy(alpha = .96f),
                    contentColor = SoftWhite,
                    shape = RoundedCornerShape(8.dp),
                    shadowElevation = 5.dp,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { libraryOpen = !libraryOpen },
                            modifier = Modifier.size(48.dp)
                                .semantics { contentDescription = "ライブラリメニュー" },
                        ) { HamburgerGlyph() }
                        // Keep the action above the floating player in short windows.
                        if (libraryOpen) {
                            TextButton(onClick = { showLibraryListTotals = true }) { Text("一覧の集計") }
                        }
                    }
                }
            }
        }
    }

    if (showLibraryListTotals) {
        LibraryListTotalsDialog(filtered, onDismiss = { showLibraryListTotals = false })
    }
    analysisVideo?.let { video ->
        jp.local.smbvideo.presentation.menu.HighlightAnalysisDialog(services, video,
            onDismiss = { analysisVideo = null },
            onSaved = {
                scope.launch {
                    videos = services.library.loadVideos()
                    selected = videos.firstOrNull { it.id == selected?.id } ?: selected
                    val saved = videos.firstOrNull { it.id == video.id }
                    if (saved != null) cyclePool = cyclePool.map { existing ->
                        if (existing.id == saved.id && existing.fingerprint == saved.fingerprint)
                            existing.copy(analyzedHighlights = saved.analyzedHighlights)
                        else existing
                    }
                    analysisVideo = null
                    status = "映像解析のハイライト候補を保存しました"
                }
            })
    }
    genreEditor?.let { video ->
        var analyzeGenre by remember(video.id) { mutableStateOf(false) }
        var applyToFolder by remember(video.id) { mutableStateOf(false) }
        var savingGenre by remember(video.id) { mutableStateOf(false) }
        var genreError by remember(video.id) { mutableStateOf<String?>(null) }
        fun updateGenre(genres: Set<MediaGenre>?) {
            savingGenre = true
            scope.launch {
                try {
                    if (applyToFolder) {
                        services.library.setFolderGenres(video.id, genres)
                        if (genres != null) services.library.setGenres(video.id, null)
                    } else services.library.setGenres(video.id, genres)
                    videos = services.library.loadVideos()
                    selected = videos.firstOrNull { it.id == selected?.id }
                    genreEditor = null
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { genreError = "ジャンルを保存できませんでした" }
                finally { savingGenre = false }
            }
        }
        if (analyzeGenre) jp.local.smbvideo.presentation.menu.VideoGenreAnalysisDialog(
            services, video, onDismiss = { analyzeGenre = false },
            onApply = { genre -> analyzeGenre = false; updateGenre(setOf(genre)) }
        ) else AlertDialog(onDismissRequest = { genreEditor = null }, title = { Text("内容ジャンルを選択") },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    Text("手動の分類は再スキャン後も保持します。フォルダに設定すると、配下の動画や後から追加した動画にも適用します。個別に設定した分類が優先されます。", color = Muted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(applyToFolder, { applyToFolder = it }, enabled = !savingGenre)
                        Text("同じフォルダ以下にも適用")
                    }
                    if (applyToFolder) Text(jp.local.smbvideo.domain.GenreClassifier.folder(video.path).ifEmpty { "接続先のルート" },
                        color = Muted, style = MaterialTheme.typography.bodySmall)
                    genreError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (services.videoGenreAnalyzer != null && video.sourceId != "demo") {
                        TextButton(enabled = !savingGenre && !applyToFolder, onClick = { analyzeGenre = true }) {
                            Text("映像から候補を調べる")
                        }
                    }
                    MediaGenre.entries.forEach { genre ->
                        TextButton(enabled = !savingGenre, onClick = { updateGenre(setOf(genre)) }) { Text(genre.displayName) }
                    }
                }
            },
            confirmButton = { TextButton(enabled = !savingGenre, onClick = { updateGenre(null) }) {
                Text(if (applyToFolder) "フォルダの分類を解除" else "個別の分類を解除")
            } },
            dismissButton = { TextButton(enabled = !savingGenre, onClick = { genreEditor = null }) { Text("閉じる") } })
    }
    pendingDeletion?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!maintenanceBusy) pendingDeletion = null },
            title = { Text(if (target == "history") "視聴履歴を削除しますか？" else "サムネイルを削除しますか？") },
            text = { Text(if (target == "history")
                "視聴履歴と再開位置をすべて削除し、履歴の記録をオフにします。記録は設定で再びオンにできます。動画・お気に入り・リストは残ります。元には戻せません。"
                else "サムネイルキャッシュを削除し、サムネイル表示をオフにします。表示をオンに戻すと、設定した容量上限まで順次再生成します。動画本体は削除しません。") },
            confirmButton = { TextButton(enabled = !maintenanceBusy, onClick = {
                maintenanceBusy = true
                scope.launch {
                    try {
                        if (target == "history") {
                            historyAccess.clearHistoryAndDisableRecording()
                            historyEnabled = false
                            videos = services.library.loadVideos()
                            status = "履歴を削除し、記録を停止しました"
                        } else {
                            thumbnailJob?.cancelAndJoin()
                            services.library.setPreference("thumbnails", false)
                            showThumbnails = false
                            val removed = services.library.clearThumbnailCache()
                            videos = services.library.loadVideos()
                            selected = videos.firstOrNull { it.id == selected?.id } ?: selected
                            status = "サムネイルキャッシュを削除しました（${removed}件）"
                        }
                        pendingDeletion = null
                    } catch (_: Exception) { status = "削除を完了できませんでした。再試行してください" }
                    finally { maintenanceBusy = false }
                }
            }) { Text(if (maintenanceBusy) "処理中…" else "削除") } },
            dismissButton = { TextButton(enabled = !maintenanceBusy, onClick = { pendingDeletion = null }) { Text("キャンセル") } },
        )
    }
    if (showThumbnailSettings) {
        jp.local.smbvideo.presentation.menu.ThumbnailCacheSettingsDialog(services.library,
            onDismiss = { showThumbnailSettings = false },
            onSaved = { showThumbnailSettings = false; status = "サムネイルの容量上限を保存しました" })
    }
    genreBatchSource?.let { source ->
        jp.local.smbvideo.presentation.menu.SourceGenreClassificationDialog(
            services, source,
            onDismiss = { genreBatchSource = null },
            onChanged = {
                scope.launch {
                    videos = services.library.loadVideos()
                    selected = videos.firstOrNull { it.id == selected?.id } ?: selected
                }
            },
        )
    }
    removingSource?.let { source ->
        AlertDialog(
            onDismissRequest = { if (!maintenanceBusy) removingSource = null },
            title = { Text("この接続の登録を削除しますか？") },
            text = { Text("${source.share.host} / ${source.share.shareName} / ${source.share.folder}\n\nこの接続の登録動画、履歴、リスト内の項目、認証情報をアプリから削除します。NAS上の動画本体は残ります。元には戻せません。") },
            confirmButton = { TextButton(enabled = !maintenanceBusy, onClick = {
                maintenanceBusy = true
                scope.launch {
                    try {
                        val removed = services.scanner.forgetSource(source.share.uri)
                        if (selected?.sourceId == source.share.uri) {
                            selected = null; mode = PlayMode.STANDARD; cyclePool = emptyList(); activeSegment = null
                        }
                        queue = queue.filterNot { it.sourceId == source.share.uri }
                        if (selectedSourceId == source.share.uri) selectedSourceId = null
                        videos = services.library.loadVideos()
                        sources = services.library.loadSources()
                        playlists = services.library.loadPlaylists()
                        status = "接続の登録を削除しました（${removed}本）"
                        removingSource = null
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) {
                        sources = services.library.loadSources()
                        status = "接続の整理を完了できませんでした。再試行してください"
                    } finally { maintenanceBusy = false }
                }
            }) { Text(if (maintenanceBusy) "処理中…" else "登録を削除") } },
            dismissButton = { TextButton(enabled = !maintenanceBusy, onClick = { removingSource = null }) { Text("キャンセル") } },
        )
    }
    if (showConnection) {
        SmbConnectionDialog(
            initialSource = editingSource,
            scanning = isScanning,
            progress = scanProgress,
            errorMessage = connectionError,
            onDismiss = {
                if (isScanning) scanningJob?.cancel() else { showConnection = false; editingSource = null }
            },
            onConnect = { share, credentials ->
                connectionError = null
                isScanning = true
                status = "${share.host} をスキャン中…"
                scanningJob = scope.launch {
                    try {
                        val storedSource = editingSource
                        val resolvedCredentials = credentials ?: storedSource?.let { services.credentials.load(it.share.uri) }
                            ?: throw jp.local.smbvideo.smb.SmbAccessException(jp.local.smbvideo.smb.SmbErrorCode.AUTHENTICATION,
                                "保存済みの認証情報がありません。ユーザー名とパスワードを入力してください")
                        val progressCallback: (ScanProgress) -> Unit = { progress ->
                            scope.launch {
                                scanProgress = progress
                                status = "${progress.foldersVisited}フォルダ / ${progress.videosFound}本"
                            }
                        }
                        val report = if (storedSource == null) services.scanner.scan(share, resolvedCredentials, progressCallback)
                            else services.scanner.editSource(storedSource.share.uri, share, resolvedCredentials, progressCallback)
                        videos = services.library.loadVideos()
                        queue = videos
                        selected = videos.firstOrNull { it.sourceId == share.uri }
                        status = "${report.total}本（追加${report.added}・更新${report.updated}・未検出${report.removed}）"
                        showConnection = false
                        editingSource = null
                        sources = services.library.loadSources()
                    } catch (cancelled: CancellationException) {
                        status = "スキャンをキャンセルしました"
                        throw cancelled
                    } catch (error: Exception) {
                        status = (error as? jp.local.smbvideo.smb.SmbAccessException)?.message ?: "接続またはライブラリの更新に失敗しました"
                        connectionError = status
                    } finally {
                        isScanning = false
                        scanProgress = null
                    }
                }
            },
        )
    }
    if (showPlaylistDialog) {
        CreatePlaylistDialog(
            onDismiss = { showPlaylistDialog = false },
            onCreate = { name ->
                scope.launch {
                    val playlist = services.library.createPlaylist(name)
                    playlists = services.library.loadPlaylists()
                    selectView(LibraryView.ALL, playlist.id)
                    showPlaylistDialog = false
                    status = "プレイリスト「${playlist.name}」を作成しました"
                }
            },
        )
    }
}

@Composable
private fun VideoTile(
    video: VideoAsset,
    progress: PlaybackProgress?,
    selected: Boolean,
    showThumbnails: Boolean = true,
    onClick: () -> Unit,
) {
    var hovered by remember { mutableStateOf(false) }
    val thumbnail by produceState<androidx.compose.ui.graphics.ImageBitmap?>(
        initialValue = null,
        key1 = video.metadata.thumbnailPath,
        key2 = showThumbnails,
    ) {
        value = if (showThumbnails) video.metadata.thumbnailPath?.let { platformLoadThumbnail(it) } else null
    }
    val containerColor by animateColorAsState(
        if (selected) PanelRaised else if (hovered) Color(0xFF142139) else Panel,
        label = "videoRowColor",
    )
    val scale by animateFloatAsState(if (hovered) 1.012f else 1f, label = "videoRowScale")
    Card(
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .platformHover { hovered = it }
            .clickable(onClick = onClick),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                val bitmap = thumbnail
                if (bitmap != null) {
                    val name = video.metadata.thumbnailPath?.substringAfterLast('/')?.substringAfterLast('\\')
                    // Android frame extraction already applies the display transform to the JPEG.
                    val androidJpeg = name != null && name.endsWith(".jpg") &&
                        (name.startsWith("android-") || name.startsWith("thumb_"))
                    val originalRatio = if (androidJpeg) videoAspectRatio(bitmap.width, bitmap.height)
                        else video.metadataAspectRatio()
                    Image(
                        bitmap = bitmap,
                        contentDescription = "${video.title} のサムネイル",
                        contentScale = if (androidJpeg || originalRatio == null) ContentScale.Fit else ContentScale.FillBounds,
                        modifier = when {
                            originalRatio == null -> Modifier.fillMaxSize()
                            originalRatio >= 16f / 9f -> Modifier.fillMaxWidth().aspectRatio(originalRatio)
                            else -> Modifier.fillMaxHeight().aspectRatio(originalRatio)
                        },
                    )
                } else {
                    Text("▶", color = Cyan, fontSize = 28.sp)
                }
                Surface(
                    color = Color.Black.copy(alpha = .55f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(7.dp),
                ) {
                    Text(video.durationMs?.let(::formatClock) ?: "--:--", color = Color.White, style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                }
                val watchedFraction = when {
                    progress != null && progress.durationMs > 0 -> progress.positionMs.toFloat() / progress.durationMs
                    video.sourceId == "demo" -> video.watchedFraction
                    else -> 0f
                }
                if (watchedFraction > 0f) {
                    Box(
                        Modifier.align(Alignment.BottomStart).fillMaxWidth(watchedFraction.coerceIn(0f, 1f))
                            .height(4.dp).background(Cyan),
                    )
                }
            }
            Text(
                video.title,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
    }
}

private fun VideoAsset.metadataAspectRatio(): Float? {
    val thumbnailName = metadata.thumbnailPath?.substringAfterLast('/')?.substringAfterLast('\\')
    // mpv thumbnail sizes include their canvas, so they do not describe the video.
    return if (thumbnailName?.startsWith("mpv-") == true) null else videoAspectRatio(metadata.width, metadata.height)
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun SelectedVideoPanel(
    video: VideoAsset?,
    credentials: SmbCredentials?,
    resumePositionMs: Long,
    snapshot: PlayerSnapshot,
    command: PlayerCommand?,
    queue: List<VideoAsset>,
    discoveryMode: PlayMode,
    discoveryPool: List<VideoAsset>,
    isInActivePlaylist: Boolean,
    highlights: List<HighlightSegment>,
    onCommand: (PlayerAction) -> Unit,
    onSnapshot: (PlayerSnapshot) -> Unit,
    onFavorite: (VideoAsset) -> Unit,
    onAddToPlaylist: (VideoAsset) -> Unit,
    onHighlights: ((VideoAsset) -> Unit)?,
    expanded: Boolean,
    windowExpanded: Boolean,
    fullscreen: Boolean,
    minimized: Boolean,
    floatingAspectRatio: Float,
    floatingSize: FloatingPlayerSize,
    onPreviousVideo: () -> Unit,
    onNextVideo: () -> Unit,
    generation: Long,
    modeLabel: String,
    panelUiState: PlayerPanelUiState,
    onPanelIntent: (PlayerPanelIntent) -> Unit,
    onToggleWindowExpanded: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onCollapse: () -> Unit,
    onDrag: (Offset) -> Unit,
    onToggleMinimized: () -> Unit,
    onStopShuffle: () -> Unit,
    onEditGenres: (VideoAsset) -> Unit,
    compact: Boolean,
    onToggleCompact: (() -> Unit)?,
    backendId: String,
    modifier: Modifier = Modifier,
) {
    val nativeFloating = platformNativePlaybackOverlay() && !expanded && !minimized && snapshot.error == null
    val actions = video?.takeIf { nativeFloating }?.let { item ->
        FloatingActions(item.title, item.favorite, { onFavorite(item) }, floatingSize,
            { x, y -> onPanelIntent(PlayerPanelIntent.MoveTo(x, y)) }, onPreviousVideo, onNextVideo) {
            onPanelIntent(PlayerPanelIntent.ToggleOverflowMenu)
        }
    }
    val playerSurface: @Composable (Modifier) -> Unit = { playerModifier ->
        Box(playerModifier.background(Color.Black)) {
            PlatformVideoPlayer(
                video = video,
                queue = queue,
                credentials = credentials,
                resumePositionMs = resumePositionMs,
                command = command,
                onSnapshot = onSnapshot,
                modifier = Modifier.fillMaxSize(),
                restartToken = generation,
                onToggleWindowExpanded = onToggleWindowExpanded,
                onToggleFullscreen = onToggleFullscreen,
                highlights = highlights,
                isWindowExpanded = windowExpanded,
                isFullscreen = fullscreen,
                backendId = backendId,
                onFloatingDrag = { x, y ->
                    if (!fullscreen && !expanded && !compact && !minimized) onDrag(Offset(x, y))
                },
                discoveryMode = discoveryMode,
                discoveryPool = discoveryPool,
            )
            if (video != null && video.sourceId != "demo" && !platformNativePlaybackOverlay()) {
                PlaybackControlsOverlay(
                    videoId = video.id,
                    isPlaying = snapshot.isPlaying,
                    draggable = !expanded && !fullscreen && !compact && !minimized,
                    onDrag = onDrag,
                ) { onVolumeMenuExpanded ->
                    Row(
                        Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HoverPlaybackButton("↶\n10", "10秒戻る", 54.dp) { onCommand(PlayerAction.SeekBy(-10_000)) }
                        HoverPlaybackButton(if (snapshot.isPlaying) "❚❚" else "▶", if (snapshot.isPlaying) "一時停止" else "再生", 70.dp) {
                            onCommand(PlayerAction.PlayPause)
                        }
                        HoverPlaybackButton("10\n↷", "10秒進む", 54.dp) { onCommand(PlayerAction.SeekBy(10_000)) }
                    }
                    PlaybackVolumeControl(
                        snapshot = snapshot,
                        onCommand = onCommand,
                        modifier = Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 34.dp),
                        onExpandedChange = onVolumeMenuExpanded,
                    )
                    PlaybackSeekBar(
                        video.id,
                        snapshot,
                        highlights,
                        onCommand,
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = .42f)).padding(horizontal = 8.dp),
                    )
                }
            }
        }
    }
    fun dismissMenu() = onPanelIntent(PlayerPanelIntent.DismissOverflowMenu)
    val sharedMenuContent: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = menu@{
        val activeVideo = video ?: return@menu
        if (actions != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("再生欄のサイズ", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                IconButton(
                    onClick = { floatingSize.step(-1f) },
                    modifier = Modifier.semantics { contentDescription = "再生欄を縮小" },
                ) { Text("−", fontSize = 22.sp) }
                TextButton(onClick = { floatingSize.reset() }) { Text("標準") }
                IconButton(
                    onClick = { floatingSize.step(1f) },
                    modifier = Modifier.semantics { contentDescription = "再生欄を拡大" },
                ) { Text("+", fontSize = 22.sp) }
            }
            HorizontalDivider()
        }
        if (activeVideo.sourceId != "demo") PlatformPlaybackMenuExtras(::dismissMenu)
        DropdownMenuItem(
            text = { Text(if (isInActivePlaylist) "リストから削除" else "リストに追加") },
            onClick = { dismissMenu(); onAddToPlaylist(activeVideo) },
        )
        if (onHighlights != null && activeVideo.sourceId != "demo") {
            DropdownMenuItem(
                text = { Text("ハイライトを解析") },
                enabled = snapshot.durationMs > 0 || (activeVideo.durationMs ?: 0) > 0,
                onClick = { dismissMenu(); onHighlights(activeVideo) },
            )
        }
        DropdownMenuItem(
            text = { Text("ジャンルを編集") },
            enabled = activeVideo.sourceId != "demo",
            onClick = { dismissMenu(); onEditGenres(activeVideo) },
        )
        if (modeLabel != PlayMode.STANDARD.label) {
            DropdownMenuItem(
                text = { Text("$modeLabel を解除") },
                onClick = { dismissMenu(); onStopShuffle() },
            )
        }
        if (snapshot.audioTracks.size > 1 || snapshot.subtitleTracks.isNotEmpty()) {
            HorizontalDivider()
        }
        if (snapshot.audioTracks.size > 1) trackMenuEntries(snapshot.audioTracks).forEach { (track, label) ->
            DropdownMenuItem(
                text = { Text("音声：$label") },
                onClick = { dismissMenu(); onCommand(PlayerAction.SelectAudio(track.id)) },
            )
        }
        if (snapshot.subtitleTracks.isNotEmpty()) {
            DropdownMenuItem(
                text = { Text("字幕：オフ") },
                onClick = { dismissMenu(); onCommand(PlayerAction.SelectSubtitle(null)) },
            )
            trackMenuEntries(snapshot.subtitleTracks, reservedLabel = "オフ").forEach { (track, label) ->
                DropdownMenuItem(
                    text = { Text("字幕：$label") },
                    onClick = { dismissMenu(); onCommand(PlayerAction.SelectSubtitle(track.id)) },
                )
            }
        }
        if (highlights.isNotEmpty()) {
            HorizontalDivider()
            highlights.take(3).forEach { segment ->
                DropdownMenuItem(
                    text = { Text("${segment.label}  ${formatClock(segment.startMs)}") },
                    onClick = { dismissMenu(); onCommand(PlayerAction.SeekTo(segment.startMs)) },
                )
            }
        }
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text("ウィンドウ内で拡大") },
            onClick = { dismissMenu(); onToggleWindowExpanded() },
        )
        DropdownMenuItem(
            text = { Text("プレイヤーを格納") },
            onClick = { dismissMenu(); onToggleMinimized() },
        )
        onToggleCompact?.let { toggleCompact ->
            DropdownMenuItem(
                text = { Text("小窓で再生") },
                onClick = { dismissMenu(); toggleCompact() },
            )
        }
        DropdownMenuItem(
            text = { Text("全画面") },
            onClick = { dismissMenu(); onToggleFullscreen() },
        )
    }
    Surface(
        color = if (fullscreen) Color.Black else if (minimized) PanelRaised else Panel,
        shape = when {
            fullscreen -> RoundedCornerShape(0.dp)
            minimized -> CircleShape
            nativeFloating -> RoundedCornerShape(3f)
            else -> RoundedCornerShape(18.dp)
        },
        shadowElevation = if (fullscreen) 0.dp else 12.dp,
        modifier = modifier,
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(if (fullscreen || compact || nativeFloating) 0.dp else 8.dp)) {
                val videoModifier = when {
                    fullscreen || expanded || compact -> Modifier.fillMaxWidth().weight(1f)
                    minimized -> Modifier.size(1.dp)
                    else -> Modifier.aspectRatio(floatingAspectRatio)
                }
                val compactControl = remember(compact, onToggleCompact) {
                    onToggleCompact?.let { CompactControl(compact, it) }
                }
                CompositionLocalProvider(LocalFloatingActions provides actions, LocalCompactControl provides compactControl) {
                    playerSurface(videoModifier.clip(when {
                        fullscreen -> RoundedCornerShape(0.dp)
                        nativeFloating -> RoundedCornerShape(3f)
                        else -> RoundedCornerShape(12.dp)
                    }))
                }
                if (!nativeFloating && video != null && !fullscreen && !expanded && !compact && !minimized) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 62.dp).padding(top = 4.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().pointerInput(video.id) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    onDrag(dragAmount)
                                }
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                video.title,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = 4.dp),
                            )
                            IconButton(onClick = { onFavorite(video) }, modifier = Modifier.size(40.dp)) {
                                Text(if (video.favorite) "★" else "☆", color = if (video.favorite) Cyan else SoftWhite, fontSize = 20.sp)
                            }
                            Box {
                                IconButton(
                                    onClick = { onPanelIntent(PlayerPanelIntent.ToggleOverflowMenu) },
                                    modifier = Modifier.size(40.dp).semantics { contentDescription = "再生メニュー" },
                                ) { Text("︙", color = SoftWhite, fontSize = 24.sp, fontWeight = FontWeight.Bold) }
                                DropdownMenu(
                                    expanded = panelUiState.overflowMenuVisible,
                                    onDismissRequest = ::dismissMenu,
                                ) {
                                    sharedMenuContent()
                                }
                            }
                        }
                        snapshot.error?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            if (actions != null) {
                // Anchor the existing Compose menu behind the native top-right button.
                Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(36.dp)
                    .clickable(onClick = actions.menu).semantics { contentDescription = "再生メニュー" }) {
                    DropdownMenu(expanded = panelUiState.overflowMenuVisible, onDismissRequest = ::dismissMenu) {
                        sharedMenuContent()
                    }
                }
            }
            if (minimized && !compact && !expanded) {
                Box(
                    Modifier.fillMaxSize().clickable(onClick = onToggleMinimized),
                    contentAlignment = Alignment.Center,
                ) {
                    MiniPlayerGlyph(snapshot.isPlaying)
                }
            }
            if (video != null && !minimized) {
                PlatformPlayerWindowControls(
                    expanded = expanded,
                    fullscreen = fullscreen,
                    onCollapse = onCollapse,
                    onToggleFullscreen = onToggleFullscreen,
                    modifier = Modifier.fillMaxSize(),
                    menuExpanded = panelUiState.overflowMenuVisible,
                    onToggleMenu = { onPanelIntent(PlayerPanelIntent.ToggleOverflowMenu) },
                    onDismissMenu = ::dismissMenu,
                    menuContent = sharedMenuContent,
                )
            }
        }
    }
}

@Composable
private fun HamburgerGlyph() {
    Canvas(Modifier.size(24.dp)) {
        val stroke = 2.2.dp.toPx()
        listOf(.28f, .5f, .72f).forEach { fraction ->
            drawLine(
                color = SoftWhite,
                start = Offset(size.width * .18f, size.height * fraction),
                end = Offset(size.width * .82f, size.height * fraction),
                strokeWidth = stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun MiniPlayerGlyph(isPlaying: Boolean) {
    Canvas(Modifier.size(26.dp)) {
        if (isPlaying) {
            val barWidth = size.width * .2f
            drawRect(Cyan, Offset(size.width * .22f, size.height * .18f), Size(barWidth, size.height * .64f))
            drawRect(Cyan, Offset(size.width * .58f, size.height * .18f), Size(barWidth, size.height * .64f))
        } else {
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(size.width * .26f, size.height * .14f)
                lineTo(size.width * .82f, size.height * .5f)
                lineTo(size.width * .26f, size.height * .86f)
                close()
            }
            drawPath(path, Cyan)
        }
    }
}

@Composable
private fun AccordionMenuSection(
    desktop: Boolean,
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val arrowRotation by animateFloatAsState(if (expanded) 90f else 0f, label = "accordion:$title")
    Column(Modifier.fillMaxWidth()) {
        Surface(
            color = if (expanded) Cyan.copy(alpha = .1f) else Color.Transparent,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    color = Cyan,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text("›", color = Cyan, fontSize = 22.sp, modifier = Modifier.rotate(arrowRotation))
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = if (desktop) {
                // Bound the time that a collapsing section keeps its actions in the menu.
                shrinkVertically(animationSpec = tween(150)) + fadeOut(animationSpec = tween(150))
            } else {
                shrinkVertically() + fadeOut()
            },
        ) {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp), content = content)
        }
    }
}

@Composable
private fun MenuOption(
    label: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(
        color = if (selected) Cyan.copy(alpha = .16f) else Color.Transparent,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
    ) {
        Text(
            label,
            color = when {
                !enabled -> Muted.copy(alpha = .45f)
                selected -> Cyan
                else -> SoftWhite
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
        )
    }
}

@Composable
private fun HoverPlaybackButton(
    text: String,
    description: String,
    size: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var hovered by remember { mutableStateOf(false) }
    val backgroundColor by animateColorAsState(
        Color.Transparent,
        label = "playbackButtonColor",
    )
    val scale by animateFloatAsState(if (hovered) 1.08f else 1f, label = "playbackButtonScale")
    Surface(
        color = backgroundColor,
        shape = CircleShape,
        modifier = modifier.size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .platformHover { hovered = it }
            .semantics { contentDescription = description }
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text, color = Color(0xFFEDF1F4), fontSize = if (size >= 65.dp) 31.sp else 17.sp,
                style = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Color(0x70808C9A), androidx.compose.ui.geometry.Offset(0.5f, 0.5f), 2f)),
                fontWeight = FontWeight.Bold, lineHeight = 17.sp)
        }
    }
}

@Composable
private fun PlaybackSeekBar(videoId: String, snapshot: PlayerSnapshot, highlights: List<HighlightSegment>, onCommand: (PlayerAction) -> Unit,
    modifier: Modifier = Modifier) {
    val duration = snapshot.durationMs.coerceAtLeast(0)
    var drag by remember(videoId) { mutableStateOf<Float?>(null) }
    val fraction = drag ?: if (duration > 0) (snapshot.positionMs.toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f
    Column(modifier) {
        Slider(value = fraction, onValueChange = { drag = it }, enabled = duration > 0,
            onValueChangeFinished = { drag?.let { onCommand(PlayerAction.SeekTo((duration * it.toDouble()).toLong())) }; drag = null },
            modifier = Modifier.fillMaxWidth().height(22.dp).semantics { contentDescription = "再生位置" })
        Canvas(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(3.dp)) {
            if (duration > 0) highlights.forEach { segment ->
                val left = (segment.startMs.toDouble() / duration).coerceIn(0.0, 1.0).toFloat() * size.width
                val right = (segment.endMs.toDouble() / duration).coerceIn(0.0, 1.0).toFloat() * size.width
                drawRect(Cyan, Offset(left, 0f), Size((right - left).coerceAtLeast(0f), size.height))
            }
        }
        Text(if (duration > 0) "${formatClock((fraction * duration).toLong())} / ${formatClock(duration)}" else "再生時間を取得中",
            color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun EmptyLibrary(onConnect: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("ライブラリは空です", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("SMB共有を追加して動画をスキャンしてください", color = Muted)
            OutlinedButton(onClick = onConnect, modifier = Modifier.padding(top = 12.dp)) {
                Text("SMBを追加")
            }
        }
    }
}

@Composable
private fun SmbConnectionDialog(
    initialSource: ScanSource? = null,
    scanning: Boolean,
    progress: ScanProgress?,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onConnect: (SmbShare, SmbCredentials?) -> Unit,
) {
    var host by remember(initialSource) { mutableStateOf(initialSource?.share?.host.orEmpty()) }
    var shareName by remember(initialSource) { mutableStateOf(initialSource?.share?.shareName.orEmpty()) }
    var folder by remember(initialSource) { mutableStateOf(initialSource?.share?.folder.orEmpty()) }
    var reuseCredentials by remember(initialSource) { mutableStateOf(initialSource != null) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialSource == null) "SMB共有を追加" else "接続を編集") },
        text = {
            Column(modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("SMB 2.0以降で接続します。認証情報はOSの安全な保管領域で暗号化します。", color = Muted)
                Text("例: ホストはnas.example.invalid、共有名はpublic、開始フォルダはMovies。共有名にドライブ文字やNAS内の絶対パスは入れません。", color = Muted)
                if (initialSource != null) Text("接続先を変えると新しい接続として追加し、成功後に元の接続の自動更新を停止します。元の登録動画・履歴は保持します。", color = Muted)
                (validationError ?: errorMessage)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (scanning) {
                    Text(
                        "${progress?.foldersVisited ?: 0}フォルダ / ${progress?.videosFound ?: 0}本を検出",
                        color = Cyan,
                    )
                }
                OutlinedTextField(host, { host = it }, label = { Text("ホスト / IP") }, singleLine = true, enabled = !scanning)
                OutlinedTextField(shareName, { shareName = it }, label = { Text("共有名") }, singleLine = true, enabled = !scanning)
                OutlinedTextField(folder, { folder = it }, label = { Text("開始フォルダ（任意）") }, singleLine = true, enabled = !scanning)
                if (initialSource != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(reuseCredentials, { reuseCredentials = it }, enabled = !scanning)
                    Text("保存した認証情報を使用")
                }
                if (!reuseCredentials) {
                OutlinedTextField(username, { username = it }, label = { Text("ユーザー名") }, singleLine = true)
                OutlinedTextField(
                    password,
                    { password = it },
                    label = { Text("パスワード") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                OutlinedTextField(domain, { domain = it }, label = { Text("ドメイン（任意）") }, singleLine = true)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val share = try {
                        SmbShare(host.trim(), shareName.trim(), folder.trim())
                    } catch (error: IllegalArgumentException) {
                        validationError = error.message
                        null
                    }
                    if (share != null) {
                        validationError = null
                        onConnect(share, if (reuseCredentials) null else SmbCredentials(username.trim(), password, domain.trim()))
                    }
                },
                enabled = !scanning && host.isNotBlank() && shareName.isNotBlank(),
            ) {
                if (scanning) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text("接続してスキャン")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (scanning) "スキャン中止" else "キャンセル") } },
    )
}

@Composable
private fun CreatePlaylistDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新しいプレイリスト") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("名前") },
                singleLine = true,
            )
        },
        confirmButton = {
            Button(onClick = { onCreate(name.trim()) }, enabled = name.isNotBlank()) { Text("作成") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } },
    )
}

private fun sampleLibrary(): List<VideoAsset> = listOf(
    demo("city-night", "Tokyo Night Walk 4K", "/Documentary/Travel/Tokyo Night Walk 4K.mp4", 3_245_000, MediaGenre.DOCUMENTARY),
    demo("live-session", "Midnight Live Session", "/Music/Live/Midnight Live Session.mkv", 4_020_000, MediaGenre.MUSIC),
    demo("final-match", "Final Match Highlights", "/Sports/Football/Final Match Highlights.mp4", 1_890_000, MediaGenre.SPORTS),
    demo("space", "Beyond the Stars", "/Movie/SciFi/Beyond the Stars.mkv", 7_260_000, MediaGenre.MOVIE),
    demo("episode-01", "海辺の町 第1話", "/Drama/海辺の町/海辺の町 第1話.mp4", 2_760_000, MediaGenre.DRAMA),
)

private fun demo(id: String, title: String, path: String, duration: Long, genre: MediaGenre) = VideoAsset(
    id = id,
    title = title,
    uri = "demo://$id",
    path = path,
    sizeBytes = duration * 420,
    durationMs = duration,
    genres = setOf(genre),
)

private fun formatClock(ms: Long): String {
    val totalSeconds = ms / 1_000
    return "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"
}

private fun currentSeed(): Long = kotlin.random.Random.nextLong()
