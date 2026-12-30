package sh.omp.helper.app;

import android.os.Handler;
import android.os.Looper;

import java.util.function.Consumer;

/** Everything goes to logcat (tag HELPER) and, while the activity is there, to its text view. */
final class Log {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final StringBuilder HISTORY = new StringBuilder();
    private static Consumer<String> listener;

    static void line(String message) {
        // logcat cuts entries at about 4 KB.
        for (int i = 0; i < message.length(); i += 3500) {
            android.util.Log.i("HELPER", message.substring(i, Math.min(message.length(), i + 3500)));
        }
        String shown = message.length() > 2000 ? message.substring(0, 2000) + " … (" + message.length() + " chars)" : message;
        MAIN.post(() -> {
            HISTORY.append(shown).append('\n');
            if (listener != null) {
                listener.accept(shown + "\n");
            }
        });
    }

    static void error(String what, Throwable t) {
        android.util.Log.w("HELPER", what, t);
        line(what + ": " + t);
    }

    /** Main thread only. */
    static void listen(Consumer<String> to) {
        listener = to;
        if (to != null) {
            to.accept(HISTORY.toString());
        }
    }
}
