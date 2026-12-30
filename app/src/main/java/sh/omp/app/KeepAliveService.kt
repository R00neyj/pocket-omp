package sh.omp.app

import sh.omp.app.i18n.say
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager

/** Keeps the app process, and the agent running under it, alive while the app is in the background. */
class KeepAliveService : Service() {
    private lateinit var wakeLock: PowerManager.WakeLock

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "omp:turn").apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            (application as App).agents.forEach { it.stop() }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val busy = intent?.getBooleanExtra(EXTRA_BUSY, false) == true
        startForeground(ID_STATUS, status(busy))
        if (busy) wakeLock.acquire(MAX_TURN_MS) else wakeLock.release()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock.release()
        super.onDestroy()
    }

    private fun status(busy: Boolean): Notification {
        channel(this, CHANNEL_STATUS, say("notification.status"), NotificationManager.IMPORTANCE_LOW)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, KeepAliveService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(if (busy) say("notification.busy") else say("notification.idle"))
            .setContentIntent(openApp(this))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, say("notification.quit"), stop).build())
            .build()
    }

    companion object {
        private const val ACTION_STOP = "stop"
        private const val EXTRA_BUSY = "busy"
        private const val CHANNEL_STATUS = "status"
        private const val CHANNEL_ALERT = "alert"
        private const val ID_STATUS = 1
        private const val ID_ALERT = 2
        private const val MAX_TURN_MS = 60 * 60 * 1000L

        fun update(context: Context, busy: Boolean) {
            context.startForegroundService(Intent(context, KeepAliveService::class.java).putExtra(EXTRA_BUSY, busy))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, KeepAliveService::class.java))
        }

        /** Carries no approve action: an agent driving the screen could press it. Pressing it opens this app, or [open]. */
        fun alert(context: Context, title: String, text: String, open: Intent? = null) {
            channel(context, CHANNEL_ALERT, say("notification.alerts"), NotificationManager.IMPORTANCE_HIGH)
            context.getSystemService(NotificationManager::class.java).notify(
                ID_ALERT,
                Notification.Builder(context, CHANNEL_ALERT)
                    .setSmallIcon(R.drawable.ic_notify)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setContentIntent(open?.let { PendingIntent.getActivity(context, 2, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) } ?: openApp(context))
                    .setAutoCancel(true)
                    .build(),
            )
        }

        fun clearAlert(context: Context) {
            context.getSystemService(NotificationManager::class.java).cancel(ID_ALERT)
        }

        private fun openApp(context: Context) = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )

        private fun channel(context: Context, id: String, name: String, importance: Int) {
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(id, name, importance))
        }
    }
}
