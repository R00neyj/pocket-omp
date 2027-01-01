package sh.omp.app.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import sh.omp.app.App
import sh.omp.app.companion.NoticeListener
import sh.omp.app.i18n.t

/** Whether there is anything left to turn on. */
internal fun introNeeded(app: App) =
    !notificationsOn(app) || !app.calendar.allowed || !NoticeListener.allowed(app) || app.notices.apps.value.isEmpty()

/** Before the first chat with the assistant: what it can use, each off until the user turns it on. docs/design/screens/omp.md has the rules. */
@Composable
internal fun AssistantIntro(app: App, name: String, onDone: () -> Unit) {
    val context = LocalContext.current
    var picking by rememberSaveable { mutableStateOf(false) }
    if (picking) {
        BackHandler { picking = false }
        AppPicker(app) { picking = false }
        return
    }
    val access = rememberAccess()
    val chosen by app.notices.apps.collectAsState()
    val fix = rememberNotificationFix()
    SetupPage(
        PlanetState.Idle, t("intro.title", "name" to name), t("intro.body"),
        footer = {
            Notice(appNotices)
            OmpButton(t("intro.start"), onDone)
        },
    ) {
        Card(Modifier.fillMaxWidth()) {
            Step(t("intro.notify"), t("intro.notify_why"), fix == null, fix ?: {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            })
            Step(t("companion.calendar"), t("intro.calendar_why"), access.calendar, access.changeCalendar)
            Step(t("companion.notices"), t("intro.notices_why"), access.listening, access.changeNotices)
            if (access.listening) NavRow(
                t("companion.apps"), if (chosen.isEmpty()) t("intro.apps_none") else t("companion.apps_count", "count" to chosen.size), { picking = true }, valueLines = 2,
            ) else Text(t("intro.restricted"), style = Type.caption, color = colors.ink3)
        }
        Morning(app)
        // There is nothing to tidy yet.
        NightTidying(app, now = false)
        Text(t("companion.sent_to_ai"), style = Type.caption, color = colors.ink3)
    }
}

@Composable
private fun Step(title: String, why: String, on: Boolean, onClick: () -> Unit) =
    NavRow(title, (if (on) t("intro.on") else t("companion.off")) + " · " + why, onClick, valueLines = 3)
