package sh.omp.app.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The alarm of the next schedule, and the events after which the alarm must be set again. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            // A broadcast is too short for a run of omp, so a foreground service does it.
            ACTION_FIRE -> context.startForegroundService(Intent(context, BriefService::class.java))
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Schedules(context).arm(retry = true)
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> Schedules(context).run {
                recount()
                arm()
            }
        }
    }

    companion object {
        const val ACTION_FIRE = "sh.omp.app.companion.FIRE"
    }
}
