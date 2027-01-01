// Display flags, DisplayManager construction and startActivityAsUser after scrcpy
// (https://github.com/Genymobile/scrcpy), Copyright (C) 2018 Genymobile,
// Copyright (C) 2018-2026 Romain Vimont, Apache License 2.0. Rewritten for still pictures.
package sh.omp.helper.server;

import android.annotation.SuppressLint;
import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.app.PictureInPictureParams;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Rational;
import android.view.Display;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@SuppressLint("PrivateApi,DiscouragedPrivateApi,WrongConstant")
final class VirtualScreen {

    private static final int FLAG_SUPPORTS_TOUCH = 1 << 6;
    private static final int FLAG_ROTATES_WITH_CONTENT = 1 << 7;
    private static final int FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    private static final int FLAG_TRUSTED = 1 << 10;
    private static final int FLAG_OWN_DISPLAY_GROUP = 1 << 11;
    private static final int FLAG_ALWAYS_UNLOCKED = 1 << 12;
    private static final int FLAG_TOUCH_FEEDBACK_DISABLED = 1 << 13;
    private static final int FLAG_OWN_FOCUS = 1 << 14;
    private static final int FLAG_STEAL_TOP_FOCUS_DISABLED = 1 << 16;

    private static final int DISPLAY_IME_POLICY_HIDE = 2;
    private static final int RECENT_WITH_EXCLUDED = 1;
    private static final int MOST_TASKS = 200;
    private static final long RESTART_MS = 1500;
    /** Android 11 lists and moves stacks of tasks where later versions have root tasks. */
    private static final boolean STACKS = Build.VERSION.SDK_INT < 31;

    /** The activity that shows this screen to the user in a small window. */
    private static String watcher;
    /** Tasks that were the user's before they came here. Android moves a running app's task instead of starting another. */
    private final Set<Integer> theirs = new HashSet<>();
    /**
     * The apps of those tasks. One that is only listed in the recent apps, as after a restart of the phone, starts as a
     * new task here and still goes on where the user left it: removed at the end, a browser loses its window of tabs (#47).
     */
    private final Set<String> theirApps = new HashSet<>();
    private boolean unsure;
    private VirtualDisplay display;
    private ImageReader reader;
    private HandlerThread frames;
    private final Object frameLock = new Object();
    private Image frame;

    int id() {
        if (display == null) {
            throw new Refused("NO_APP", "NO_APP");
        }
        return display.getDisplay().getDisplayId();
    }

    /** Starts the app here. One that the user has on the phone's own screen is left alone. */
    void open(String packageName, int width, int height, int dpi) throws Exception {
        // Resolve before creating anything, so that a typo leaves no display behind.
        Intent intent = launcher(packageName);
        if (visibleOnPhone().contains(packageName)) {
            throw new Refused("IN_USE", "IN_USE");
        }
        if (display == null) {
            create(width, height, dpi);
            hideIme(id());
        }
        noteTheirs();
        start(intent, id());
        if (!waitForTop(packageName, id())) {
            throw new Refused("ELSEWHERE", "ELSEWHERE");
        }
    }

    /** Whether the app in front here was taken from the user, who finds it gone from their recent apps meanwhile. */
    boolean borrowed() throws Exception {
        List<?> here = tasks(id());
        return !here.isEmpty() && isTheirs(here.get(0));
    }

    private boolean isTheirs(Object task) throws Exception {
        if (STACKS) {
            int[] ids = (int[]) Reflect.field(task, "taskIds");
            String[] names = (String[]) Reflect.field(task, "taskNames");
            for (int i = 0; i < ids.length; i++) {
                if (isTheirs(ids[i], ComponentName.unflattenFromString(names[i]))) {
                    return true;
                }
            }
            return false;
        }
        return isTheirs((Integer) Reflect.field(task, "taskId"), (ComponentName) Reflect.field(task, "realActivity"));
    }

    private boolean isTheirs(int id, ComponentName activity) {
        return theirs.contains(id) || activity != null && theirApps.contains(activity.getPackageName());
    }

