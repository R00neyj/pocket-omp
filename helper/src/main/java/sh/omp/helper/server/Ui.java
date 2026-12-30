package sh.omp.helper.server;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.annotation.SuppressLint;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.Build;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.util.List;

/** Reads a display through UiAutomation, the way the uiautomator command connects to it. */
@SuppressLint("PrivateApi,DiscouragedPrivateApi")
final class Ui {

    private static final int MAX_ELEMENTS = 1000;

    private UiAutomation automation;

    private UiAutomation connect() throws Exception {
        if (automation != null) {
            return automation;
        }
        HandlerThread thread = new HandlerThread("automation");
        thread.start();
        Class<?> connectionClass = Class.forName("android.app.IUiAutomationConnection");
        Constructor<?> constructor = UiAutomation.class.getDeclaredConstructor(Looper.class, connectionClass);
        constructor.setAccessible(true);
        Object connection = Class.forName("android.app.UiAutomationConnection").getConstructor().newInstance();
        UiAutomation ua = (UiAutomation) constructor.newInstance(thread.getLooper(), connection);
        // Without the flag every accessibility service of the user is switched off while we are connected.
        UiAutomation.class.getMethod("connect", int.class)
                .invoke(ua, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        AccessibilityServiceInfo info = ua.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        ua.setServiceInfo(info);
        automation = ua;
        return ua;
    }

    void disconnect() {
        if (automation != null) {
            try {
                UiAutomation.class.getMethod("disconnect").invoke(automation);
            } catch (ReflectiveOperationException e) {
                System.err.println("disconnect: " + Main.describe(e));
            }
            automation = null;
        }
    }

    JSONObject dump(int displayId) throws Exception {
        UiAutomation ua = connect();
        if (Build.VERSION.SDK_INT >= 34) {
            ua.clearCache();
        }
        // The window list arrives a moment after connecting.
        long deadline = SystemClock.uptimeMillis() + 3000;
        SparseArray<List<AccessibilityWindowInfo>> all;
        List<AccessibilityWindowInfo> windows;
        while (true) {
            all = ua.getWindowsOnAllDisplays();
            windows = all.get(displayId);
            if (windows != null && !windows.isEmpty() || SystemClock.uptimeMillis() > deadline) {
                break;
            }
            SystemClock.sleep(100);
        }
        if (windows == null || windows.isEmpty()) {
            JSONArray displays = new JSONArray();
            for (int i = 0; i < all.size(); i++) {
                displays.put(all.keyAt(i));
            }
            throw new IllegalStateException("no windows on display " + displayId + ", displays with windows: " + displays);
        }
        JSONArray elements = new JSONArray();
        int withoutRoot = 0;
        for (AccessibilityWindowInfo window : windows) {
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null) {
                withoutRoot++;
            } else {
                walk(root, elements);
            }
        }
        return new JSONObject()
                .put("displayId", displayId)
                .put("windows", windows.size())
                .put("windowsWithoutRoot", withoutRoot)
                .put("truncated", elements.length() >= MAX_ELEMENTS)
                .put("elements", elements);
    }

    private static void walk(AccessibilityNodeInfo node, JSONArray out) throws JSONException {
        if (out.length() >= MAX_ELEMENTS) {
            return;
        }
        boolean password = node.isPassword();
        CharSequence text = password ? null : node.getText();
        CharSequence description = password ? null : node.getContentDescription();
        if (node.isVisibleToUser() && (password || node.isClickable() || node.isEditable()
                || !isEmpty(text) || !isEmpty(description))) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            JSONObject element = new JSONObject()
                    .put("package", String.valueOf(node.getPackageName()))
                    .put("class", String.valueOf(node.getClassName()))
                    .put("bounds", new JSONArray().put(bounds.left).put(bounds.top).put(bounds.right).put(bounds.bottom))
                    .put("clickable", node.isClickable())
                    .put("editable", node.isEditable())
                    .put("password", password);
            if (!isEmpty(text)) {
                element.put("text", text.toString());
            }
            if (!isEmpty(description)) {
                element.put("description", description.toString());
            }
            out.put(element);
        }
        // Nothing below a password field is read: a custom one could keep the characters in child nodes.
        if (password) {
            return;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                walk(child, out);
            }
        }
    }

    private static boolean isEmpty(CharSequence s) {
        return s == null || s.length() == 0;
    }
}
