package sh.omp.helper.server;

import android.os.Looper;
import android.util.Base64;
import android.view.KeyEvent;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * {@code CLASSPATH=<apk> app_process / sh.omp.helper.server.Main [serve | <command...>]}, run as shell.
 * One command per input line, one line of JSON per command.
 */
public final class Main {

    private static final String TMP = "/data/local/tmp/";

    private final VirtualScreen screen = new VirtualScreen();
    private final Ui ui = new Ui();

    public static void main(String[] args) throws IOException {
        // Only replies go to stdout; whatever the framework prints goes to stderr.
        PrintStream out = new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8");
        System.setOut(System.err);
        try {
            Looper.prepareMainLooper();
            Workarounds.apply();
        } catch (Throwable t) {
            out.println("{\"ok\":false,\"cmd\":\"startup\",\"error\":" + JSONObject.quote(describe(t)) + "}");
            System.exit(1);
        }

        Main server = new Main();
        if (args.length > 0 && !(args.length == 1 && args[0].equals("serve"))) {
            out.println(server.run(String.join(" ", args)));
        } else {
            BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            String line;
            while ((line = in.readLine()) != null) {
                line = line.replaceAll("\r$", "");
                if (line.equals("quit")) {
                    break;
                }
                if (!line.trim().isEmpty()) {
                    out.println(server.run(line));
                }
            }
        }
        server.shutdown();
        // Framework threads would keep the process alive.
        System.exit(0);
    }

    private void shutdown() {
        try {
            screen.close();
        } catch (Throwable t) {
            System.err.println("close: " + describe(t));
        }
        ui.disconnect();
    }

    private String run(String line) {
        String trimmed = line.replaceAll("^\\s+", "");
        int space = trimmed.indexOf(' ');
        String name = space < 0 ? trimmed : trimmed.substring(0, space);
        // Kept verbatim: 'text' types exactly what follows the single space.
        String rest = space < 0 ? "" : trimmed.substring(space + 1);
        try {
            try {
                return execute(name, rest).put("ok", true).put("cmd", name).toString();
            } catch (Throwable t) {
                return new JSONObject().put("ok", false).put("cmd", name).put("error", describe(t)).toString();
            }
        } catch (JSONException e) {
            return "{\"ok\":false,\"error\":\"could not encode the reply\"}";
        }
    }

    private JSONObject execute(String name, String rest) throws Exception {
        String[] args = rest.trim().isEmpty() ? new String[0] : rest.trim().split("\\s+");
        switch (name) {
            case "open": {
                if (args.length != 1 && args.length != 4) {
                    throw new IllegalArgumentException("open <package> [w h dpi]");
                }
                boolean sized = args.length == 4;
                return screen.open(args[0],
                        sized ? Integer.parseInt(args[1]) : 1080,
                        sized ? Integer.parseInt(args[2]) : 1920,
                        sized ? Integer.parseInt(args[3]) : 420);
            }
            case "tap":
                require(args, 2, "tap x y");
                Input.tap(screen.id(), Float.parseFloat(args[0]), Float.parseFloat(args[1]));
                return new JSONObject();
            case "swipe":
                require(args, 4, "swipe x1 y1 x2 y2");
                Input.swipe(screen.id(), Float.parseFloat(args[0]), Float.parseFloat(args[1]),
                        Float.parseFloat(args[2]), Float.parseFloat(args[3]));
                return new JSONObject();
            case "key": {
                require(args, 1, "key back|enter|del|home|...");
                int code = KeyEvent.keyCodeFromString("KEYCODE_" + args[0].toUpperCase(Locale.ROOT));
                if (code == KeyEvent.KEYCODE_UNKNOWN) {
                    throw new IllegalArgumentException("unknown key " + args[0]);
                }
                Input.key(screen.id(), code);
                return new JSONObject();
            }
            case "text":
                if (rest.isEmpty()) {
                    throw new IllegalArgumentException("text <rest of line>");
                }
                return new JSONObject().put("method", Input.text(screen.id(), rest));
            case "shot":
                return shot(args);
            case "dump":
                return ui.dump(screen.id());
            case "top":
                return screen.top();
            case "state":
                return screen.state();
            case "close":
                return screen.close();
            default:
                throw new IllegalArgumentException("unknown command; open tap swipe key text shot dump top state close quit");
        }
    }

    private JSONObject shot(String[] args) throws Exception {
        if (args.length > 1 || args.length == 1 && (!args[0].startsWith(TMP) || args[0].contains(".."))) {
            throw new IllegalArgumentException("shot [" + TMP + "file.jpg]");
        }
        JSONObject out = new JSONObject();
        byte[] jpeg = screen.jpeg(out);
        out.put("bytes", jpeg.length);
        if (args.length == 0) {
            return out.put("jpeg", Base64.encodeToString(jpeg, Base64.NO_WRAP));
        }
        try (FileOutputStream file = new FileOutputStream(args[0])) {
            file.write(jpeg);
        }
        return out.put("path", args[0]);
    }

    private static void require(String[] args, int count, String usage) {
        if (args.length != count) {
            throw new IllegalArgumentException(usage);
        }
    }

    static String describe(Throwable t) {
        while (t instanceof InvocationTargetException && t.getCause() != null) {
            t = t.getCause();
        }
        StringBuilder out = new StringBuilder(t.toString());
        for (Throwable cause = t.getCause(); cause != null && cause != cause.getCause(); cause = cause.getCause()) {
            out.append("; caused by ").append(cause);
        }
        return out.toString();
    }
}
