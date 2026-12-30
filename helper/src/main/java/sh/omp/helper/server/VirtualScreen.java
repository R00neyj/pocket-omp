// Display flags, DisplayManager construction and startActivityAsUser after scrcpy
// (https://github.com/Genymobile/scrcpy), Copyright (C) 2018 Genymobile,
// Copyright (C) 2018-2026 Romain Vimont, Apache License 2.0. Rewritten for still pictures.
package sh.omp.helper.server;

import android.annotation.SuppressLint;
import android.app.ActivityOptions;
import android.app.KeyguardManager;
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
import android.view.Display;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

@SuppressLint("PrivateApi,DiscouragedPrivateApi,WrongConstant")
final class VirtualScreen {

    private static final int FLAG_SUPPORTS_TOUCH = 1 << 6;
    private static final int FLAG_ROTATES_WITH_CONTENT = 1 << 7;
    private static final int FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    private static final int FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS = 1 << 9;
    private static final int FLAG_TRUSTED = 1 << 10;
    private static final int FLAG_OWN_DISPLAY_GROUP = 1 << 11;
    private static final int FLAG_ALWAYS_UNLOCKED = 1 << 12;
    private static final int FLAG_TOUCH_FEEDBACK_DISABLED = 1 << 13;
    private static final int FLAG_OWN_FOCUS = 1 << 14;
    private static final int FLAG_DEVICE_DISPLAY_GROUP = 1 << 15;

    private static final int DISPLAY_IME_POLICY_HIDE = 2;

    private VirtualDisplay display;
    private ImageReader reader;
    private HandlerThread frames;
    private final Object frameLock = new Object();
    private Image frame;
    private long frameTime;

    int id() {
        if (display == null) {
            throw new IllegalStateException("no display, send 'open <package>' first");
        }
        return display.getDisplay().getDisplayId();
    }

    JSONObject open(String packageName, int width, int height, int dpi) throws Exception {
        JSONObject out = new JSONObject();
        // Resolve before creating anything, so that a typo leaves no display behind.
        Intent intent = FakeContext.get().getPackageManager().getLaunchIntentForPackage(packageName);
        if (intent == null) {
            throw new IllegalArgumentException("no launch intent for " + packageName);
        }
        boolean created = display == null;
        if (created) {
            create(width, height, dpi);
            out.put("imePolicy", hideIme(id()));
        }
        int displayId = id();
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int result = startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle());
        if (result < 0) {
            throw new IllegalStateException("startActivity failed with code " + result);
        }

        long deadline = SystemClock.uptimeMillis() + 5000;
        String top = null;
        while (SystemClock.uptimeMillis() < deadline) {
            top = topPackage(displayId);
            if (packageName.equals(top)) {
                break;
            }
            SystemClock.sleep(100);
        }
        // The task is there before its first window is drawn.
        SystemClock.sleep(1000);