    /** What the calls below know one of {@link #tasks} by. */
    private static int rootId(Object task) throws Exception {
        return (Integer) Reflect.field(task, STACKS ? "stackId" : "taskId");
    }

    private static void moveToDefault(Object atm, int root) throws Exception {
        Reflect.call(atm, STACKS ? "moveStackToDisplay" : "moveRootTaskToDisplay", new Class<?>[]{int.class, int.class}, root, Display.DEFAULT_DISPLAY);
    }

    private static void focus(Object atm, int root) throws Exception {
        Reflect.call(atm, STACKS ? "setFocusedStack" : "setFocusedTask", new Class<?>[]{int.class}, root);
    }

    /** An app here may bring up yet another one that is running, so this is kept up to date before every step. */
    private void noteTheirs() {
        if (display == null) {
            return;
        }
        try {
            readTheirs();
        } catch (Exception e) {
            // Not knowing whose a task is, none may be removed.
            unsure = true;
            System.err.println("recent tasks: " + Main.describe(e));
        }
    }

    private void readTheirs() throws Exception {
        Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
        int user = (int) Class.forName("android.app.ActivityManager").getMethod("getCurrentUser").invoke(null);
        Object slice = Reflect.call(atm, "getRecentTasks", new Class<?>[]{int.class, int.class, int.class}, MOST_TASKS, RECENT_WITH_EXCLUDED, user);
        for (Object task : (List<?>) Reflect.call(slice, "getList", new Class<?>[0])) {
            if ((int) Reflect.field(task, "displayId") != id()) {
                theirs.add((Integer) Reflect.field(task, "taskId"));
                ComponentName activity = (ComponentName) Reflect.field(task, "realActivity");
                if (activity != null) {
                    theirApps.add(activity.getPackageName());
                }
            }
        }
    }

    /** Puts a task back among the user's, behind what they have in front. */
    private static void giveBack(Object atm, int root) throws Exception {
        Integer front = null;
        for (Object shown : tasks(Display.DEFAULT_DISPLAY)) {
            ComponentName activity = (ComponentName) Reflect.field(shown, "topActivity");
            if (activity != null && !activity.getClassName().equals(watcher) && (boolean) Reflect.field(shown, "visible")) {
                front = rootId(shown);
                break;
            }
        }
        moveToDefault(atm, root);
        if (front != null) {
            focus(atm, front);
        }
    }

    /**
     * Takes the size and density of the phone's own screen while the user's app still shows here. Android restarts an
     * app's page when they change. Moved behind another app, the page is hidden before its first frame, and Chrome
     * before 160 then draws nothing until it is ended.
     */
    private void resizeToPhone() throws Exception {
        DisplayMetrics phone = new DisplayMetrics();
        displays().getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(phone);
        display.resize(phone.widthPixels, phone.heightPixels, phone.densityDpi);
        SystemClock.sleep(RESTART_MS);
    }

    private static DisplayManager displays() throws Exception {
        Constructor<DisplayManager> constructor = DisplayManager.class.getDeclaredConstructor(Context.class);
        constructor.setAccessible(true);
        return constructor.newInstance(FakeContext.get());
    }

    private static Intent launcher(String packageName) {
        Intent intent = FakeContext.get().getPackageManager().getLaunchIntentForPackage(packageName);
        if (intent == null) {
            throw new Refused("NO_SUCH_APP", "NO_SUCH_APP");
        }
        return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private static void start(Intent intent, int displayId) throws Exception {
        int result = startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle());
        if (result < 0) {
            throw new IllegalStateException("startActivity failed with code " + result);
        }
    }

