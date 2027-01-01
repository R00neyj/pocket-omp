package sh.omp.app.companion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.IBinder
import android.os.PowerManager
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import sh.omp.app.App
import sh.omp.app.R
import sh.omp.app.i18n.Appearance

/** Keeps the process alive while the due schedules run. */
class BriefService : Service() {
    private val scope: CoroutineScope = MainScope()
    private var job: Job? = null
    private lateinit var wakeLock: PowerManager.WakeLock

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "omp:brief").apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val label = Appearance.of(application as App).current.value.text("news.checking")
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, label, NotificationManager.IMPORTANCE_LOW))
        startForeground(
            ID,
            Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notify).setContentTitle(label).setOngoing(true).build(),
        )
        wakeLock.acquire(MAX_MS)
        // A running job reads the plan again after each run, so it also takes what became due now.
        if (job?.isActive != true) job = scope.launch(Dispatchers.Main) {
            try {
                runDue()
            } finally {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun runDue() {
        val app = application as App
        // The plan is left as it is; agreeing arms the alarm again.
        if (!app.settings.noticeAgreed.value) return
        val schedules = Schedules(app)
        val briefing = Briefing(app)
        val dreaming = Dreaming(app)
        val tried = HashSet<String>()
        while (true) {
            val run = schedules.claim(Instant.now()).firstOrNull { it.schedule.id !in tried } ?: break
            tried += run.schedule.id
            // Begun as often as it may be and never back: it takes the app down with it.
            if (run.tries >= MAX_TRIES) {
                schedules.record(run.schedule.id, Outcome.Failed)
                schedules.finished(run)
                continue
            }
            // The next alarm is set first: this run may take minutes or die.
            schedules.arm()
            // Without a network the run is tried again later, and that does not count as a try.
            if (!online()) continue
            schedules.started(run)
            val outcome = if (run.schedule.id.startsWith(DREAM_RUN)) dreaming.run() else briefing.run(run.schedule, lateness(run.due, Instant.now()))
            outcome?.let { schedules.record(run.schedule.id, it) }
            val done = outcome != Outcome.Failed
            // One more try later, then it is dropped.
            if (done || run.tries + 1 >= MAX_TRIES) schedules.finished(run.copy(tries = run.tries + 1))
        }
        schedules.arm()
    }

    private fun online(): Boolean {
        val network = getSystemService(ConnectivityManager::class.java)
        return network.getNetworkCapabilities(network.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock.release()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "brief"
        const val ID = 10
        const val MAX_MS = 10 * 60 * 1000L
        const val MAX_TRIES = 2
    }
}
