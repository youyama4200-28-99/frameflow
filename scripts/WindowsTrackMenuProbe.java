import androidx.compose.ui.awt.ComposeWindow;
import androidx.compose.ui.platform.PlatformContext;
import androidx.compose.ui.platform.PlatformRootForTest;
import androidx.compose.ui.semantics.SemanticsActions;
import androidx.compose.ui.semantics.SemanticsNode;
import androidx.compose.ui.semantics.SemanticsProperties;
import jp.local.smbvideo.AppKt;
import jp.local.smbvideo.data.JdbcLibraryStore;
import jp.local.smbvideo.platform.DesktopAppServicesKt;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlinx.serialization.json.Json;
import kotlinx.serialization.json.JsonObject;
import kotlinx.serialization.json.JsonPrimitive;

import java.awt.Canvas;
import java.awt.Component;
import java.awt.Container;
import java.awt.EventQueue;
import java.awt.Window;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Runs the actual playback dropdown on packaged classes in a nonvisible Compose window. */
class WindowsTrackMenuProbe {
    // Exercise database writes without touching a share or copying a user library.
    private static void reconcileRows(JdbcLibraryStore db, int pass) throws Exception {
        var rows = new java.util.ArrayList<jp.local.smbvideo.domain.VideoAsset>();
        for (int n = 1; n <= 719; n++) {
            var id = String.format(java.util.Locale.ROOT, "item%04d", n);
            rows.add(new jp.local.smbvideo.domain.VideoAsset(id, id, "file:///isolated/" + id + ".mp4",
                    id, "local-fixture", id + "-" + (pass % 2), 1024L, 1L, 30000L, java.util.Set.of(),
                    0f, false, new jp.local.smbvideo.domain.MediaTechnicalMetadata(), List.of()));
        }
        jp.local.smbvideo.data.SyncReport report = kotlinx.coroutines.BuildersKt.runBlocking(
                kotlin.coroutines.EmptyCoroutineContext.INSTANCE, (scope, c) -> db.reconcile("local-fixture", rows, c));
        if (report.getTotal() != rows.size() || (pass > 0 && report.getUpdated() != rows.size()))
            throw new AssertionError("Incomplete reconciliation: " + report);
    }

    private static final String LIBRARY_MENU = "ライブラリメニュー";
    private static final String VIDEO = "Silent track fixture";
    private static final String AUDIO_MAIN = "音声：jpn · Main";
    private static final String AUDIO_COMMENTARY = "音声：jpn · Commentary";
    private static final String SUBTITLE_MAIN = "字幕：jpn · Main";
    private static final String SUBTITLE_COMMENTARY = "字幕：jpn · Commentary";
    private static final String SUBTITLE_OFF = "字幕：オフ";
    private static final String MENU = "再生メニュー";
    private static final List<String> TRACK_LABELS = List.of(
            AUDIO_MAIN, AUDIO_COMMENTARY, SUBTITLE_MAIN, SUBTITLE_COMMENTARY, SUBTITLE_OFF);

