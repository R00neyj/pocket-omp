package sh.omp.app.acp

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import sh.omp.app.companion.AlarmReceiver

/**
 * Wakes the phone when a resting conversation is due to be compacted. assets/omp/mobile.ts does the compacting and
 * says when, but its own timers stand still while the phone sleeps. Main thread only.
 */
object Rests {
    private val due = HashMap<String, Long>()
    private var awake: PowerManager.WakeLock? = null

    /** [at] is null once [session] was compacted, or needs it no more. */
    fun plan(context: Context, session: String, at: Long?) {
        if (at == null) due.remove(session) else due[session] = at
        if (due.values.none { it <= System.currentTimeMillis() }) release()
        arm(context)
    }

    /** The agent process is gone, and what it had planned with it. */
    fun clear(context: Context) {
        due.clear()
        release()
        arm(context)
    }

    fun onAlarm(context: Context) {
        val now = System.currentTimeMillis()
        if (due.values.none { it <= now }) return arm(context)
        // Long enough for the summary; mobile.ts looks at the clock every few seconds.
        awake = awake ?: context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "omp:rest").apply { setReferenceCounted(false) }
        awake?.acquire(HOLD_MS)
        arm(context)
    }

    private fun release() {
        awake?.takeIf { it.isHeld }?.release()
    }

    private fun arm(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 1, Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_REST), PendingIntent.FLAG_IMMUTABLE,
        )
        val now = System.currentTimeMillis()
        val next = due.values.filter { it > now }.minOrNull()
        if (next == null) alarms.cancel(intent) else alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
    }

    private const val HOLD_MS = 3 * 60_000L
}
