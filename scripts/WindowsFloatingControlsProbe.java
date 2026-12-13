import androidx.compose.ui.awt.ComposeWindow;
import jp.local.smbvideo.DesktopMainKt;
import jp.local.smbvideo.data.JdbcLibraryStore;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.*;
import java.sql.DriverManager;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static java.awt.event.MouseEvent.*;

/** Drives only components of this JVM. Requires an interactive Windows desktop. */
class WindowsFloatingControlsProbe {
    private static final String BAR = "frameflow-grip", BUTTONS = "frameflow-controls";
    private static ComposeWindow frame;
    private static volatile boolean closing;

    public static void main(String[] args) throws Exception {
        var home = Path.of(System.getProperty("user.home")).toRealPath();
        var scratch = Path.of("composeApp/build/verification").toRealPath();
        try (var contents = Files.list(home)) {
            if (!home.getParent().getParent().equals(scratch) || contents.findAny().isPresent())
                throw new IllegalArgumentException("Expected a fresh isolated home");
        }
        if (args.length != 0) {
            var video = home.resolveSibling("silent.mp4");
            var db = home.resolve(".frameflow/library.db");
            new JdbcLibraryStore(db.toString(), null, null);
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + db);
                 var insert = connection.prepareStatement("""
                    INSERT INTO videos(id,source_id,fingerprint,title,uri,path,size_bytes,duration_ms,genres)
                    VALUES('clip','demo','clip','春の海辺を歩く　夕暮れの遊歩道と遠くに見える灯台の記録（字幕付き）.mp4',?,'silent.mp4',?,90000,'OTHER')
                    """)) {
                insert.setString(1, video.toString());
                insert.setLong(2, Files.size(video));
                insert.executeUpdate();
                var next = home.resolveSibling("second.mp4");
                Files.copy(video, next);
                try (var second = connection.prepareStatement("""
                    INSERT INTO videos(id,source_id,fingerprint,title,uri,path,size_bytes,duration_ms,genres)
                    VALUES('second','demo','second','海辺の朝.mp4',?,'second.mp4',?,90000,'OTHER')
                    """)) {
                    second.setString(1, next.toString());
                    second.setLong(2, Files.size(next));
                    second.executeUpdate();
                }
                connection.createStatement().executeUpdate("INSERT INTO app_preferences(key,enabled) VALUES('thumbnails',0),('history',0)");
            }
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (closing && !frame.isDisplayable()) System.out.println("WINDOWS_FLOATING_CONTROLS_OK");
        }));
        var driver = new Thread(() -> {
            try {
                exercise(args.length != 0);
                Thread.sleep(10000);
                throw new AssertionError("Close did not exit the application");
            } catch (Throwable failure) {
                failure.printStackTrace();
                System.exit(1);
            }
        }, "floating-controls-probe");
        driver.start();
        DesktopMainKt.main(new String[0]);
    }

    private static <T> T edt(Callable<T> task) throws Exception {
        var result = new FutureTask<>(task);
        EventQueue.invokeLater(result);
        return result.get(15, TimeUnit.SECONDS);
    }

    // Require several consecutive matches to exclude intermediate WM_SIZE/Compose states.
    private static void await(String step, BooleanSupplier test) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        int matches = 0;
        do {
            matches = edt(test::getAsBoolean) ? matches + 1 : 0;
            if (matches >= 4) {
                System.out.println("PASS " + step);
                return;
            }
            Thread.sleep(80);
        } while (System.nanoTime() < deadline);
        throw new AssertionError(step + " timed out. " + edt(() -> frame == null ? "No frame" :
                frame.getBounds() + " state=" + frame.getExtendedState() + " grip=" + overlay(BAR)
                        + " buttons=" + overlay(BUTTONS) + " video=" + canvas(frame)));
    }

    private static JWindow overlay(String name) {
        return Arrays.stream(frame.getOwnedWindows()).filter(w -> w.isShowing() && name.equals(w.getName()))
                .map(JWindow.class::cast).findFirst().orElse(null);
    }

    private static boolean aligned() {
        var client = frame.getContentPane();
        var grip = overlay(BAR);
        var buttons = overlay(BUTTONS);
        if (!client.isShowing() || grip == null || buttons == null) return false;
        var p = client.getLocationOnScreen();
        int left = client.getWidth() >= 720 ? 344 : 96;
        return grip.getWidth() >= 100 && !buttons.getFocusableWindowState() && !grip.getFocusableWindowState()
                && buttons.getBounds().equals(new Rectangle(p.x + client.getWidth() - 120, p.y, 120, 24))
                && grip.getBounds().equals(new Rectangle(p.x + left, p.y, client.getWidth() - left - 184, 24));
    }

    private static void titleKey(int code, int mods) throws Exception {
        edt(() -> {
            var manager = KeyboardFocusManager.getCurrentKeyboardFocusManager();
            var target = manager.getFocusOwner();
            if (target == null || !frame.isFocused()) throw new AssertionError("Test frame lost focus");
            for (int id : new int[]{KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED})
                manager.dispatchEvent(new KeyEvent(target, id, System.currentTimeMillis(), mods, code, KeyEvent.CHAR_UNDEFINED));
            return null;
        });
    }

    private static void titleChecks(Rectangle normal) throws Exception {
        edt(() -> { frame.toFront(); frame.requestFocus(); return null; });
        await("foreground", () -> frame.isFocused());
        var narrow = new Rectangle(normal.x, normal.y, 410, 510);
        edt(() -> { frame.setBounds(narrow); return null; });
        await("narrow", () -> aligned() && narrow.equals(frame.getBounds()));
        titleKey(KeyEvent.VK_F, CTRL_DOWN_MASK);
        Thread.sleep(600);
        gesture(BAR, 10, 12, 40, 36, 1);
        narrow.translate(40, 36);
        await("drag with narrow search", () -> aligned() && narrow.equals(frame.getBounds()));
        titleKey(KeyEvent.VK_ESCAPE, 0);
        edt(() -> { frame.setBounds(normal); return null; });
        await("restore test width", () -> aligned() && normal.equals(frame.getBounds()));
        edt(() -> {
            Component t = SwingUtilities.getDeepestComponentAt(overlay(BAR), 40, 10);
            while (t.getMouseListeners().length == 0) t = t.getParent();
            var pt = t.getLocationOnScreen();
            for (int id : new int[]{MOUSE_PRESSED,MOUSE_RELEASED})
                t.dispatchEvent(new MouseEvent(t, id, System.currentTimeMillis(), id == MOUSE_PRESSED ? BUTTON3_DOWN_MASK : 0,
                    40, 10, pt.x + 40, pt.y + 10, 1, id == MOUSE_RELEASED, BUTTON3));
            return null;
        });

        await("right click menu", () -> Arrays.stream(frame.getOwnedWindows()).anyMatch(w -> w.isShowing() && w.getHeight() > 100));
        edt(() -> {
            var dlg = Arrays.stream(frame.getOwnedWindows()).filter(w -> w.isShowing() && w.getHeight() > 100).findFirst().orElseThrow();
            int pinX = overlay(BAR).getX() - dlg.getX() + 66;
            Component t = SwingUtilities.getDeepestComponentAt(dlg, pinX, 75);
            while (t.getMouseListeners().length == 0) t = t.getParent();
            var p = dlg.getLocationOnScreen();
            p.translate(pinX, 75);
            for (int id : new int[]{MOUSE_MOVED, MOUSE_PRESSED, MOUSE_RELEASED, MOUSE_CLICKED})
                mouse(t, id, p, 1);
            return null;
        });
        await("pin from real context menu", () -> frame.isAlwaysOnTop() && frame.isFocused());
        titleKey(KeyEvent.VK_P, CTRL_DOWN_MASK | SHIFT_DOWN_MASK);
        await("pinned compact", () -> aligned() && frame.getWidth()==560 && frame.isAlwaysOnTop());
        titleKey(KeyEvent.VK_P, CTRL_DOWN_MASK | SHIFT_DOWN_MASK);
        await("pinned restore", () -> aligned() && normal.equals(frame.getBounds()) && frame.isAlwaysOnTop());
        titleKey(KeyEvent.VK_T, CTRL_DOWN_MASK | SHIFT_DOWN_MASK);
        await("unpinned", () -> !frame.isAlwaysOnTop());
    }

    private static void exercise(boolean playback) throws Exception {
        await("initial geometry", () -> {
            frame = Arrays.stream(Window.getWindows()).filter(w -> w instanceof ComposeWindow && w.isShowing())
                    .map(ComposeWindow.class::cast).findFirst().orElse(null);
            return frame != null && frame.isUndecorated() && aligned();
        });
        var resized = edt(() -> {
            var screen = frame.getGraphicsConfiguration().getBounds();
            var bounds = new Rectangle(screen.x + 40, screen.y + 40, 932, 648);
            frame.setBounds(bounds);
            return bounds;
        });
        await("resize", () -> aligned() && resized.equals(frame.getBounds()));
        titleChecks(resized);
        gesture(BAR, 80, 9, 43, 27, 1);
        resized.translate(43, 27);
        await("title bar left drag", () -> aligned() && resized.equals(frame.getBounds()));
        gesture(BAR, edt(() -> overlay(BAR).getWidth() - 24), 12, -15, 10, 1);
        resized.translate(-15, 10);
        await("title bar right drag", () -> aligned() && resized.equals(frame.getBounds()));
        for (var name : new String[]{BAR, BUTTONS}) {
            for (boolean maximize : new boolean[]{true, false}) {
                if (name.equals(BAR)) gesture(BAR, 80, 9, 0, 0, 2);
                else gesture(BUTTONS, 60, 18, 0, 0, 1);
                await(name + (maximize ? " maximize" : " restore"), () -> aligned() &&
                        (maximize ? (frame.getExtendedState() & Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH
                                && frame.getWidth() > resized.width
                                : frame.getExtendedState() == Frame.NORMAL && frame.getBounds().equals(resized)));
            }
        }
        gesture(BUTTONS, 60, 18, 0, 0, 1);
        await("maximize before drag", () -> aligned() && frame.getExtendedState() == Frame.MAXIMIZED_BOTH);
        var expectedX = edt(() -> frame.getX() + 105 - (overlay(BAR).getX() - frame.getX() + 80) *
                resized.width / frame.getWidth() + overlay(BAR).getX() - frame.getX());
        gesture(BAR, 80, 9, 25, 68, 1);
        await("restore by dragging title bar", () -> aligned() && frame.getExtendedState() == Frame.NORMAL
                && frame.getSize().equals(resized.getSize())
                && Math.abs(frame.getX() - expectedX) <= 2);
        edt(() -> { frame.setBounds(resized); return null; });
        await("return to test bounds", () -> aligned() && resized.equals(frame.getBounds()));
        gesture(BUTTONS, 20, 18, 0, 0, 1);
        await("minimize", () -> (frame.getExtendedState() & Frame.ICONIFIED) != 0
                && overlay(BAR) == null && overlay(BUTTONS) == null);
        edt(() -> { frame.setExtendedState(Frame.NORMAL); return null; });
        await("redisplay", () -> aligned() && frame.getExtendedState() == Frame.NORMAL && resized.equals(frame.getBounds()));
        if (playback) {
            System.out.println("SCALE " + frame.getGraphicsConfiguration().getDefaultTransform().getScaleX());
            videoChecks(resized);
            if (Boolean.getBoolean("frameflow.twoScreens")) secondDisplay(resized);
        }
        closing = true;
        gesture(BUTTONS, 100, 18, 0, 0, 1);
    }

    private static Canvas canvas(Container root) {
        for (var child : root.getComponents()) {
            if (child instanceof Canvas c && c.isShowing() && Arrays.stream(c.getMouseListeners())
                    .anyMatch(l -> l.getClass().getName().startsWith("jp.local.smbvideo.playback.MpvVideoPlayerKt$"))) return c;
            if (child instanceof Container nested) {
                var found = canvas(nested);
                if (found != null) return found;
            }
        }
        return null;
    }


    private static Rectangle videoBounds(){
        var v=canvas(frame);
        return new Rectangle(v.getLocationOnScreen(),v.getSize());
    }

    // Only aggregate anonymous streak metrics from this visible test window. No image files.
    private static int measure(Robot robot, Rectangle region, Rectangle current, String phase, int step) {
        var image=robot.createScreenCapture(region);
        try {
            int w=image.getWidth(),h=image.getHeight();
            int[] rows=new int[w], colRuns=new int[w];
            int hor=0,ver=0,hY=0,vX=0,pixels=0;
            for(int y=0; y<h; y++){
                image.getRGB(0,y,w,1,rows,0,w);
                int run=0;
                for(int x=0;x<w;x++){
                    int rgb=rows[x];
                    if((rgb&255)>231 && ((rgb>>8)&255)>231 && ((rgb>>16)&255)>231){
                        pixels++;
                        if(++run>hor){ hor=run; hY=y; }
                        if(++colRuns[x]>ver){ ver=colRuns[x]; vX=x; }
                    } else {run=0; colRuns[x]=0;}
                }
            }
            if (hor>=60 || ver>=60) {
                System.out.printf("STREAK %s %d h=%d y=%d v=%d x=%d pixels=%d size=%dx%d%n",
                    phase,step,hor,region.y+hY-current.y,ver,region.x+vX-current.x,pixels,current.width,current.height);
                return 1;
            }
            return 0;
        } finally { image.flush(); }
    }

    private static void diagnoseDrag() throws Exception {
        var robot = new Robot();
        var start = edt(() -> {
            frame.setAlwaysOnTop(true);
            frame.toFront();
            return videoBounds();
        });
        var region=new Rectangle(start.x-150,start.y-110,start.width+175,start.height+134);
        region=region.intersection(edt(() -> new Rectangle(frame.getLocationOnScreen(),frame.getSize())));
        var target=edt(() -> canvas(frame));
        var point=new Point(start.x+24,start.y+10);
        await("synthetic green frame",()->{
            var c=robot.getPixelColor(start.x+3*start.width/4,start.y+start.height/4);
            return c.getGreen()>120 && c.getRed()<90 && c.getBlue()<90;
        });
        int before=0,moving=0,after=0,moves=0;
        for(int n=0;n<12;n++) {before+=measure(robot,region,start,"before",n);Thread.sleep(15);}
        var prev=start;
        for(int cycle=0;cycle<3;cycle++){
            final int axis=cycle;
            edt(()->{mouse(target,MOUSE_MOVED,point,0);mouse(target,MOUSE_PRESSED,point,1);return null;});
            for(int n=1;n<=66;n++){
                int k=n<=33?n:66-n;
                int dx=axis==1?0:-4*k,dy=axis==0?0:-3*k;
                if(n==1){dx*=2;dy*=2;}
                point.setLocation(start.x+24+dx,start.y+10+dy);
                var current=edt(()->{mouse(target,MOUSE_DRAGGED,point,0);return videoBounds();});
                if(!prev.equals(current)) moves++;
                prev=current;
                Thread.sleep(6);
                moving+=measure(robot,region,current,"drag"+cycle,n);
            }
            edt(()->{mouse(target,MOUSE_RELEASED,point,1);return null;});
            Thread.sleep(180);
            for(int n=0;n<12;n++) {after+=measure(robot,region,edt(()->videoBounds()),"after"+cycle,n);Thread.sleep(15);}
            await("round-trip "+cycle,()->videoBounds().equals(start));
        }
        System.out.printf("DRAG_METRICS before=%d/12 moving=%d/198 after=%d/36 geometryChanges=%d%n",before,moving,after,moves);
        edt(()->{frame.setAlwaysOnTop(false);return null;});
        if(before+moving+after!=0) throw new AssertionError("Unexpected white line in drag fixture");
        if(moves<150)throw new AssertionError("Too few geometry changes");
    }

    private static void checkPixels(String stage) throws Exception {
        if (!Boolean.getBoolean("frameflow.twoScreens")) return;
        var robot = new Robot();
        await(stage, () -> {
            var surface = canvas(frame);
            if (surface == null) return false;
            var rectangle = surface.getBounds();
            rectangle.setLocation(surface.getLocationOnScreen());
            int width = Math.min(rectangle.width, rectangle.height * 16 / 9);
            int height = Math.min(rectangle.height, rectangle.width * 9 / 16);
            int centerX = rectangle.x + rectangle.width / 2, centerY = rectangle.y + rectangle.height / 2;
            var red = robot.getPixelColor(centerX - width / 4, centerY - height / 4);
            var green = robot.getPixelColor(centerX + width / 4, centerY - height / 4);
            var blue = robot.getPixelColor(centerX - width / 4, centerY + height / 4);
            var yellow = robot.getPixelColor(centerX + width / 4, centerY + height / 4);
            return red.getRed() > 140 && red.getGreen() < 75 && red.getBlue() < 75
                    && green.getGreen() > 140 && green.getRed() < 75 && green.getBlue() < 75
                    && blue.getBlue() > 140 && blue.getRed() < 75 && blue.getGreen() < 75
                    && yellow.getRed() > 140 && yellow.getGreen() > 140 && yellow.getBlue() < 75;
        });
    }

    private static void secondDisplay(Rectangle resized) throws Exception {
        var secondary = edt(() -> Arrays.stream(GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices())
                .map(GraphicsDevice::getDefaultConfiguration).map(GraphicsConfiguration::getBounds)
                .filter(bounds -> !bounds.equals(frame.getGraphicsConfiguration().getBounds()))
                .findFirst().orElse(null));
        if (secondary == null) throw new AssertionError("Two connected screens required for the follow-up");
        var moved = new Rectangle(secondary.x + 60, secondary.y + 60, resized.width, resized.height);
        edt(() -> { frame.setBounds(moved); return null; });
        await("move library window to second screen", () -> aligned() && frame.getBounds().equals(moved)
                && frame.getGraphicsConfiguration().getBounds().equals(secondary));
        checkPixels("video after moving library window");
        diagnoseDrag();
        videoKey(KeyEvent.VK_F);
        await("fullscreen on second screen", () -> frame.isAlwaysOnTop() && frame.getBounds().equals(secondary));
        checkPixels("fullscreen video output on second screen");
        videoKey(KeyEvent.VK_ESCAPE);
        await("restore on second screen", () -> !frame.isAlwaysOnTop() && aligned() && frame.getBounds().equals(moved));
        checkPixels("restored video on second screen");
        var movedSurface = edt(() -> canvas(frame).getLocationOnScreen());
        gesture(null, 24, 10, -35, -20, 1);
        movedSurface.translate(-35, -20);
        await("drag restored floating video", () -> canvas(frame) != null && movedSurface.equals(canvas(frame).getLocationOnScreen()));
        checkPixels("video output after second-screen drag");
    }

    private static boolean favorite() {
        return favorite("clip");
    }

    private static boolean favorite(String id) {
        var db = Path.of(System.getProperty("user.home"), ".frameflow/library.db");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + db);
             var query = connection.prepareStatement("SELECT favorite FROM videos WHERE id=?")) {
            query.setString(1, id);
            try (var result = query.executeQuery()) { return result.next() && result.getInt(1) == 1; }
        } catch (java.sql.SQLException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void checkHeader() throws Exception {
        var bounds = edt(() -> { frame.setAlwaysOnTop(true); frame.toFront(); return videoBounds(); });
        double scale = Math.min(bounds.width / 480.0, bounds.height / 270.0);
        var point = new Point(bounds.x + 26, bounds.y + 18);
        edt(() -> { mouse(canvas(frame), MOUSE_MOVED, point, 0); return null; });
        Thread.sleep(750);
        gesture(null, bounds.width - (int)(70 * scale), (int)(29 * scale), 0, 0, 1);
        await("favorite from floating header", WindowsFloatingControlsProbe::favorite);
        videoKey(KeyEvent.VK_S);
        await("favorite keyboard toggle", () -> !favorite());
    }

    private static void wheel(int modifiers, int direction) throws Exception {
        edt(() -> {
            var video = canvas(frame);
            video.dispatchEvent(new MouseWheelEvent(video, MouseEvent.MOUSE_WHEEL, System.currentTimeMillis(),
                modifiers, video.getWidth()/2, video.getHeight()/2, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, direction));
            return null;
        });
    }

    private static void assertCurrent(String step, String id) throws Exception {
        // Only the active item receives S. Check the isolated database and undo the toggle.
        Thread.sleep(850);
        videoKey(KeyEvent.VK_S);
        await(step, () -> favorite(id));
        videoKey(KeyEvent.VK_S);
        await("restore " + id, () -> !favorite(id));
    }

    private static boolean roundedVideo() {
        Component peer = canvas(frame);
        while (peer != null && peer.isLightweight()) peer = peer.getParent();
        if (peer == null) return false;
        var hwnd = com.sun.jna.Native.getComponentPointer(peer);
        var gdi = com.sun.jna.platform.win32.GDI32.INSTANCE;
        var region = gdi.CreateRectRgn(0,0,0,0);
        try {
            int type = com.sun.jna.Function.getFunction("user32", "GetWindowRgn").invokeInt(new Object[]{hwnd, region});
            var point = com.sun.jna.Function.getFunction("gdi32", "PtInRegion");
            return type == 3 && point.invokeInt(new Object[]{region, 0, 0}) == 0
                    && point.invokeInt(new Object[]{region, 3, 0}) != 0
                    && point.invokeInt(new Object[]{region, 0, 3}) != 0;
        } finally {
            gdi.DeleteObject(region);
        }
    }

    private static void checkResizeAndNavigation() throws Exception {
        var start = edt(() -> videoBounds());
        await("rounded native video", WindowsFloatingControlsProbe::roundedVideo);
        for (boolean right : new boolean[]{false, true}) for (boolean bottom : new boolean[]{false, true}) {
            int dx = right ? -48 : 48, dy = bottom ? -27 : 27;
            gesture(null, right ? start.width-5 : 5, bottom ? start.height-5 : 5, dx, dy, 1);
            await("fixed opposite corner " + right + "/" + bottom, () -> {
                var r = videoBounds();
                return Math.abs(r.width-start.width+48) <= 2 && Math.abs(r.height-start.height+27) <= 2
                    && Math.abs((right ? r.x-start.x : r.getMaxX()-start.getMaxX())) <= 2
                    && Math.abs((bottom ? r.y-start.y : r.getMaxY()-start.getMaxY())) <= 2 && roundedVideo();
            });
            var small = edt(() -> videoBounds());
            gesture(null, right ? small.width-5 : 5, bottom ? small.height-5 : 5, -dx, -dy, 1);
            await("restore from corner", () -> videoBounds().equals(start));
        }
        gesture(null, 5, 5, -48, -27, 1);
        await("resize corner", () -> {
            var r = videoBounds();
            return r.width > start.width + 35 && Math.abs(r.getMaxX()-start.getMaxX()) < 2 &&
                Math.abs(r.getMaxY()-start.getMaxY()) < 2 && Math.abs(r.height - r.width*9.0/16) < 2;
        });
        videoKey(KeyEvent.VK_0, InputEvent.CTRL_DOWN_MASK);
        await("reset corner", () -> start.equals(videoBounds()));
        wheel(InputEvent.CTRL_DOWN_MASK, -1);
        await("wheel enlarge", () -> videoBounds().width > start.width);
        videoKey(KeyEvent.VK_MINUS, InputEvent.CTRL_DOWN_MASK);
        await("key shrink", () -> start.equals(videoBounds()));
        wheel(InputEvent.CTRL_DOWN_MASK, 1);
        await("wheel shrink", () -> videoBounds().width < start.width);
        videoKey(KeyEvent.VK_EQUALS, InputEvent.CTRL_DOWN_MASK);
        await("key enlarge", () -> start.equals(videoBounds()));
        wheel(InputEvent.SHIFT_DOWN_MASK, 1);
        assertCurrent("volume wheel keeps current video", "clip");
        wheel(0, 1);
        assertCurrent("wheel next", "second");
        wheel(0, -1);
        assertCurrent("wheel previous", "clip");
        for (int dir : new int[]{1,-1}) {
            var r = edt(() -> videoBounds());
            double scale = Math.min(r.width / 480.0, r.height / 270.0);
            gesture(null, r.width/2 + dir*(int)Math.round(148*scale), r.height/2, 0, 0, 1);
            assertCurrent("video button " + dir, dir == 1 ? "second" : "clip");
        }
        videoKey(KeyEvent.VK_RIGHT, InputEvent.CTRL_DOWN_MASK);
        assertCurrent("key next", "second");
        videoKey(KeyEvent.VK_LEFT, InputEvent.CTRL_DOWN_MASK);
        assertCurrent("key previous", "clip");
    }

    private static void videoChecks(Rectangle normal) throws Exception {
        await("embedded mpv", () -> canvas(frame) != null && canvas(frame).getHeight() > 200 &&
                ProcessHandle.current().children().anyMatch(p -> p.info().command()
                        .map(s -> s.equalsIgnoreCase(System.getenv("FRAMEFLOW_MPV_PATH"))).orElse(false)));
        if (Boolean.getBoolean("frameflow.checkDragStreaks")) diagnoseDrag();
        checkPixels("initial floating video output");
        checkHeader();
        edt(() -> { frame.setAlwaysOnTop(false); return null; });
        for (boolean small : new boolean[]{true, false}) {
            Thread.sleep(650);
            var r = edt(() -> videoBounds());
            double scale = Math.min(r.width / 480.0, r.height / 270.0);
            gesture(null, r.width - (int)Math.round(105*scale), r.height - (int)Math.round(45*scale), 0, 0, 1);
            await("compact video " + small, () -> aligned() && frame.isAlwaysOnTop() == small &&
                    (small ? frame.getWidth() == 560 && frame.getHeight() == 520 : frame.getBounds().equals(normal)));
        }
        Thread.sleep(550);
        checkResizeAndNavigation();
        var before = edt(() -> canvas(frame).getLocationOnScreen());
        gesture(null, 24, 10, -70, -45, 1);
        before.translate(-70, -45);
        await("floating video drag", () -> canvas(frame) != null && before.equals(canvas(frame).getLocationOnScreen())
                && normal.equals(frame.getBounds()) && aligned());
        checkPixels("video output after drag");
        videoKey(KeyEvent.VK_E);
        await("in-window expansion", () -> aligned() && normal.equals(frame.getBounds())
                && canvas(frame) != null && canvas(frame).getWidth() > normal.width * .85);
        checkPixels("expanded video output");
        await("expanded video is rectangular", () -> !roundedVideo());
        videoKey(KeyEvent.VK_ESCAPE);
        await("collapse to floating video", () -> aligned() && canvas(frame) != null
                && before.equals(canvas(frame).getLocationOnScreen()));
        for (int i = 0; i < 2; i++) {
            for (int key : new int[]{KeyEvent.VK_F, KeyEvent.VK_ESCAPE}) {
                videoKey(key);
                if (key == KeyEvent.VK_F) await("fullscreen", () -> frame.isAlwaysOnTop() &&
                        frame.getBounds().equals(frame.getGraphicsConfiguration().getBounds()) &&
                        overlay(BAR) == null && overlay(BUTTONS) == null && canvas(frame) != null &&
                        canvas(frame).getSize().equals(frame.getSize()));
                else await("escape", () -> !frame.isAlwaysOnTop() && aligned() && normal.equals(frame.getBounds())
                        && canvas(frame) != null && before.equals(canvas(frame).getLocationOnScreen()));
                checkPixels(key == KeyEvent.VK_F ? "fullscreen video output" : "video output restored after escape");
            }
        }
    }

    private static void videoKey(int key) throws Exception {
        videoKey(key, 0);
    }

    private static void videoKey(int key, int modifiers) throws Exception {
        edt(() -> {
            var video = canvas(frame);
            var event = new KeyEvent(video, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), modifiers, key, KeyEvent.CHAR_UNDEFINED);
            KeyboardFocusManager.getCurrentKeyboardFocusManager().redispatchEvent(video, event);
            return null;
        });
    }

    private static void gesture(String name, int x, int y, int dx, int dy, int clicks) throws Exception {
        edt(() -> {
            Component target = name == null ? canvas(frame) : SwingUtilities.getDeepestComponentAt(overlay(name), x, y);
            while (target != null && target.getMouseListeners().length == 0) target = target.getParent();
            if (target == null) throw new AssertionError("No mouse target for " + name);
            System.out.println("Dispatch " + name + " to " + target.getClass().getName());
            var origin = target.getLocationOnScreen();
            origin.translate(x, y);
            mouse(target, MOUSE_MOVED, origin, 0);
            for (int count = 1; count <= clicks; count++) {
                mouse(target, MOUSE_PRESSED, origin, count);
                if (dx != 0 || dy != 0) {
                    origin.translate(dx, dy);
                    mouse(target, MOUSE_DRAGGED, origin, 0);
                }
                mouse(target, MOUSE_RELEASED, origin, count);
                if (dx == 0 && dy == 0) mouse(target, MOUSE_CLICKED, origin, count);
            }
            return null;
        });
    }

    private static void mouse(Component target, int id, Point screen, int count) {
        var p = target.getLocationOnScreen();
        int modifiers = id == MOUSE_PRESSED || id == MOUSE_DRAGGED ? BUTTON1_DOWN_MASK : 0;
        int button = id == MOUSE_DRAGGED || id == MOUSE_MOVED ? NOBUTTON : BUTTON1;
        target.dispatchEvent(new MouseEvent(target, id, System.currentTimeMillis(), modifiers,
                screen.x - p.x, screen.y - p.y, screen.x, screen.y, count, false, button));
    }
}
