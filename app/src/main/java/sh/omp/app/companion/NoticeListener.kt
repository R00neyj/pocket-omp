package sh.omp.app.companion

import android.app.Notification
import android.app.NotificationManager
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import sh.omp.app.App
import java.time.Instant
import java.util.concurrent.Executors

/** Receives notifications once the user turns on notification access in the system settings. */
class NoticeListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = application as App
        worker.execute {
            // Before touching the content of apps that were not chosen.
            if (sbn.packageName !in app.notices.apps.value) return@execute
            app.notices.add(posted(sbn))?.let(app.watches::onNotice)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        val app = application as App
        worker.execute { app.notices.removed(sbn.key, reason) }
    }

    private fun posted(sbn: StatusBarNotification): Posted {
        val notification = sbn.notification
        val extras = notification.extras
        fun text(key: String) = extras.getCharSequence(key)?.toString().orEmpty()
        @Suppress("DEPRECATION")
        val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        val conversation = bundles?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }.orEmpty()
        @Suppress("DEPRECATION")
        val user = extras.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON)
        val messages = conversation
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
            answered = conversation.lastOrNull()?.let { isUser(it.senderPerson, user) } == true,
            ongoing = sbn.isOngoing,
            groupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            progress = notification.category == Notification.CATEGORY_PROGRESS ||
                extras.getInt(Notification.EXTRA_PROGRESS_MAX) > 0 ||
                extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE),
            secret = notification.visibility == Notification.VISIBILITY_SECRET,
            at = Instant.ofEpochMilli(sbn.postTime),
        )
    }

    /** MessagingStyle leaves the sender out for the user's own messages; some apps name the user instead. */
    private fun isUser(sender: Person?, user: Person?): Boolean = when {
        sender == null -> true
        user == null -> false
        sender.key != null && user.key != null -> sender.key == user.key
        else -> !sender.name.isNullOrEmpty() && sender.name.toString() == user.name?.toString()
    }

    companion object {
        /** One for every instance, so that a post and its removal are handled in the order they came. */
        private val worker = Executors.newSingleThreadExecutor()

        fun allowed(context: Context): Boolean = context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(context, NoticeListener::class.java))
    }
}

internal fun PackageManager.appName(packageName: String): String = try {
    getApplicationLabel(getApplicationInfo(packageName, 0)).toString()
} catch (_: PackageManager.NameNotFoundException) {
    packageName
}