    private static boolean waitForTop(String packageName, int displayId) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (SystemClock.uptimeMillis() < deadline) {
            if (packageName.equals(topPackage(displayId))) {
                return true;
            }
            SystemClock.sleep(100);
        }
        return false;
    }

    /** Brings up an activity of the helper over whatever the user has in front. */
    void startOnPhone(String packageName, String activity) throws Exception {
        start(new Intent().setComponent(new ComponentName(packageName, activity)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), Display.DEFAULT_DISPLAY);
    }

    /** The same as a small window that leaves the user's app in front. */
    void watchOnPhone(String packageName, String activity) throws Exception {
        Bundle options = null;
        if (Build.VERSION.SDK_INT >= 33) {
            options = ActivityOptions.makeLaunchIntoPip(new PictureInPictureParams.Builder().setAspectRatio(new Rational(9, 16)).build()).toBundle();
        }
        Intent intent = new Intent().setComponent(new ComponentName(packageName, activity)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int result = startActivity(intent, options);
        if (result < 0) {
            throw new IllegalStateException("startActivity failed with code " + result);
        }
        watcher = activity;
    }

    /** Moves the topmost app to the phone's own screen as it is, and ends this one. */
    String hand() throws Exception {
        String app = topPackage(id());
        if (app == null) {
            throw new Refused("NO_APP", "NO_APP");
        }
        moveToPhone();
        close();
        return app;
    }

    /**
     * Moves everything here as it is. Started from its icon instead, an app may come back without the page omp prepared,
     * and a page of another app on top, such as a sign-in in the browser, would bring that app and leave this one behind.
     */
    private void moveToPhone() throws Exception {
        Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
        List<Integer> ids = new ArrayList<>();
        for (Object task : tasks(id())) {
            if (Reflect.field(task, "topActivity") != null) {
                ids.add(rootId(task));
            }
        }
        // Each goes on top, so the lowest is first and their order stays.
        for (int i = ids.size() - 1; i >= 0; i--) {
            moveToDefault(atm, ids.get(i));
        }
        focus(atm, ids.get(0));
    }

    private static int requestedFlags() {
        int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                | FLAG_SUPPORTS_TOUCH
                | FLAG_ROTATES_WITH_CONTENT
                | FLAG_DESTROY_CONTENT_ON_REMOVAL;
        if (Build.VERSION.SDK_INT >= 33) {
            flags |= FLAG_TRUSTED | FLAG_OWN_DISPLAY_GROUP | FLAG_ALWAYS_UNLOCKED | FLAG_TOUCH_FEEDBACK_DISABLED;
            if (Build.VERSION.SDK_INT >= 34) {
                // Not DEVICE_DISPLAY_GROUP: it would sleep together with the phone.
                flags |= FLAG_OWN_FOCUS | FLAG_STEAL_TOP_FOCUS_DISABLED;
            }
        }
        return flags;
    }

    private void create(int width, int height, int dpi) throws Exception {
        frames = new HandlerThread("frames");
        frames.start();
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3);
        reader.setOnImageAvailableListener(r -> {
            synchronized (frameLock) {
                if (r != reader) {
                    return;
                }
                Image next = r.acquireLatestImage();
                if (next != null) {
                    if (frame != null) {
                        frame.close();
                    }
                    frame = next;
                }
            }
        }, new Handler(frames.getLooper()));
        try {
            display = displays().createVirtualDisplay("omp-helper", width, height, dpi, reader.getSurface(), requestedFlags());
            if (display == null) {
                throw new IllegalStateException("createVirtualDisplay returned null");
            }
        } catch (Exception e) {
            release();
            throw e;
        }
    }

    /** Without this a focused field on this display may raise the keyboard on the user's screen. */
    private static void hideIme(int displayId) {
        try {
            Object windowManager = Reflect.service("window", "android.view.IWindowManager");
            if (Build.VERSION.SDK_INT >= 31) {
                Reflect.call(windowManager, "setDisplayImePolicy", new Class<?>[]{int.class, int.class},
                        displayId, DISPLAY_IME_POLICY_HIDE);
            } else {
                Reflect.call(windowManager, "setShouldShowIme", new Class<?>[]{int.class, boolean.class}, displayId, false);
            }
        } catch (Exception e) {
            System.err.println("keyboard policy: " + Main.describe(e));
        }
    }

    private static int startActivity(Intent intent, Bundle options) throws Exception {
        Object am = Class.forName("android.app.ActivityManagerNative").getMethod("getDefault").invoke(null);
        Class<?> thread = Class.forName("android.app.IApplicationThread");
        Class<?> profiler = Class.forName("android.app.ProfilerInfo");
        return (int) Reflect.call(am, "startActivityAsUser",
                new Class<?>[]{thread, String.class, Intent.class, String.class, IBinder.class, String.class,
                        int.class, int.class, profiler, Bundle.class, int.class},
                null, FakeContext.PACKAGE_NAME, intent, null, null, null, 0, 0, null, options,
                /* UserHandle.USER_CURRENT */ -2);
    }

    /** Tasks of the display, topmost first. */
    private static List<?> tasks(int displayId) throws Exception {
        Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
        String method = STACKS ? "getAllStackInfosOnDisplay" : "getAllRootTaskInfosOnDisplay";
        return (List<?>) Reflect.call(atm, method, new Class<?>[]{int.class}, displayId);
    }

    private static String topPackage(int displayId) throws Exception {
        for (Object task : tasks(displayId)) {
            ComponentName activity = (ComponentName) Reflect.field(task, "topActivity");
            if (activity != null) {
                return activity.getPackageName();
            }
        }
        return null;
    }

    /** Packages whose tasks show on the phone's own screen, such as both halves of a split one. */
    private static List<String> visibleOnPhone() throws Exception {
        List<String> shown = new ArrayList<>();
        for (Object task : tasks(Display.DEFAULT_DISPLAY)) {
            ComponentName activity = (ComponentName) Reflect.field(task, "topActivity");
            // The small window says nothing about where the user is.
            if (activity != null && !activity.getClassName().equals(watcher) && (boolean) Reflect.field(task, "visible")) {
                shown.add(activity.getPackageName());
            }
        }
        return shown;
    }

    JSONObject state() throws Exception {
        noteTheirs();
        PowerManager power = (PowerManager) FakeContext.get().getSystemService(Context.POWER_SERVICE);
        KeyguardManager keyguard = (KeyguardManager) FakeContext.get().getSystemService(Context.KEYGUARD_SERVICE);
        return new JSONObject()
                .put("interactive", power.isInteractive())
                .put("locked", keyguard.isKeyguardLocked())
                .put("open", display != null)
                .put("phone", new JSONArray(visibleOnPhone()));
    }

    /** JPEG of the newest frame the display has produced. */
    byte[] jpeg() throws Exception {
        id();
        Bitmap bitmap;
        synchronized (frameLock) {
            if (frame == null) {
                throw new IllegalStateException("the display has not produced a frame yet");
            }
            Image.Plane plane = frame.getPlanes()[0];
            // Rows may be padded beyond the display width.
            bitmap = Bitmap.createBitmap(plane.getRowStride() / plane.getPixelStride(), frame.getHeight(),
                    Bitmap.Config.ARGB_8888);
            plane.getBuffer().rewind();
            bitmap.copyPixelsFromBuffer(plane.getBuffer());
            if (bitmap.getWidth() != frame.getWidth()) {
                bitmap = Bitmap.createBitmap(bitmap, 0, 0, frame.getWidth(), frame.getHeight());
            }
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, bytes);
        bitmap.recycle();
        return bytes.toByteArray();
    }

    void close() {
        if (display == null) {
            return;
        }
        try {
            if (unsure || borrowed()) {
                resizeToPhone();
            }
        } catch (Exception e) {
            System.err.println("resize: " + Main.describe(e));
        }
        try {
            Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            for (Object task : tasks(id())) {
                int root = rootId(task);
                try {
                    if (unsure || isTheirs(task)) {
                        giveBack(atm, root);
                    } else {
                        Reflect.call(atm, STACKS ? "removeStack" : "removeTask", new Class<?>[]{int.class}, root);
                    }
                } catch (Exception e) {
                    System.err.println("task " + root + ": " + Main.describe(e));
                }
            }
        } catch (Exception e) {
            System.err.println("remove tasks: " + Main.describe(e));
        }
        release();
    }

    private void release() {
        theirs.clear();
        theirApps.clear();
        unsure = false;
        if (display != null) {
            display.release();
            display = null;
        }
        synchronized (frameLock) {
            if (frame != null) {
                frame.close();
                frame = null;
            }
            if (reader != null) {
                reader.close();
                reader = null;
            }
        }
        if (frames != null) {
            frames.quitSafely();
            frames = null;
        }
    }
}
