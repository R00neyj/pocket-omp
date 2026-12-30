package sh.omp.helper.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.Base64;
import android.view.ViewGroup.LayoutParams;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {

    private static final String CALCULATOR = "com.google.android.calculator";

    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    private ImageView image;

    private interface Job {
        void run() throws Exception;
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);

        LinearLayout root = column();
        root.setFitsSystemWindows(true);

        EditText pairPort = number("pairing port (empty: mDNS)");
        EditText code = number("pairing code");
        EditText connectPort = number("connect port (empty: mDNS)");

        LinearLayout controls = column();
        controls.addView(pairPort);
        controls.addView(code);
        button(controls, "Pair", () -> {
            Adb.get(this).pairLocal(getApplicationContext(), port(pairPort), text(code));
            Log.line("paired");
        });
        add(controls, "Pair from a notification", () -> {
            PairReceiver.ask(this);
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        });
        controls.addView(connectPort);
        button(controls, "Connect and start server", () -> {
            Adb.get(this).connectAndServe(getApplicationContext(), port(connectPort));
            send("state");
        });
        button(controls, "Open calculator", () -> send("open " + CALCULATOR));
        button(controls, "Press 12 × 34 =", this::calculate);
        button(controls, "Dump", () -> send("dump"));
        button(controls, "Top", () -> send("top"));
        button(controls, "State", () -> send("state"));
        button(controls, "Shot", this::shot);
        button(controls, "Close display", () -> send("close"));

        image = new ImageView(this);
        image.setAdjustViewBounds(true);
        image.setMaxHeight(getResources().getDisplayMetrics().heightPixels / 2);
        controls.addView(image);

        ScrollView top = new ScrollView(this);
        top.addView(controls);
        root.addView(top, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 3));

        TextView log = new TextView(this);
        log.setTextIsSelectable(true);
        log.setTextSize(12);
        ScrollView bottom = new ScrollView(this);
        bottom.addView(log);
        root.addView(bottom, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 2));
        setContentView(root);
        Log.listen(line -> {
            log.append(line);
            bottom.post(() -> bottom.fullScroll(ScrollView.FOCUS_DOWN));
        });

        List<String> wanted = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            wanted.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (Build.VERSION.SDK_INT >= 37) {
            wanted.add(Manifest.permission.ACCESS_LOCAL_NETWORK);
        }
        if (!wanted.isEmpty()) {
            requestPermissions(wanted.toArray(new String[0]), 0);
        }
    }

    @Override
    protected void onDestroy() {
        Log.listen(null);
        super.onDestroy();
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private EditText number(String hint) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        return field;
    }

    private static String text(EditText field) {
        return field.getText().toString().trim();
    }

    private static int port(EditText field) {
        String value = text(field);
        return value.isEmpty() ? 0 : Integer.parseInt(value);
    }

    private void add(LinearLayout parent, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(v -> action.run());
        parent.addView(button);
    }

    /** A button whose work runs off the main thread, one job at a time. */
    private void button(LinearLayout parent, String label, Job job) {
        add(parent, label, () -> WORK.execute(() -> {
            try {
                job.run();
            } catch (Exception e) {
                Log.error(label + " failed", e);
            }
        }));
    }

    private JSONObject send(String command) throws Exception {
        JSONObject reply = Adb.get(this).send(command);
        Log.line(command + " -> " + reply);
        return reply;
    }

    private JSONArray elements() throws Exception {
        JSONObject reply = Adb.get(this).send("dump");
        if (!reply.getBoolean("ok")) {
            throw new IllegalStateException(reply.getString("error"));
        }
        return reply.getJSONArray("elements");
    }

    private void tap(JSONArray elements, String... names) throws Exception {
        for (String name : names) {
            for (int i = 0; i < elements.length(); i++) {
                JSONObject element = elements.getJSONObject(i);
                if (name.equalsIgnoreCase(element.optString("text"))
                        || name.equalsIgnoreCase(element.optString("description"))) {
                    JSONArray bounds = element.getJSONArray("bounds");
                    JSONObject reply = send("tap " + (bounds.getInt(0) + bounds.getInt(2)) / 2
                            + " " + (bounds.getInt(1) + bounds.getInt(3)) / 2);
                    if (!reply.getBoolean("ok")) {
                        throw new IllegalStateException(reply.getString("error"));
                    }
                    return;
                }
            }
        }
        throw new IllegalStateException("no element named " + String.join(" / ", names));
    }

    private void calculate() throws Exception {
        try {
            // Only there while something has been entered.
            tap(elements(), "모두 지우기", "초기화", "지우기", "all clear", "clear", "AC");
        } catch (IllegalStateException e) {
            Log.line("nothing to clear: " + e.getMessage());
        }
        JSONArray keys = elements();
        tap(keys, "1");
        tap(keys, "2");
        tap(keys, "곱하기", "×", "multiply");
        tap(keys, "3");
        tap(keys, "4");
        tap(keys, "등호", "=", "equals", "계산");
        Log.line("result 408 on screen: " + shows(elements(), "408"));
    }

    private static boolean shows(JSONArray elements, String value) throws JSONException {
        for (int i = 0; i < elements.length(); i++) {
            JSONObject element = elements.getJSONObject(i);
            if (element.optString("text").contains(value) || element.optString("description").contains(value)) {
                return true;
            }
        }
        return false;
    }

    private void shot() throws Exception {
        JSONObject reply = Adb.get(this).send("shot");
        if (!reply.getBoolean("ok")) {
            Log.line("shot -> " + reply);
            return;
        }
        byte[] jpeg = Base64.decode((String) reply.remove("jpeg"), Base64.DEFAULT);
        Log.line("shot -> " + reply);
        android.graphics.Bitmap bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        runOnUiThread(() -> image.setImageBitmap(bitmap));
    }
}