        Display d = display.getDisplay();
        android.graphics.Point size = new android.graphics.Point();
        d.getRealSize(size);
        out.put("displayId", displayId)
                .put("created", created)
                .put("size", size.x + "x" + size.y)
                .put("requestedFlags", "0x" + Integer.toHexString(requestedFlags()))
                .put("grantedFlags", "0x" + Integer.toHexString(d.getFlags()))
                .put("grantedFlagNames", flagNames(d.getFlags()))
                .put("displayInfo", displayInfo(displayId))
                .put("startResult", result)
                .put("top", top == null ? JSONObject.NULL : top);
        return out;
    }

    private static int requestedFlags() {
        int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                | FLAG_SUPPORTS_TOUCH
                | FLAG_ROTATES_WITH_CONTENT
                | FLAG_DESTROY_CONTENT_ON_REMOVAL
                | FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS;
        if (Build.VERSION.SDK_INT >= 33) {
            flags |= FLAG_TRUSTED | FLAG_OWN_DISPLAY_GROUP | FLAG_ALWAYS_UNLOCKED | FLAG_TOUCH_FEEDBACK_DISABLED;
            if (Build.VERSION.SDK_INT >= 34) {
                flags |= FLAG_OWN_FOCUS | FLAG_DEVICE_DISPLAY_GROUP;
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
                    frameTime = SystemClock.uptimeMillis();
                }
            }
        }, new Handler(frames.getLooper()));
        try {
            Constructor<DisplayManager> constructor = DisplayManager.class.getDeclaredConstructor(Context.class);
            constructor.setAccessible(true);
            display = constructor.newInstance(FakeContext.get())
                    .createVirtualDisplay("omp-helper", width, height, dpi, reader.getSurface(), requestedFlags());
            if (display == null) {
                throw new IllegalStateException("createVirtualDisplay returned null");
            }
        } catch (Exception e) {
            release();
            throw e;
        }
    }

    /** Without this a focused field on this display may raise the keyboard on the user's screen. */
    private static String hideIme(int displayId) {
        try {
            Object windowManager = Reflect.service("window", "android.view.IWindowManager");
            if (Build.VERSION.SDK_INT >= 31) {
                Reflect.call(windowManager, "setDisplayImePolicy", new Class<?>[]{int.class, int.class},
                        displayId, DISPLAY_IME_POLICY_HIDE);
                return "hide";
            }
            Reflect.call(windowManager, "setShouldShowIme", new Class<?>[]{int.class, boolean.class}, displayId, false);
            return "hide";
        } catch (Exception e) {
            return "not set: " + Main.describe(e);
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
        String method = Build.VERSION.SDK_INT >= 31 ? "getAllRootTaskInfosOnDisplay" : "getAllStackInfosOnDisplay";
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

    JSONObject top() throws Exception {
        JSONArray all = new JSONArray();
        ComponentName first = null;
        for (Object task : tasks(id())) {
            ComponentName activity = (ComponentName) Reflect.field(task, "topActivity");
            if (activity != null) {
                first = first == null ? activity : first;
                all.put(activity.flattenToShortString());
            }
        }
        return new JSONObject()
                .put("displayId", id())
                .put("package", first == null ? JSONObject.NULL : first.getPackageName())
                .put("activity", first == null ? JSONObject.NULL : first.flattenToShortString())
                .put("tasks", all);
    }

    JSONObject state() throws Exception {
        PowerManager power = (PowerManager) FakeContext.get().getSystemService(Context.POWER_SERVICE);
        KeyguardManager keyguard = (KeyguardManager) FakeContext.get().getSystemService(Context.KEYGUARD_SERVICE);
        Object global = Class.forName("android.hardware.display.DisplayManagerGlobal")
                .getMethod("getInstance").invoke(null);
        Display main = (Display) Reflect.call(global, "getRealDisplay", new Class<?>[]{int.class}, Display.DEFAULT_DISPLAY);
        JSONObject out = new JSONObject()
                .put("sdk", Build.VERSION.SDK_INT)
                .put("uid", android.os.Process.myUid())
                .put("interactive", power.isInteractive())
                .put("mainDisplayState", stateName(main.getState()))
                .put("keyguardLocked", keyguard.isKeyguardLocked())
                .put("deviceLocked", keyguard.isDeviceLocked())
                .put("displayId", display == null ? JSONObject.NULL : id());
        if (display != null) {
            out.put("displayState", stateName(display.getDisplay().getState()));
            synchronized (frameLock) {
                out.put("frameAgeMs", frame == null ? JSONObject.NULL : SystemClock.uptimeMillis() - frameTime);
            }
        }
        return out;
    }

    private static String stateName(int state) {
        switch (state) {
            case Display.STATE_OFF:
                return "OFF";
            case Display.STATE_ON:
                return "ON";
            case Display.STATE_DOZE:
                return "DOZE";
            case Display.STATE_DOZE_SUSPEND:
                return "DOZE_SUSPEND";
            default:
                return "state " + state;
        }
    }

    private static String flagNames(int flags) {
        StringBuilder names = new StringBuilder();
        for (Field field : Display.class.getDeclaredFields()) {
            if (field.getName().startsWith("FLAG_") && field.getType() == int.class
                    && Modifier.isStatic(field.getModifiers())) {
                try {
                    field.setAccessible(true);
                    if ((flags & field.getInt(null)) != 0) {
                        names.append(names.length() == 0 ? "" : "|").append(field.getName().substring(5));
                    }
                } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                }
            }
        }
        return names.toString();
    }

    private static String displayInfo(int displayId) throws Exception {
        Object global = Class.forName("android.hardware.display.DisplayManagerGlobal")
                .getMethod("getInstance").invoke(null);
        return String.valueOf(Reflect.call(global, "getDisplayInfo", new Class<?>[]{int.class}, displayId));
    }

    /** JPEG of the newest frame the display has produced; ageMs says how old it is. */
    byte[] jpeg(JSONObject out) throws Exception {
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
            out.put("ageMs", SystemClock.uptimeMillis() - frameTime);
        }
        out.put("width", bitmap.getWidth()).put("height", bitmap.getHeight());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, bytes);
        bitmap.recycle();
        return bytes.toByteArray();
    }

    JSONObject close() throws Exception {
        if (display == null) {
            return new JSONObject().put("closed", false);
        }
        JSONArray removed = new JSONArray();
        String error = null;
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
                List<Integer> ids = new ArrayList<>();
                for (Object task : tasks(id())) {
                    ids.add((Integer) Reflect.field(task, "taskId"));
                }
                for (int task : ids) {
                    if ((boolean) Reflect.call(atm, "removeTask", new Class<?>[]{int.class}, task)) {
                        removed.put(task);
                    }
                }
            } catch (Exception e) {
                error = Main.describe(e);
            }
        }
        int closed = id();
        release();
        JSONObject out = new JSONObject().put("closed", true).put("displayId", closed).put("removedTasks", removed);
        if (error != null) {
            out.put("removeTaskError", error);
        }
        return out;
    }

    private void release() {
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
