package sh.omp.app

import sh.omp.app.env.Progress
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

/** Keeps the app process, and the agent or the install running in it, alive while the app is in the background. Android stops the downloads of an app without it. */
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
            stop(this)
            return START_NOT_STICKY
        }
        startForeground(ID_STATUS, status(this))
        if (intent?.action == ACTION_END) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            // Not when it was started again meanwhile.
            stopSelf(startId)
        } else if (agentsBusy == true || install != null) wakeLock.acquire(MAX_TURN_MS) else wakeLock.release()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock.release()
        super.onDestroy()
    }

    /** Main thread only. */
    companion object {
        private const val ACTION_STOP = "stop"
        private const val ACTION_END = "end"
        private const val CHANNEL_STATUS = "status"
        private const val CHANNEL_ALERT = "alert"
        private const val ID_STATUS = 1
        private const val ID_ALERT = 2
        private const val MAX_TURN_MS = 60 * 60 * 1000L

        private var started = false
        /** Null while no agent runs. */
        private var agentsBusy: Boolean? = null
        private var install: Progress? = null

        fun update(context: Context, busy: Boolean) {
            agentsBusy = busy
            apply(context)
        }

        /** No agent runs any more. An install goes on. */
        fun stop(context: Context) {
            agentsBusy = null
            apply(context)
        }

        /** Null once nothing is being installed. */
        fun installing(context: Context, progress: Progress?) {
            val same = (progress == null) == (install == null)
            install = progress
            if (!same) apply(context)
            else if (progress != null) context.getSystemService(NotificationManager::class.java).notify(ID_STATUS, status(context))
        }

        private fun apply(context: Context) {
            val needed = agentsBusy != null || install != null
            if (!needed && !started) return
            started = needed
            // Ended by a command too: stopping it from outside before it has shown its notification crashes the app.
            context.startForegroundService(Intent(context, KeepAliveService::class.java).setAction(if (needed) null else ACTION_END))
        }

        private fun status(context: Context): Notification {
            channel(context, CHANNEL_STATUS, say("notification.status"), NotificationManager.IMPORTANCE_LOW)
            val builder = Notification.Builder(context, CHANNEL_STATUS)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentIntent(openApp(context))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
            val running = install
            if (running != null) return builder.setContentTitle(say("notification.installing")).setContentText(running.label)
                .setProgress(100, (running.fraction * 100).toInt(), false).build()
            val stop = PendingIntent.getService(
                context, 1, Intent(context, KeepAliveService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
            )
            return builder.setContentTitle(say(if (agentsBusy == true) "notification.busy" else "notification.idle"))
                .addAction(Notification.Action.Builder(null, say("notification.quit"), stop).build())
                .build()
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
