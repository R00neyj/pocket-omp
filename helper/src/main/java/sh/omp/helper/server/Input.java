// Event injection after scrcpy (https://github.com/Genymobile/scrcpy), wrappers/InputManager.java and
// device/Device.java. Copyright (C) 2018 Genymobile, Copyright (C) 2018-2026 Romain Vimont,
// Apache License 2.0. Rewritten.
package sh.omp.helper.server;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;

/** Events sent to one display. */
@SuppressLint("PrivateApi,DiscouragedPrivateApi")
final class Input {

    private static final int WAIT_FOR_FINISH = 2;

    private static void inject(InputEvent event, int displayId) throws Exception {
        InputEvent.class.getMethod("setDisplayId", int.class).invoke(event, displayId);
        Object manager = FakeContext.get().getSystemService(Context.INPUT_SERVICE);
        if (!(boolean) Reflect.call(manager, "injectInputEvent", new Class<?>[]{InputEvent.class, int.class},
                event, WAIT_FOR_FINISH)) {
            throw new IllegalStateException("the system refused the input event");
        }
    }

    private static void motion(int displayId, long down, int action, float x, float y) throws Exception {
        MotionEvent.PointerProperties properties = new MotionEvent.PointerProperties();
        properties.id = 0;
        properties.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = x;
        coords.y = y;
        coords.pressure = action == MotionEvent.ACTION_UP ? 0 : 1;
        coords.size = 1;
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1,
                new MotionEvent.PointerProperties[]{properties}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            inject(event, displayId);
        } finally {
            event.recycle();
        }
    }

    static void tap(int displayId, float x, float y) throws Exception {
        long down = SystemClock.uptimeMillis();
        motion(displayId, down, MotionEvent.ACTION_DOWN, x, y);
        SystemClock.sleep(50);
        motion(displayId, down, MotionEvent.ACTION_UP, x, y);
    }

    static void swipe(int displayId, float x1, float y1, float x2, float y2) throws Exception {
        long down = SystemClock.uptimeMillis();
        motion(displayId, down, MotionEvent.ACTION_DOWN, x1, y1);
        int steps = 20;
        for (int i = 1; i <= steps; i++) {
            SystemClock.sleep(15);
            motion(displayId, down, MotionEvent.ACTION_MOVE, x1 + (x2 - x1) * i / steps, y1 + (y2 - y1) * i / steps);
        }
        motion(displayId, down, MotionEvent.ACTION_UP, x2, y2);
    }

    static void key(int displayId, int code) throws Exception {
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
            inject(new KeyEvent(now, now, action, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
                    InputDevice.SOURCE_KEYBOARD), displayId);
        }
    }

    /**
     * Key events can only express what the virtual keyboard map has (ASCII). Anything else, Hangul included,
     * goes through the clipboard, which is shared with the user: the old content is put back afterwards.
     */
    static String text(int displayId, String text) throws Exception {
        KeyEvent[] events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray());
        if (events != null) {
            for (KeyEvent event : events) {
                inject(new KeyEvent(event), displayId);
            }
            return "keys";
        }
        ClipboardManager clipboard = (ClipboardManager) FakeContext.get().getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData before = clipboard.getPrimaryClip();
        clipboard.setPrimaryClip(ClipData.newPlainText(null, text));
        try {
            key(displayId, KeyEvent.KEYCODE_PASTE);
            // The app reads the clipboard after the key event returns.
            SystemClock.sleep(500);
        } finally {
            if (before != null) {
                clipboard.setPrimaryClip(before);
            } else {
                clipboard.clearPrimaryClip();
            }
        }
        return "clipboard+paste";
    }
}
