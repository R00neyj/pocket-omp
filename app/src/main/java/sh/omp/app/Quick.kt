package sh.omp.app

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import sh.omp.app.i18n.Appearance

/** Ways into the assistant's chat from outside the app: ready to type, or listening. */
object Quick {
    const val TYPE = "type"
    const val SPEAK = "speak"
    /** Followed by the engine whose current conversation is to be shown. */
    const val TASK = "task/"
    /** The page where web services are connected. Followed by what to search for among those that can be added. */
    const val CONNECT = "connect/"

    fun intent(context: Context, route: String): Intent =
        Intent(context, MainActivity::class.java).putExtra("open", route).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun pending(context: Context, route: String): PendingIntent = PendingIntent.getActivity(
        context, if (route == SPEAK) 21 else 20, intent(context, route), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class QuickTile : TileService() {
    override fun onStartListening() {
        qsTile?.run {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        if (isLocked) unlockAndRun(::open) else open()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open() {
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(Quick.pending(this, Quick.TYPE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(Quick.intent(this, Quick.TYPE))
    }
}

class QuickWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = show(context, manager, ids)

    companion object {
        /** After the assistant was given another name. */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            show(context, manager, manager.getAppWidgetIds(ComponentName(context, QuickWidget::class.java)))
        }

        private fun show(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val app = context.applicationContext as App
            val language = Appearance.of(app).current.value
            val views = RemoteViews(context.packageName, R.layout.quick_widget).apply {
                setTextViewText(R.id.widget_text, language.text("omp.input", "name" to (app.settings.companionName.value ?: language.text("omp.name"))))
                setContentDescription(R.id.widget_speak, language.text("composer.speak"))
                setOnClickPendingIntent(R.id.widget_text, Quick.pending(context, Quick.TYPE))
                setOnClickPendingIntent(R.id.widget_speak, Quick.pending(context, Quick.SPEAK))
            }
            for (id in ids) manager.updateAppWidget(id, views)
        }
    }
}
