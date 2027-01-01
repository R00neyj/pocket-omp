package sh.omp.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import java.io.File
import java.time.Instant

/** What Android says about why this app ended before, kept because it forgets and cannot be asked from the app's shell. */
internal object Exits {
    private const val MOST = 100
    private val REASONS = mapOf(
        ApplicationExitInfo.REASON_ANR to "ANR", ApplicationExitInfo.REASON_CRASH to "CRASH", ApplicationExitInfo.REASON_CRASH_NATIVE to "CRASH_NATIVE",
        ApplicationExitInfo.REASON_DEPENDENCY_DIED to "DEPENDENCY_DIED", ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE to "EXCESSIVE_RESOURCE_USAGE",
        ApplicationExitInfo.REASON_EXIT_SELF to "EXIT_SELF", ApplicationExitInfo.REASON_INITIALIZATION_FAILURE to "INITIALIZATION_FAILURE",
        ApplicationExitInfo.REASON_LOW_MEMORY to "LOW_MEMORY", ApplicationExitInfo.REASON_OTHER to "OTHER", ApplicationExitInfo.REASON_PERMISSION_CHANGE to "PERMISSION_CHANGE",
        ApplicationExitInfo.REASON_SIGNALED to "SIGNALED", ApplicationExitInfo.REASON_USER_REQUESTED to "USER_REQUESTED", ApplicationExitInfo.REASON_USER_STOPPED to "USER_STOPPED",
    )

    /** Adds what is new since the last start to [file], the newest last. */
    fun record(context: Context, file: File) {
        val known = if (file.exists()) file.readLines() else emptyList()
        val exits = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 0).map { exit ->
            line(exit.timestamp, REASONS[exit.reason] ?: exit.reason.toString(), exit.status, exit.importance, exit.pss, exit.rss, exit.description)
        }
        val all = merged(known, exits)
        if (all != known) file.writeText(all.joinToString("\n", postfix = "\n"))
    }

    /** The sentence, as a string key, that tells what cut off work begun at [since], from how the app's last process ended. */
    fun cause(context: Context, since: Long): String {
        val last = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 0).firstOrNull { it.processName == context.packageName }
        // An older one says nothing about this work: after the phone itself went off, there is no newer one.
        return cause(last?.takeIf { it.timestamp >= since }?.reason)
    }

    internal fun cause(reason: Int?) = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> "conversation.cut.memory"
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR -> "conversation.cut.crash"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "conversation.cut.update"
        else -> "conversation.cut.other"
    }

    internal fun line(at: Long, reason: String, status: Int, importance: Int, pss: Long, rss: Long, description: String?) =
        "${Instant.ofEpochMilli(at)} $reason status=$status importance=$importance pss=${pss / 1024}MB rss=${rss / 1024}MB ${description.orEmpty().replace(Regex("\\s+"), " ").take(200)}".trimEnd()

    /** Lines begin with the time, so sorting puts them in order. */
    internal fun merged(known: List<String>, new: List<String>) = (known + new).filter { it.isNotBlank() }.distinct().sorted().takeLast(MOST)
}
