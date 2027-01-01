package sh.omp.helper.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlin.concurrent.thread
import sh.omp.helper.R

/** None of them carries an answer to a question: the question is only answered in this app. */
class Notices(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    private fun builder(channel: String, name: Int, importance: Int): Notification.Builder {
        manager.createNotificationChannel(NotificationChannel(channel, context.getString(name), importance))
        return Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_notify)
    }

    private fun open(activity: Class<out Activity>, id: Int) = PendingIntent.getActivity(
        context, id, Intent(context, activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun send(action: String, flags: Int = PendingIntent.FLAG_IMMUTABLE) = PendingIntent.getBroadcast(
        context, 0, Intent(context, NoticeReceiver::class.java).setAction(action), flags or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun label(app: String) = (context.applicationContext as Helper).screen.label(app)

    /** Stays for as long as omp is on the hidden screen, which the user would otherwise not notice. */
    fun working(app: String, borrowed: Boolean) = manager.notify(
        WORK,
        builder("work", R.string.channel_work, NotificationManager.IMPORTANCE_LOW)
            .setContentTitle(context.getString(R.string.working, label(app))).setContentText(context.getString(if (borrowed) R.string.working_borrowed else R.string.working_why))
            .setContentIntent(open(MainActivity::class.java, 1)).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.stop), send(STOP)).build())
            .build(),
    )

    fun handed(app: String, what: String) {
        manager.cancel(WORK)
        manager.notify(
            ASK,
            builder("ask", R.string.channel_ask, NotificationManager.IMPORTANCE_HIGH)
                .setContentTitle(context.getString(R.string.handed, label(app))).setContentText(what)
                .setStyle(Notification.BigTextStyle().bigText(what))
                .setContentIntent(open(HandActivity::class.java, 2)).build(),
        )
    }

    fun ask(question: Question) = manager.notify(
        ASK,
        builder("ask", R.string.channel_ask, NotificationManager.IMPORTANCE_HIGH)
            .setContentTitle(context.getString(question.title, label(question.app))).setContentText(context.getString(R.string.ask_open))
            .setContentIntent(open(AskActivity::class.java, 3)).setAutoCancel(true).build(),
    )

    fun answered() = manager.cancel(ASK)

    fun quiet() {
        manager.cancel(WORK)
        manager.cancel(ASK)
    }

    /** Takes the pairing code as a reply, so that the system's own window with the code can stay open. */
    fun pairing(text: Int, again: Boolean = true) {
        val builder = builder("pair", R.string.channel_pair, NotificationManager.IMPORTANCE_HIGH)
            .setContentTitle(context.getString(R.string.pair_title)).setContentText(context.getString(text))
            .setStyle(Notification.BigTextStyle().bigText(context.getString(text))).setContentIntent(open(MainActivity::class.java, 1))
        if (again) builder.addAction(
            Notification.Action.Builder(null, context.getString(R.string.pair_enter), send(PAIR, PendingIntent.FLAG_MUTABLE))
                .addRemoteInput(RemoteInput.Builder(CODE).setLabel(context.getString(R.string.pair_code)).build()).build(),
        ) else builder.setAutoCancel(true)
        manager.notify(PAIRING, builder.build())
    }

    fun paired() = manager.cancel(PAIRING)

    companion object {
        const val STOP = "stop"
        const val PAIR = "pair"
        const val CODE = "code"
        private const val WORK = 1
        private const val ASK = 2
        private const val PAIRING = 3
    }
}

internal val Question.title
    get() = when (kind) {
        Question.Kind.First -> R.string.ask_first
        Question.Kind.Again -> R.string.ask_again
        Question.Kind.Many -> R.string.ask_many
    }

class NoticeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val helper = context.applicationContext as Helper
        when (intent.action) {
            Notices.STOP -> helper.screen.stop()
            Notices.PAIR -> {
                val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notices.CODE)?.filter(Char::isDigit)?.toString() ?: return
                helper.notices.pairing(R.string.pair_running, again = false)
                val pending = goAsync()
                thread {
                    try {
                        helper.link.pair(code)
                        val trouble = helper.screen.check()
                        if (trouble == null) helper.store.setOn(true)
                        helper.notices.pairing(if (trouble == null) R.string.pair_done else R.string.pair_not_connected, again = false)
                    } catch (e: Exception) {
                        Log.w("helper", "pairing", e)
                        helper.notices.pairing(R.string.pair_failed)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