    public static void main(String[] args) throws Exception {
        boolean measure = args.length == 2 && "--local-load".equals(args[1]);
        boolean faults = args.length == 2 && "--local-errors".equals(args[1]);
        boolean libraryOnly = faults || measure || (args.length == 2 && "--library-only".equals(args[1]));
        boolean nativeMenu = args.length == 3 && "--native".equals(args[2]);
        if ((!nativeMenu && args.length != 2) || !"mpv".equals(System.getenv("FRAMEFLOW_PLAYER_BACKEND"))) {
            throw new IllegalArgumentException("Select mpv and pass a scratch directory and silent same-language MKV");
        }
        var scratch = Path.of(args[0]).toRealPath();
        var video = libraryOnly ? null : Path.of(args[1]).toRealPath();
        var mpv = Path.of(System.getenv("FRAMEFLOW_MPV_PATH")).toRealPath();
        if (!Files.isDirectory(scratch) || (!libraryOnly && !Files.isRegularFile(video)) || !Files.isRegularFile(mpv)) {
            throw new IllegalArgumentException("Invalid fixture paths");
        }
        var fixture = Files.createTempDirectory(scratch, "windows-track-menu-");
        System.setProperty("user.home", fixture.toString());
        // Keep dropdowns in the hidden window. A detached Popup window could be shown independently.
        System.setProperty("compose.layers.type", "");
        try {
            if (!libraryOnly) prepare(fixture, video);
            var library = fixture.resolve(".frameflow/library.db");
            if (faults) {
                new JdbcLibraryStore(library.toString(), null, null);
                try (var db = DriverManager.getConnection("jdbc:sqlite:" + library);
                     var sql = db.createStatement()) {
                    sql.executeUpdate("INSERT INTO scan_sources(id,host,share_name,folder,auto_scan,last_error) " +
                            "VALUES('smb://fixture.invalid/test','fixture.invalid','test','',0,'スキャンがタイムアウトしました')");
                }
            }
            JdbcLibraryStore store = null;
            if (measure) {
                store = new JdbcLibraryStore(fixture.resolve(".frameflow/library.db").toString(), null, null);
                reconcileRows(store, 0);
                var db = store;
                kotlinx.coroutines.BuildersKt.runBlocking(kotlin.coroutines.EmptyCoroutineContext.INSTANCE,
                        (scope, c) -> db.setPreference("thumbnails", false, c));
            }
            try (var probe = new HiddenApp(mpv, nativeMenu)) {
                probe.open();
                if (libraryOnly) {
                    probe.checkLibraryMenu();
                    if (faults) probe.checkSourceErrors(library);
                    if (measure) {
                        probe.measureMenu(store);
                        probe.checkGridScroll();
                    }
                    return;
                }
                probe.click(VIDEO);
                if (nativeMenu) probe.awaitOsd(); else probe.openTrackMenu();
                if (!nativeMenu) probe.checkSizeAndVolume();
                var initial = probe.readTrackState();
                if (nativeMenu) probe.select(AUDIO_COMMENTARY); else probe.click(AUDIO_COMMENTARY);
                var commentaryAudio = probe.awaitTrack("aid", "2");
                assertUnchanged(initial, commentaryAudio, "sid");
                probe.select(AUDIO_MAIN);
                var mainAudio = probe.awaitTrack("aid", "1");
                assertUnchanged(commentaryAudio, mainAudio, "sid");
                probe.select(SUBTITLE_COMMENTARY);
                var commentarySubtitle = probe.awaitTrack("sid", "2");
                assertUnchanged(mainAudio, commentarySubtitle, "aid");
                probe.select(SUBTITLE_MAIN);
                var mainSubtitle = probe.awaitTrack("sid", "1");
                assertUnchanged(commentarySubtitle, mainSubtitle, "aid");
                probe.select(SUBTITLE_OFF);
                var subtitlesOff = probe.awaitTrack("sid", "false");
                assertUnchanged(mainSubtitle, subtitlesOff, "aid");
                System.out.printf("WINDOWS_TRACK_MENU_OK menu=%s aid=%s->%s sid=%s->%s->%s%n",
                        nativeMenu ? "native" : "compose",
                        field(commentaryAudio, "aid"), field(mainAudio, "aid"), field(commentarySubtitle, "sid"),
                        field(mainSubtitle, "sid"), field(subtitlesOff, "sid"));
            }
        } finally {
            if (!scratch.equals(fixture.toRealPath().getParent())) throw new IllegalStateException("Unexpected fixture directory");
            try (var paths = Files.walk(fixture)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
            System.out.println("FIXTURE_CLEANUP OK");
        }
    }

    private static void prepare(Path fixture, Path video) throws Exception {
        var database = fixture.resolve(".frameflow/library.db");
        new JdbcLibraryStore(database.toString(), null, null);
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + database);
             var add = db.prepareStatement("""
                     INSERT INTO videos(id,source_id,fingerprint,title,uri,path,size_bytes,duration_ms,genres)
                     VALUES('test-clip','local-fixture','test-clip',?,?,?,?,30080,'OTHER')
                     """);
             var sql = db.createStatement()) {
            add.setString(1, VIDEO);
            add.setString(2, video.toString());
            add.setString(3, video.getFileName().toString());
            add.setLong(4, Files.size(video));
            add.executeUpdate();
            sql.executeUpdate("INSERT INTO app_preferences(key,enabled) VALUES('thumbnails',0),('history',0)");
        }
    }

    private static String field(JsonObject state, String name) {
        return state.get(name) instanceof JsonPrimitive value ? value.getContent() : "";
    }

    private static void assertUnchanged(JsonObject before, JsonObject after, String name) {
        if (!field(before, name).equals(field(after, name))) {
            throw new IllegalStateException("An unrelated track changed: " + name);
        }
    }

    private static final class HiddenApp implements AutoCloseable {
        private final Path mpv;
        private final boolean nativeMenu;
        private final BufferedImage image = new BufferedImage(1000, 760, BufferedImage.TYPE_INT_RGB);
        private final AtomicReference<Throwable> renderFailure = new AtomicReference<>();
        private final CopyOnWriteArrayList<PlatformRootForTest> roots = new CopyOnWriteArrayList<>();
        private ComposeWindow window;
        private long playerId;

        HiddenApp(Path mpv, boolean nativeMenu) { this.mpv = mpv; this.nativeMenu = nativeMenu; }

        void open() throws Exception {
            var services = DesktopAppServicesKt.createDesktopAppServices();
            EventQueue.invokeAndWait(() -> {
                window = new ComposeWindow();
                window.setFocusableWindowState(false);
                window.setAutoRequestFocus(false);
                window.setSize(image.getWidth(), image.getHeight());
                window.setExceptionHandler(renderFailure::set);
                window.setRootForTestListener$ui(new PlatformContext.RootForTestListener() {
                    @Override public void onRootForTestCreated(PlatformRootForTest root) { roots.add(root); }
                    @Override public void onRootForTestDisposed(PlatformRootForTest root) { roots.remove(root); }
                });
                window.addNotify();
                window.setContent((scope, composer, changed) -> {
                    AppKt.SmbVideoApp(services, false, null, false, null, false, null, true, composer, 0, 0);
                    return Unit.INSTANCE;
                });
            });
        }

        void click(String label) throws Exception {
            long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
            while (System.nanoTime() < deadline) {
                pump();
                var clicked = new AtomicReference<>(false);
                EventQueue.invokeAndWait(() -> {
                    ensureHidden();
                    var action = actionFor(label);
                    if (action != null) clicked.set(action.invoke());
                });
                if (clicked.get()) return;
                Thread.sleep(80);
            }
            throw new IllegalStateException("No Compose action for " + label);
        }

        void checkLibraryMenu() throws Exception {
            pump();
            var closed = new AtomicReference<androidx.compose.ui.geometry.Rect>();
            EventQueue.invokeAndWait(() -> {
                var menu = nodeWithDescription(LIBRARY_MENU);
                if (menu == null) throw new AssertionError("Missing title bar menu");
                for (String label : List.of("タイトル・フォルダを検索", "設定 (Ctrl+,)", "ライブラリを更新 (F5)")) {
                    if (nodeWithDescription(label) == null) throw new AssertionError("Missing title bar action " + label);
                }
                var bounds = menu.getBoundsInRoot();
                if (bounds.getLeft() > bounds.getWidth() / 2 || bounds.getTop() > bounds.getHeight() / 2
                        || Math.abs(bounds.getHeight() * 4 - bounds.getWidth() * 3) > 4) {
                    throw new AssertionError("Expected the title bar menu in the top left: " + bounds);
                }
                closed.set(bounds);
            });
            click(LIBRARY_MENU);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
            while (System.nanoTime() < deadline) {
                pump();
                var ready = new AtomicReference<>(false);
                EventQueue.invokeAndWait(() -> {
                    if (actionFor("表示") == null || actionFor("お気に入り") == null) return;
                    var menu = nodeWithDescription(LIBRARY_MENU);
                    if (menu == null || !closed.get().equals(menu.getBoundsInRoot())) {
                        throw new AssertionError("The title bar menu moved when the menu opened");
                    }
                    for (String label : List.of("再生エンジン", "設定・管理", "ウィンドウ", "最小化", "最大化", "元のサイズに戻す", "アプリを閉じる")) {
                        if (actionFor(label) != null) throw new AssertionError("Unexpected library menu action " + label);
                    }
                    ready.set(true);
                });
                if (ready.get()) {
                    System.out.println("WINDOWS_LIBRARY_MENU_OK");
                    return;
                }
                Thread.sleep(80);
            }
            throw new AssertionError("Library menu did not expose view and favorites");
        }

        void checkSourceErrors(Path library) throws Exception {
            click("表示");
            click("接続先（1）");
            String timeout = "スキャンがタイムアウトしました";
            String denied = "アクセスが拒否されました";
            awaitText(timeout, denied);
            try (var db = DriverManager.getConnection("jdbc:sqlite:" + library);
                 var sql = db.createStatement()) {
                sql.executeUpdate("UPDATE scan_sources SET last_error='アクセスが拒否されました'");
                awaitText(denied, timeout);
                sql.executeUpdate("UPDATE scan_sources SET last_error=NULL,last_success_ms=1000");
                awaitText("接続成功歴あり", denied);
            }
            System.out.println("SOURCE_ERRORS_OK timeout -> denied -> restored");
        }

        private void awaitText(String expected, String absent) throws Exception {
            // The library refreshes its sources every 15 seconds.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(22);
            while (System.nanoTime() < deadline) {
                pump();
                var text = new StringBuilder();
                EventQueue.invokeAndWait(() -> {
                    for (var root : roots) collectText(root.getSemanticsOwner().getRootSemanticsNode(), text);
                });
                if (text.indexOf(expected) >= 0 && text.indexOf(absent) < 0) return;
                Thread.sleep(150);
            }
            throw new AssertionError("Expected source status: " + expected);
        }

        private static void collectText(SemanticsNode node, StringBuilder result) {
            var key = SemanticsProperties.INSTANCE.getText();
            if (node.getConfig().contains(key))
                node.getConfig().get(key).forEach(piece -> result.append(piece.getText()).append('\n'));
            for (var child : node.getChildren()) collectText(child, result);
        }

        private void checkGridScroll() throws Exception {
            click(LIBRARY_MENU);
            awaitText("item0001", "item0719");
            for (int index : new int[]{718, 0, 718, 0, 718, 0}) {
                pump();
                EventQueue.invokeAndWait(() -> {
                    for (var root : roots) {
                        if (scrollGrid(root.getSemanticsOwner().getRootSemanticsNode(), index)) return;
                    }
                    throw new AssertionError("Library grid not scrollable");
                });
                if (index == 0) awaitText("item0001", "item0719");
                else awaitText("item0719", "item0001");
            }
            System.out.println("GRID_SCROLL_OK rows=719 roundTrips=3");
        }

        private static boolean scrollGrid(SemanticsNode node, int index) {
            var key = SemanticsActions.INSTANCE.getScrollToIndex();
            if (node.getConfig().contains(key)) {
                var text = new StringBuilder();
                collectText(node, text);
                var scroll = node.getConfig().get(key).getAction();
                if (scroll != null && text.indexOf("item0") >= 0) return scroll.invoke(index);
            }
            for (var child : node.getChildren()) if (scrollGrid(child, index)) return true;
            return false;
        }

        void measureMenu(JdbcLibraryStore db) throws Exception {
            Thread.sleep(800);
            boolean passed = true;
            var os = (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            for (String phase : List.of("warmup", "before", "load", "after")) {
                var running = new java.util.concurrent.atomic.AtomicBoolean(phase.equals("load"));
                var scans = CompletableFuture.supplyAsync(() -> {
                    int count = 0;
                    try {
                        while (running.get()) reconcileRows(db, ++count);
                    } catch (Exception e) {
                        throw new CompletionException(e);
                    }
                    return count;
                });
                var times = new long[phase.equals("warmup") ? 6 : 40];
                var close = new long[times.length / 2];
                var open = new long[times.length / 2];
                long startMs = System.currentTimeMillis();
                long start = System.nanoTime(), cpu = os.getProcessCpuTime();
                try {
                    for (int i = 0; i < times.length; i++) {
                        boolean opening = i % 2 == 1;
                        long before = System.nanoTime();
                        click("表示");
                        var visible = new AtomicReference<Boolean>();
                        do {
                            pump();
                            EventQueue.invokeAndWait(() -> visible.set(actionFor("お気に入り") != null));
                            if (System.nanoTime() - before > TimeUnit.SECONDS.toNanos(3))
                                throw new AssertionError("View section did not toggle");
                            if (visible.get() != opening) Thread.sleep(8);
                        } while (visible.get() != opening);
                        times[i] = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before);
                        (opening ? open : close)[i / 2] = times[i];
                        Thread.sleep(180);
                    }
                } finally {
                    running.set(false);
                    scans.get(10, TimeUnit.SECONDS);
                }
                double usage = 100.0 * (os.getProcessCpuTime() - cpu) / (System.nanoTime() - start) / os.getAvailableProcessors();
                if (phase.equals("load") && scans.join() == 0) throw new AssertionError("No full scans");
                Arrays.sort(times);
                long p95 = sortedP95(times);
                long max = times[times.length - 1];
                Arrays.sort(open);
                Arrays.sort(close);
                System.out.printf(java.util.Locale.ROOT,
                        "%s scans=%d p95Ms=%d maxMs=%d openP95Ms=%d closeP95Ms=%d processCpuPct=%.2f pid=%d startMs=%d endMs=%d%n",
                        phase, scans.join(), p95, max, sortedP95(open), sortedP95(close), usage,
                        ProcessHandle.current().pid(), startMs, System.currentTimeMillis());
                if (!phase.equals("warmup") && (p95 > 250 || max >= 1000)) passed = false;
            }
            if (!passed) throw new AssertionError("Menu latency exceeded M2 limits");
        }

        private static long sortedP95(long[] times) {
            return times[(int) Math.ceil(0.95 * times.length) - 1];
        }

        private Canvas playerCanvas() {
            var canvases = new java.util.ArrayList<Canvas>();
            collectMpvCanvases(window.getContentPane(), canvases);
            if (canvases.size() != 1) throw new IllegalStateException("Expected one embedded mpv Canvas");
            return canvases.get(0);
        }

        private void checkSizeAndVolume() throws Exception {
            var holder = new AtomicReference<Canvas>();
            EventQueue.invokeAndWait(() -> holder.set(playerCanvas()));
            var video = holder.get();
            int start = video.getWidth();
            click("再生欄を縮小");
            pump();
            if (video.getWidth() >= start) throw new AssertionError("Menu shrink failed");
            click("標準");
            pump();
            if (video.getWidth() != start) throw new AssertionError("Menu reset failed");
            double initial = Double.parseDouble(field(readState(false), "volume"));
            int delta = initial >= 5 ? 1 : -1;
            for (int direction : new int[]{delta, -delta}) {
                EventQueue.invokeAndWait(() -> video.dispatchEvent(new MouseWheelEvent(video,
                        MouseEvent.MOUSE_WHEEL, System.currentTimeMillis(), MouseEvent.SHIFT_DOWN_MASK,
                        20, 20, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, direction)));
                Thread.sleep(250);
                double actual = Double.parseDouble(field(readState(false), "volume"));
                double expected = direction == delta ? initial - delta * 5 : initial;
                if (Math.abs(actual - expected) > .1) throw new AssertionError("Unexpected volume " + actual);
            }
            System.out.println("MENU_SIZE_AND_VOLUME_OK");
        }

        void openTrackMenu() throws Exception {
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < deadline) {
                var osd = awaitOsd();
                nativePointer(osd, osd.logicalWidth() - 31, 29, true);
                pump();
                Thread.sleep(130);
                pump();
                var labelsReady = new AtomicReference<>(false);
                EventQueue.invokeAndWait(() -> labelsReady.set(TRACK_LABELS.stream().allMatch(label -> actionFor(label) != null)));
                if (labelsReady.get()) return;
                click(MENU);
                Thread.sleep(150);
            }
            throw new IllegalStateException("The playback menu did not expose all five distinct track entries");
        }

        void select(String label) throws Exception {
            if (nativeMenu) {
                boolean audio = label.equals(AUDIO_MAIN) || label.equals(AUDIO_COMMENTARY);
                int row = switch (label) {
                    case AUDIO_MAIN, SUBTITLE_OFF -> 0;
                    case AUDIO_COMMENTARY, SUBTITLE_MAIN -> 1;
                    case SUBTITLE_COMMENTARY -> 2;
                    default -> throw new IllegalArgumentException("Unknown native menu row");
                };
                var osd = awaitOsd();
                // Layout units from the same packaged overlay. The AWT listener scales
                // Canvas coordinates to the OSD raster before forwarding frameflow-pointer.
                nativePointer(osd, osd.logicalWidth() - (audio ? 144 : 105), osd.logicalHeight() - 45, false);
                int closedRegions = regions(readState(false));
                nativePointer(osd, osd.logicalWidth() - (audio ? 144 : 105), osd.logicalHeight() - 45, true);
                int rows = audio ? 2 : 3;
                if (regions(readState(false)) != closedRegions + rows) {
                    throw new IllegalStateException("The native overlay menu did not expose its track rows");
                }
                double y = osd.logicalHeight() - 70 - rows * 28 - 8 + 4 + 14 + row * 28;
                nativePointer(osd, Math.max(12, osd.logicalWidth() - 258) + 28, y, true);
            } else {
                openTrackMenu();
                click(label);
            }
        }

        private record Osd(double logicalWidth, double logicalHeight) {}

        Osd awaitOsd() throws Exception {
            long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
            do {
                pump();
                if (children().size() == 1 && readState(false).get("osd-dimensions") instanceof JsonObject dimensions) {
                    double width = Double.parseDouble(field(dimensions, "w"));
                    double height = Double.parseDouble(field(dimensions, "h"));
                    double scale = Math.max(0.5, Math.min(2, Math.min(width / 480, height / 270)));
                    if (width / scale >= 260 && height / scale >= 185) return new Osd(width / scale, height / scale);
                }
                Thread.sleep(100);
            } while (System.nanoTime() < deadline);
            throw new IllegalStateException("No usable native OSD dimensions in the hidden player");
        }

        private static int regions(JsonObject state) {
            if (!(state.get("user-data/frameflow-controls") instanceof JsonObject controls) ||
                    !"true".equals(field(controls, "visible")) || !field(controls, "error").isEmpty()) {
                throw new IllegalStateException("Native overlay did not report a visible and healthy menu");
            }
            return Integer.parseInt(field(controls, "regions"));
        }

        private void nativePointer(Osd osd, double logicalX, double logicalY, boolean click) throws Exception {
            EventQueue.invokeAndWait(() -> {
                ensureHidden();
                var canvas = playerCanvas();
                int x = (int) Math.round(logicalX * canvas.getWidth() / osd.logicalWidth());
                int y = (int) Math.round(logicalY * canvas.getHeight() / osd.logicalHeight());
                var listener = Arrays.stream(canvas.getMouseListeners())
                        .filter(candidate -> candidate instanceof MouseAdapter &&
                                candidate.getClass().getName().startsWith("jp.local.smbvideo.playback.MpvVideoPlayerKt$"))
                        .map(MouseAdapter.class::cast).findFirst().orElseThrow();
                long now = System.currentTimeMillis();
                listener.mouseMoved(new MouseEvent(canvas, MouseEvent.MOUSE_MOVED, now, 0, x, y, x, y, 0, false, 0));
                if (click) {
                    listener.mousePressed(new MouseEvent(canvas, MouseEvent.MOUSE_PRESSED, now, 0, x, y, x, y, 1, false, 1));
                    listener.mouseReleased(new MouseEvent(canvas, MouseEvent.MOUSE_RELEASED, now, 0, x, y, x, y, 1, false, 1));
                }
            });
            Thread.sleep(150);
        }

        private static void collectMpvCanvases(Component component, List<Canvas> canvases) {
            if (component instanceof Canvas canvas && Arrays.stream(canvas.getMouseListeners()).anyMatch(listener ->
                    listener.getClass().getName().startsWith("jp.local.smbvideo.playback.MpvVideoPlayerKt$"))) {
                canvases.add(canvas);
            }
            if (component instanceof Container container) {
                for (var child : container.getComponents()) collectMpvCanvases(child, canvases);
            }
        }

        private Function0<Boolean> actionFor(String label) {
            for (var root : roots) {
                var found = findAction(root.getSemanticsOwner().getRootSemanticsNode(), label, null);
                if (found != null) return found;
            }
            return null;
        }

        private SemanticsNode nodeWithDescription(String label) {
            for (var root : roots) {
                var match = findDescription(root.getSemanticsOwner().getRootSemanticsNode(), label);
                if (match != null) return match;
            }
            return null;
        }

        private static SemanticsNode findDescription(SemanticsNode node, String label) {
            var description = SemanticsProperties.INSTANCE.getContentDescription();
            var config = node.getConfig();
            if (config.contains(description) && config.get(description).contains(label)) return node;
            for (var child : node.getChildren()) {
                var match = findDescription(child, label);
                if (match != null) return match;
            }
            return null;
        }

        private static Function0<Boolean> findAction(SemanticsNode node, String label, Function0<Boolean> parentAction) {
            var config = node.getConfig();
            var click = SemanticsActions.INSTANCE.getOnClick();
            var text = SemanticsProperties.INSTANCE.getText();
            var description = SemanticsProperties.INSTANCE.getContentDescription();
            var action = config.contains(click) ? config.get(click).getAction() : parentAction;
            if (action != null && ((config.contains(text) && config.get(text).stream().anyMatch(piece -> label.equals(piece.getText()))) ||
                    (config.contains(description) && config.get(description).contains(label)))) return action;
            for (var child : node.getChildren()) {
                var found = findAction(child, label, action);
                if (found != null) return found;
            }
            return null;
        }

        private static void ensureHidden() {
            if (Arrays.stream(Window.getWindows()).anyMatch(window -> window.isVisible() || window.isFocused())) {
                throw new IllegalStateException("A probe window became visible or focused");
            }
        }

        private void pump() throws Exception {
            EventQueue.invokeAndWait(() -> {
                ensureHidden();
                window.validate();
                var graphics = image.createGraphics();
                try { window.getContentPane().paint(graphics); }
                finally { graphics.dispose(); }
            });
            if (renderFailure.get() != null) throw new IllegalStateException("Hidden Compose render failed", renderFailure.get());
        }

        JsonObject awaitTrack(String property, String expected) throws Exception {
            long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
            do {
                var state = readTrackState();
                if (expected.equals(field(state, property)) && "false".equals(field(state, "pause"))) return state;
                pump();
                Thread.sleep(80);
            } while (System.nanoTime() < deadline);
            throw new IllegalStateException("Cannot confirm " + property + "=" + expected + " during playback");
        }

        JsonObject readTrackState() throws Exception { return readState(true); }

        private JsonObject readState(boolean tracksOnly) throws Exception {
            var players = children();
            if (players.size() != 1) throw new IllegalStateException("Expected one owned mpv player");
            long actualId = players.get(0).pid();
            if (playerId != 0 && playerId != actualId) throw new IllegalStateException("Player changed during track selection");
            playerId = actualId;
            var command = new java.util.ArrayList<>(List.of("pwsh", "-NoProfile", "-NonInteractive", "-File",
                    Path.of("scripts", "Get-MpvTestState.ps1").toRealPath().toString(),
                    "-ProcessId", Long.toString(playerId), "-OwnerProcessId", Long.toString(ProcessHandle.current().pid())));
            if (tracksOnly) command.add("-TrackSelectionOnly");
            var helper = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            try (var stream = helper.getInputStream()) {
                var output = CompletableFuture.supplyAsync(() -> {
                    try { return stream.readAllBytes(); }
                    catch (java.io.IOException error) { throw new CompletionException(error); }
                });
                if (!helper.waitFor(6, TimeUnit.SECONDS) || helper.exitValue() != 0) {
                    throw new IllegalStateException("Could not read the owned mpv track state");
                }
                var result = (JsonObject) Json.Default.parseToJsonElement(
                        new String(output.get(1, TimeUnit.SECONDS), StandardCharsets.UTF_8));
                if (!Long.toString(playerId).equals(field(result, "ProcessId"))) {
                    throw new IllegalStateException("Track state came from a different mpv process");
                }
                return result;
            } finally {
                if (helper.isAlive()) helper.destroyForcibly();
            }
        }

        private List<ProcessHandle> children() {
            try (var children = ProcessHandle.current().children()) {
                return children.filter(ProcessHandle::isAlive).filter(child -> child.info().command()
                        .map(path -> path.equalsIgnoreCase(mpv.toString())).orElse(false)).toList();
            }
        }

        @Override public void close() throws Exception {
            if (window != null) EventQueue.invokeAndWait(window::dispose);
            long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
            while (!children().isEmpty() && System.nanoTime() < deadline) Thread.sleep(50);
            if (!children().isEmpty()) throw new IllegalStateException("Owned mpv child still running");
            System.out.println("CHILD_CLEANUP OK");
        }
    }
}
