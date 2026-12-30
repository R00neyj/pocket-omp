package sh.omp.app.companion

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import sh.omp.app.App
import java.time.Instant

/** Receives notifications once the user turns on notification access in the system settings. */
class NoticeListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val store = (application as App).notices
        // Before touching the content of apps that were not chosen.
        if (sbn.packageName !in store.apps.value) return
        store.add(posted(sbn))?.let((application as App).watches::onNotice)
    }

    private fun posted(sbn: StatusBarNotification): Posted {
        val notification = sbn.notification
        val extras = notification.extras
        fun text(key: String) = extras.getCharSequence(key)?.toString().orEmpty()
        @Suppress("DEPRECATION")
        val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        val messages = bundles?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }.orEmpty()
            .mapNotNull { message ->
                val body = message.text?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val sender = message.senderPerson?.name
                if (sender.isNullOrBlank()) body else "$sender: $body"
            }
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n").orEmpty()
        return Posted(
            key = sbn.key,
            app = sbn.packageName,
            appName = packageManager.appName(sbn.packageName),
            title = text(Notification.EXTRA_CONVERSATION_TITLE).ifBlank { text(Notification.EXTRA_TITLE) },
            text = text(Notification.EXTRA_TEXT),
            bigText = text(Notification.EXTRA_BIG_TEXT).ifBlank { lines },
            messages = messages,
            ongoing = sbn.isOngoing,
            groupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            progress = notification.category == Notification.CATEGORY_PROGRESS ||
                extras.getInt(Notification.EXTRA_PROGRESS_MAX) > 0 ||
                extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE),
            secret = notification.visibility == Notification.VISIBILITY_SECRET,
            at = Instant.ofEpochMilli(sbn.postTime),
        )
    }

    companion object {
        fun allowed(context: Context): Boolean = context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(context, NoticeListener::class.java))
    }
}

internal fun PackageManager.appName(packageName: String): String = try {
    getApplicationLabel(getApplicationInfo(packageName, 0)).toString()
} catch (_: PackageManager.NameNotFoundException) {
    packageName
}
