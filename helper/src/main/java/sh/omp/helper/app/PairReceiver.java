package sh.omp.helper.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/** Takes the pairing code from a notification reply, while the system's pairing dialog stays open. */
public final class PairReceiver extends BroadcastReceiver {

    private static final String CHANNEL = "pair";
    private static final String CODE = "code";
    private static final int ID = 1;

    static void ask(Context context) {
        PendingIntent reply = PendingIntent.getBroadcast(context, 0, new Intent(context, PairReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        Notification.Action action = new Notification.Action.Builder(null, "Enter code", reply)
                .addRemoteInput(new RemoteInput.Builder(CODE).setLabel("6-digit pairing code").build())
                .build();
        post(context, "Open 'Pair device with pairing code', then reply with the code", action);
    }

    private static void post(Context context, String text, Notification.Action action) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        // High importance so that it can be answered without leaving the pairing dialog.
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Pairing", NotificationManager.IMPORTANCE_HIGH));
        Notification.Builder builder = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("omp helper pairing")
                .setContentText(text);
        if (action != null) {
            builder.addAction(action);
        }
        manager.notify(ID, builder.build());
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        Bundle results = RemoteInput.getResultsFromIntent(intent);
        CharSequence code = results == null ? null : results.getCharSequence(CODE);
        if (code == null) {
            return;
        }
        post(context, "Pairing…", null);
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                Adb.get(context).pairLocal(context, 0, code.toString().trim());
                Log.line("paired");
                post(context, "Paired. Return to the app and press Connect.", null);
            } catch (Exception e) {
                Log.error("pairing failed", e);
                post(context, "Pairing failed: " + e.getMessage(), null);
            } finally {
                pending.finish();
            }
        }).start();
    }
}
