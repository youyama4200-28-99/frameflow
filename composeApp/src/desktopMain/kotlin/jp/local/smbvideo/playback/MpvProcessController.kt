package jp.local.smbvideo.playback

import com.sun.jna.Native
import jp.local.smbvideo.domain.HighlightSegment
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.serialization.json.*
import java.awt.Canvas
import java.io.*
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** All lifecycle, state and command operations are serialized away from the UI thread.
 * Each reader belongs to one process attempt; late events cannot mutate a newer one. */
internal class MpvProcessController(
    private val executable: File,
    private val surface: Canvas,
    private val onFullscreenRequest: () -> Unit,
    private val onWindowExpandRequest: () -> Unit,
    private val onEscapeRequest: () -> Unit,
) : Closeable {
    private val observeTransitions = System.getenv("FRAMEFLOW_MPV_TRANSITION_TRACE") == "1"
    private fun trace(message: String) {
        if (System.getenv("FRAMEFLOW_MPV_DIAGNOSTICS") == "1") System.err.println("MPV_CONTROL $message")
    }
    private val worker = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "frameflow-mpv-control").apply { isDaemon = true }
    }.apply { setExecuteExistingDelayedTasksAfterShutdownPolicy(false) }
    private val watchdog = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "frameflow-mpv-watchdog").apply { isDaemon = true }
    }
    private val closed = AtomicBoolean(false)
    private val request = AtomicLong()
    @Volatile private var current: Session? = null
    @Volatile private var highlights = emptyList<HighlightSegment>()
    private val script = Files.createTempFile("frameflow-controls-", ".lua").toFile().apply {
        MpvProcessController::class.java.getResourceAsStream("/player/frameflow-controls.lua").use { input ->
            requireNotNull(input) { "Player controls resource is missing" }
            outputStream().use { input.copyTo(it) }
        }
        deleteOnExit()
    }
    private val shutdownHook = Thread({
        closed.set(true)
        current?.let(::stop)
        script.delete()
    }, "frameflow-mpv-shutdown").also { Runtime.getRuntime().addShutdownHook(it) }

    init {
        worker.scheduleWithFixedDelay({
            val session = current ?: return@scheduleWithFixedDelay
            val process = session.process ?: return@scheduleWithFixedDelay
            if (isCurrent(session, process) && session.loadedProcess === process && process.isAlive &&
                session.progressWatchdog.stalled(session.state.snapshot, System.nanoTime() / 1_000_000)
            ) {
                // The existing exit handler resumes at the last position and bounds the retries.
                trace("stalled request=${session.request}")
                process.destroyForcibly()
            }
        }, 5, 5, TimeUnit.SECONDS)
    }

    fun play(video: VideoAsset, credentials: SmbCredentials?, resumePositionMs: Long, token: Long = 0) {
        if (closed.get()) return
        val serial = request.incrementAndGet()
        val windowId = Native.getComponentID(surface)
        enqueue {
            if (serial != request.get()) return@enqueue
            val previous = current
            val previousPlayback = previous?.state?.snapshot
            val session = Session(serial, token, video.id, windowId, resumePositionMs, video.durationMs ?: 0, previousPlayback)
            try {
                session.source = if (video.uri.startsWith("smb://", true)) {
                    requireNotNull(credentials) { "Missing SMB credentials" }
                    SmbLoopbackMediaServer(video.uri, credentials).also { session.server = it }.mediaUrl
                } else video.uri
                if (previous != null && reuse(previous, session, resumePositionMs)) return@enqueue
                previous?.let(::stop)
                current = session
                launch(session, resumePositionMs, restoring = false)
            } catch (_: Exception) {
                previous?.let(::stop)
                stopProcess(session)
                current = session
                session.state.fail("再生の準備に失敗しました。接続設定と再生エンジンを確認してください")
            }
        }
    }

    fun snapshot(): PlayerSnapshot = current?.let(::snapshotOf) ?: PlayerSnapshot()

    private fun snapshotOf(session: Session): PlayerSnapshot {
        val snapshot = session.state.snapshot
        return snapshot.copy(
            isPlaying = snapshot.isPlaying && session.process?.isAlive == true,
            desktopGeneration = session.token,
        )
    }

    fun snapshotFor(videoId: String?, token: Long): PlayerSnapshot? = current?.takeIf {
        it.request == request.get() && it.videoId == videoId && it.token == token
    }?.let(::snapshotOf)

    @Volatile var onHeaderAction: ((String) -> Unit)? = null
    private data class OverlayHeader(val title: String, val favorite: Boolean, val compact: Boolean?)
    @Volatile private var header = OverlayHeader("", false, null)

    fun setHeader(title: String?, favorite: Boolean, compact: Boolean?) {
        header = OverlayHeader(title.orEmpty(), favorite, compact)
        enqueue { current?.let(::sendHeader) }
    }

    private fun sendHeader(session: Session) {
        val state = header
        send(session, "script-message", "frameflow-header", state.title,
            if (state.favorite) "yes" else "no", state.compact?.toString().orEmpty())
    }

    fun setHighlights(value: List<HighlightSegment>) {
        highlights = value
        enqueue { current?.let(::sendOverlayState) }
    }

    fun pointer(kind: String, x: Int, y: Int, width: Int, height: Int, value: Int) {
        val session = current ?: return
        enqueue {
            if (isCurrent(session)) send(session, "script-message", "frameflow-pointer", kind,
                x.toString(), y.toString(), width.toString(), height.toString(), value.toString())
        }
    }

    fun command(action: PlayerAction) {
        val session = current ?: return
        enqueue {
            if (!isCurrent(session)) return@enqueue
            when (action) {
                PlayerAction.PlayPause -> {
                    if (session.state.snapshot.error != null) {
                        stopProcess(session)
                        session.restarts = 0
                        launch(session, session.state.snapshot.positionMs, restoring = true)
                    } else if (session.state.snapshot.ended) {
                        send(session, "seek", 0, "absolute", "exact")
                        send(session, "set_property", "pause", false)
                    } else send(session, "cycle", "pause")
                }
                PlayerAction.ToggleMute -> send(session, "cycle", "mute")
                is PlayerAction.SetVolume -> {
                    send(session, "set_property", "volume", action.percent.coerceIn(0, 100))
                    send(session, "set_property", "mute", false)
                }
                is PlayerAction.SeekBy -> seek(session, action.deltaMs / 1000.0, "relative")
                is PlayerAction.SeekTo -> seek(session, action.positionMs.coerceAtLeast(0) / 1000.0, "absolute")
                is PlayerAction.SelectAudio -> send(session, "set_property", "aid", action.trackId)
                is PlayerAction.SelectSubtitle -> send(session, "set_property", "sid", action.trackId ?: "no")
            }
        }
    }

    private fun seek(session: Session, seconds: Double, mode: String) {
        if (send(session, "seek", seconds, mode, "exact")) session.transition?.seekStarted()
    }

    // Keep the native window across healthy file changes. Only the worker
    // transfers the IPC connections. Progress and errors belong to one file.
    private fun reuse(old: Session, next: Session, positionMs: Long): Boolean {
        val process = old.process ?: return false
        if (old.windowId != next.windowId || old.loadedProcess !== process ||
            old.state.snapshot.error != null || !process.isAlive || old.writer == null) return false
        finishTransition(old, "replace-request")
        next.process = process
        next.pipe = old.pipe
        next.eventPipe = old.eventPipe
        next.writer = old.writer
        next.replies = old.replies
        next.replacement = MpvReplacement()
        current = next
        old.process = null
        observeAttempt(next, process, "process-reused")
        val options = "start=${positionMs.coerceAtLeast(0) / 1000.0},aid=auto,sid=auto"
        val loaded = send(next, "loadfile", next.source, "replace", -1, options)
        runCatching { old.server?.close() }
        if (!loaded) {
            stopProcess(next)
            launch(next, positionMs, restoring = false)
        } else {
            sendOverlayState(next)
        }
        return true
    }

    private fun launch(session: Session, positionMs: Long, restoring: Boolean) {
        if (!isCurrent(session)) return
        val saved = session.state.snapshot
        val pipePath = "\\\\.\\pipe\\frameflow-mpv-${UUID.randomUUID()}"
        val args = mutableListOf(
            executable.absolutePath, "--no-config", "--load-scripts=no", "--osc=no", "--osd-level=0",
            "--script=${script.absolutePath}", "--wid=${java.lang.Long.toUnsignedString(session.windowId)}",
            "--force-window=yes", "--keep-open=yes", "--idle=yes", "--input-ipc-server=$pipePath",
            "--input-default-bindings=yes", "--input-vo-keyboard=yes", "--vo=gpu-next", "--gpu-api=d3d11",
            // Keep SDR in its source colorspace; Windows handles desktop SDR brightness.
            // Native HDR input is still handled by mpv without SDR-to-HDR expansion.
            "--target-colorspace-hint=auto", "--target-colorspace-hint-mode=source",
            "--inverse-tone-mapping=no",
            "--hwdec=auto-safe", "--cache=yes", "--cache-secs=20", "--terminal=no", "--volume-max=100",
            "--volume=${saved.volume}", "--mute=${if (saved.muted) "yes" else "no"}",
        )
        val restorePaused = restoring && !saved.isPlaying && session.state.loaded
        trace("launch request=${session.request} restoring=$restoring position=$positionMs pause=$restorePaused volume=${saved.volume}")
        if (restorePaused) args += "--pause=yes"
        if (positionMs > 0) args += "--start=${positionMs / 1000.0}"
        session.state.audioId?.let { args += "--aid=$it" }
        session.state.subtitleId?.let { args += "--sid=$it" }
        session.state.beginAttempt(restorePaused)
        val started = try {
            ProcessBuilder(args).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (_: Exception) {
            session.state.fail("mpvを起動できません。設定したmpv.exeを確認してください")
            return
        }
        session.process = started
        observeAttempt(session, started, "process-started")
        session.replacement = null
        session.loadedProcess = null
        session.progressWatchdog = MpvProgressWatchdog()
        thread(name = "frameflow-mpv-ipc", isDaemon = true) { connect(session, started, pipePath) }
        thread(name = "frameflow-mpv-exit", isDaemon = true) {
            started.waitFor()
            enqueue {
                val owner = current ?: return@enqueue
                handleExit(owner, started)
            }
        }
    }

    private fun observeAttempt(session: Session, started: Process, eventName: String) {
        if (observeTransitions) {
            val request = session.request
            val attempt = ++session.processAttempts
            session.transition = MpvTransitionObservation { event, receivedMs ->
                System.err.println("MPV_TRANSITION request=$request attempt=$attempt event=$event tickMs=$receivedMs")
            }
            System.err.println("MPV_TRANSITION request=$request attempt=$attempt event=$eventName tickMs=${monotonicMs()}")
        }
        worker.schedule({
            if (isCurrent(session, started) && session.loadedProcess !== started && session.state.snapshot.error == null) {
                session.state.fail("45秒以内に再生を開始できませんでした。接続またはファイルを確認してください")
                stopProcess(session)
            }
        }, 45, TimeUnit.SECONDS)
    }

    private fun handleExit(session: Session, started: Process) {
        if (!isCurrent(session, started)) return
        finishTransition(session, "process-exited")
        closePipe(session)
        session.process = null
        if (session.state.snapshot.ended || session.state.snapshot.error != null) return
        if (session.restarts++ >= 2) {
            session.state.fail("再生エンジンの復旧に失敗しました。別の動画を選んでください")
        } else {
            launch(session, session.state.snapshot.positionMs, restoring = true)
        }
    }

    private fun connect(session: Session, started: Process, path: String) {
        var connected: RandomAccessFile? = null
        for (attempt in 0 until 100) {
            if (!isCurrent(session, started) || !started.isAlive) return
            connected = runCatching { RandomAccessFile(path, "rw") }.getOrNull()
            if (connected != null) break
            Thread.sleep(50)
        }
        val pipe = connected ?: run {
            enqueue { if (isCurrent(session, started)) session.state.fail("再生エンジンの操作接続を確立できませんでした") }
            return
        }
        try {
            // Windows synchronous named-pipe handles serialize reads and writes. A blocking
            // event read must NEVER share the handle used by interactive commands (pause
            // would otherwise stop events and deadlock every subsequent command).
            val events = BufferedWriter(OutputStreamWriter(FileOutputStream(pipe.fd), Charsets.UTF_8))
            events.write(encode("request_log_messages", "error")); events.newLine()
            listOf("time-pos", "duration", "pause", "volume", "mute", "video-dec-params", "eof-reached", "track-list", "aid", "sid", "video-out-params")
                .forEachIndexed { index, property ->
                    events.write(encode("observe_property", index + 1, property)); events.newLine()
                }
            events.flush()
            val commandPipe = RandomAccessFile(path, "rw")
            if (!enqueue {
                if (!isCurrent(session, started)) { commandPipe.close(); pipe.close(); return@enqueue }
                session.eventPipe = pipe
                session.pipe = commandPipe
                session.writer = BufferedWriter(OutputStreamWriter(FileOutputStream(commandPipe.fd), Charsets.UTF_8))
                session.replies = BufferedReader(InputStreamReader(FileInputStream(commandPipe.fd), Charsets.UTF_8))
                send(session, "disable_event", "all")
                sendOverlayState(session)
                // A short corrupt input can emit end-file before IPC connects.
                // Load it only after opening the event pipe so its failure reaches the queue.
                if (!send(session, "loadfile", session.source, "replace")) started.destroy()
            }) { commandPipe.close(); return }
            BufferedReader(InputStreamReader(FileInputStream(pipe.fd), Charsets.UTF_8)).useLines { lines ->
                lines.forEach { line ->
                    val receivedMs = if (observeTransitions) monotonicMs() else 0L
                    enqueue {
                        val session = current ?: return@enqueue
                        if (!isCurrent(session, started)) return@enqueue
                        // Discard old position and EOF events queued before replacement.
                        when (session.replacement?.accept(line)) {
                            MpvReplacement.Action.DROP -> return@enqueue
                            MpvReplacement.Action.RESUME -> {
                                if (!send(session, "set_property", "pause", false)) started.destroy()
                            }
                            MpvReplacement.Action.REFRESH -> {
                                session.replacement = null
                                refreshFileProperties(session)
                            }
                            else -> Unit
                        }
                        session.transition?.accept(line, receivedMs)
                        val hadError = session.state.snapshot.error != null
                        val signal = session.state.accept(line) { emptyY4mAtEof(session) }
                        if (!hadError && session.state.snapshot.error != null) trace("playback-error request=${session.request}")
                        if (session.state.loaded) session.loadedProcess = started
                        when (signal) {
                            "frameflow-fullscreen" -> onFullscreenRequest()
                            "frameflow-window-expand" -> onWindowExpandRequest()
                            "frameflow-escape" -> onEscapeRequest()
                            "frameflow-favorite", "frameflow-menu", "frameflow-previous", "frameflow-next", "frameflow-compact" ->
                                onHeaderAction?.invoke(signal)
                            "frameflow-controls-ready" -> sendOverlayState(session)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Closing a session interrupts its own blocking reader.
        } finally {
            runCatching { pipe.close() }
            enqueue {
                val session = current ?: return@enqueue
                if (isCurrent(session, started) && started.isAlive && session.state.snapshot.error == null) {
                    // An unusable pipe is a failed process attempt; the exit handler retries it.
                    started.destroy()
                }
            }
        }
    }

    private fun refreshFileProperties(session: Session) {
        // Observers need not emit a change for equal dimensions or track IDs.
        for (name in listOf("video-out-params", "video-dec-params", "track-list", "aid", "sid", "duration", "pause")) {
            if (!isCurrent(session)) return
            val value = commandReply(session, "get_property", name)?.get("data") ?: continue
            session.state.accept(buildJsonObject {
                put("event", "property-change")
                put("name", name)
                put("data", value)
            }.toString())
        }
    }

    private fun sendOverlayState(session: Session) {
        val segments = buildJsonArray { highlights.forEach { segment ->
            add(buildJsonArray { add(segment.startMs / 1000.0); add(segment.endMs / 1000.0) })
        } }
        send(session, "script-message", "frameflow-highlights", segments.toString())
        sendHeader(session)
    }

    private fun encode(vararg values: Any) = buildJsonObject {
        put("request_id", 1)
        putJsonArray("command") {
            values.forEach { value -> add(when (value) {
                is Number -> JsonPrimitive(value)
                is Boolean -> JsonPrimitive(value)
                else -> JsonPrimitive(value.toString())
            }) }
        }
    }.toString()

    private fun emptyY4mAtEof(session: Session): Boolean {
        fun property(name: String) = commandReply(session, "get_property", name)
        if (property("file-format")?.get("data") != JsonPrimitive("yuv4mpegpipe")) return false
        if ((property("estimated-frame-count")?.get("data") as? JsonPrimitive)?.longOrNull != 0L) return false
        val tracks = property("track-list")?.get("data") as? JsonArray ?: return false
        val selected = tracks.filterIsInstance<JsonObject>().filter { it["selected"] == JsonPrimitive(true) }
        if (selected.none { it["type"] == JsonPrimitive("video") } ||
            selected.any { it["type"] == JsonPrimitive("audio") }) return false
        // The output window can have dimensions even when the decoder never produced a frame.
        return property("video-dec-params")?.get("error") == JsonPrimitive("property unavailable")
    }

    private fun send(session: Session, vararg values: Any): Boolean =
        commandReply(session, *values)?.get("error") == JsonPrimitive("success")

    private fun commandReply(session: Session, vararg values: Any): JsonObject? {
        val writer = session.writer ?: return null
        val process = session.process ?: return null
        val finished = AtomicBoolean(false)
        val deadline = watchdog.schedule({
            // A superseded session can still own a blocked command. Unblock it even
            // after a video switch or close, so the serial worker can finish cleanup.
            if (!finished.get() && session.process === process && process.isAlive) process.destroyForcibly()
        }, 3, TimeUnit.SECONDS)
        try {
            writer.write(encode(*values)); writer.newLine(); writer.flush()
            // Drain replies on the command connection; it never subscribes to properties.
            while (true) {
                val reply = session.replies?.readLine() ?: throw EOFException()
                val message = Json.parseToJsonElement(reply) as? JsonObject
                if (message?.get("request_id") == JsonPrimitive(1)) {
                    return message
                }
            }
        } catch (_: Exception) {
            if (isCurrent(session, process)) process.destroy()
            return null
        } finally {
            finished.set(true)
            deadline.cancel(false)
        }
    }

    private fun isCurrent(session: Session, process: Process? = null) =
        !closed.get() && session === current && session.request == request.get() &&
            (process == null || session.process === process)

    private fun enqueue(action: () -> Unit): Boolean =
        !closed.get() && runCatching { worker.execute(action) }.isSuccess

    private fun closePipe(session: Session) {
        runCatching { session.pipe?.close() }
        runCatching { session.eventPipe?.close() }
        session.writer = null
        session.replies = null
        session.pipe = null
        session.eventPipe = null
    }

    private fun stopProcess(session: Session) {
        val process = session.process
        finishTransition(session, "stop-request")
        // Retain the handle until termination so the JVM shutdown hook can also reap it.
        if (process != null) {
            val children = runCatching { process.descendants().use { it.toList() } }.getOrDefault(emptyList())
            process.destroy()
            runCatching { process.waitFor(700, TimeUnit.MILLISECONDS) }
            children.filter { it.isAlive }.forEach { runCatching { it.destroyForcibly() } }
            if (process.isAlive) {
                process.destroyForcibly()
                runCatching { process.waitFor(700, TimeUnit.MILLISECONDS) }
            }
        }
        session.process = null
        closePipe(session)
    }

    private fun finishTransition(session: Session, reason: String) {
        session.transition?.finish(reason, monotonicMs())
        session.transition = null
    }

    private fun monotonicMs() = System.nanoTime() / 1_000_000

    private fun stop(session: Session) {
        stopProcess(session)
        runCatching { session.server?.close() }
        session.server = null
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        request.incrementAndGet()
        worker.execute {
            current?.let(::stop)
            current = null
            script.delete()
            watchdog.shutdownNow()
            runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        }
        worker.shutdown()
    }

    private class Session(
        val request: Long, val token: Long, val videoId: String, val windowId: Long,
        position: Long, duration: Long, previousPlayback: PlayerSnapshot?,
    ) {
        val state = MpvPlaybackState(videoId, position, duration, previousPlayback)
        @Volatile var process: Process? = null
        var replacement: MpvReplacement? = null
        var loadedProcess: Process? = null
        var progressWatchdog = MpvProgressWatchdog()
        var restarts = 0
        var processAttempts = 0
        var transition: MpvTransitionObservation? = null
        var source = ""
        var server: SmbLoopbackMediaServer? = null
        var pipe: RandomAccessFile? = null
        var eventPipe: RandomAccessFile? = null
        var writer: BufferedWriter? = null
        var replies: BufferedReader? = null
    }
}

internal class MpvReplacement {
    enum class Action { DROP, RESUME, PASS, REFRESH }
    private var started = false

    fun accept(line: String): Action {
        val event = runCatching { Json.parseToJsonElement(line).jsonObject["event"] }.getOrNull()
        if (!started) {
            if (event != JsonPrimitive("start-file")) return Action.DROP
            started = true
            return Action.RESUME
        }
        return if (event == JsonPrimitive("playback-restart")) Action.REFRESH else Action.PASS
    }
}
