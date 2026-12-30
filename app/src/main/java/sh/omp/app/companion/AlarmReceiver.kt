package sh.omp.app.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import sh.omp.app.App
import sh.omp.app.acp.Rests

/** The alarm of the next schedule, and the events after which the alarm must be set again. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            // A broadcast is too short for a run of omp, so a foreground service does it.
            ACTION_FIRE -> context.startForegroundService(Intent(context, BriefService::class.java))
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Schedules(context).arm(retry = true)
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                Schedules(context).run {
                    recount()
                    arm()
                }
                check(context)
            }
            ACTION_CHECK -> check(context)
            ACTION_REST -> Rests.onAlarm(context.applicationContext)
        }
    }

    /** Looks for events that watches wait for. */
    private fun check(context: Context) {
        val done = goAsync()
        MainScope().launch {
            try {
                (context.applicationContext as App).watches.refresh()
            } finally {
                done.finish()
            }
        }
    }

    companion object {
        const val ACTION_FIRE = "sh.omp.app.companion.FIRE"
        const val ACTION_CHECK = "sh.omp.app.companion.CHECK"
        const val ACTION_REST = "sh.omp.app.companion.REST"
    }
}
