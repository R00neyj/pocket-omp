package sh.omp.app.ui

import android.Manifest
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import sh.omp.app.QuickTile
import sh.omp.app.QuickWidget
import sh.omp.app.R
import sh.omp.app.companion.WATCH_RUNS_A_DAY
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.omp.app.App
import sh.omp.app.companion.CARE_LIMITS
import sh.omp.app.companion.Care
import sh.omp.app.companion.DreamStore
import sh.omp.app.companion.LookAfter
import sh.omp.app.companion.NoticeListener
import sh.omp.app.companion.Schedule
import sh.omp.app.companion.morningNews
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.t
import sh.omp.app.screen.BlockedApps
import java.text.Collator
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val CALENDAR = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

private class LaunchableApp(val id: String, val name: String)

@Composable
internal fun CompanionSettings(app: App, scroll: ScrollState, onOpen: (Sub) -> Unit, onBack: () -> Unit) {
    val chosen by app.settings.companionName.collectAsState()
    val name = chosen ?: t("omp.name")
    SettingsPage(t("settings.companion", "name" to name), onBack, scroll) {
        Named(app, chosen, name)
        Text(t("companion.sent_to_ai"), Modifier.padding(horizontal = space4), style = Type.caption, color = colors.ink2)
        Morning(app)
        LookingAfter(app)
        NightTidying(app)
        RowCard {
            NavRow(t("settings.notes"), t("settings.notes_detail"), { onOpen(Sub.Notes) }, valueLines = 2)
            // Also among the permissions, for it holds for every conversation; here is where people look for it.
            ScreenRow { onOpen(Sub.Screen) }
            NavRow(t("settings.access"), t("settings.access_detail"), { onOpen(Sub.Access) }, valueLines = 2)
        }
        Reach()
    }
}

/** What the assistant keeps: apart from its settings, since this grows with use. */
@Composable
internal fun NotesPage(app: App, onBack: () -> Unit) {
    var skills by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    if (skills) SkillsPage(app) { skills = false }
    else SettingsPage(t("settings.notes"), onBack, scroll) {
        RowCard { NavRow(t("skills.title"), t("skills.detail"), { skills = true }) }
        Planned(app)
        ToDo(app)
        Remembered(app)
        Outline(app)
    }
}

/** All the phone lets omp see and do. [first] holds the rows that lead to pages of their own. */
@Composable
internal fun AccessPage(app: App, onBack: () -> Unit, first: @Composable () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    if (picking) {
        BackHandler { picking = false }
        AppPicker(app) { picking = false }
    } else SettingsPage(t("settings.access"), onBack, scroll) {
        first()
        AccessRows(app) { picking = true }
        PhoneStorage()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Named(app: App, chosen: String?, name: String) {
    var editing by remember { mutableStateOf(false) }
    RowCard { NavRow(t("companion.name"), name, { editing = true }) }
    if (editing) ModalBottomSheet(
        { editing = false }, sheetState = feltSheetState(),
        containerColor = colors.card, scrimColor = colors.scrim, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        var text by rememberSaveable { mutableStateOf(name) }
        Column(Modifier.fillMaxWidth().imePadding().padding(start = space16, end = space16, bottom = space12), Arrangement.spacedBy(space12)) {
            CompositionLocalProvider(LocalOnCard provides true) { Field(text, { text = it.take(MAX_NAME) }, t("companion.name")) }
            OmpButton(t("companion.save"), {
                val next = text.trim()
                editing = false
                if (next != name) app.agent.renameCompanion(next)
            }, enabled = text.isNotBlank())
            if (chosen != null) OmpButton(t("advanced.reset"), { editing = false; app.agent.renameCompanion(null) }, kind = ButtonKind.Text)
        }
    }
}

private const val MAX_NAME = 20

@Composable
internal fun Morning(app: App) {
    val schedules by app.schedules.all.collectAsState()
    val morning = morningNews(schedules, LocalLanguage.current)
    var opened by remember { mutableStateOf<Editing?>(null) }
    RowCard {
        MarkRow(Mark.Switch, t("companion.morning"), t("companion.morning_detail"), morning.enabled, { on ->
            app.schedules.add(morning.copy(enabled = on, zone = ZoneId.systemDefault()))
        })
        NavRow(t("companion.morning_time"), clock(morning.time), { opened = Editing.Time })
        NavRow(t("companion.planned_what"), morning.what, { opened = Editing.Nothing }, valueLines = 3)
    }
    opened?.let { PlannedSheet(app, Schedule.MORNING, { opened = null }, it) }
}

@Composable
private fun LookingAfter(app: App) {
    val lookAfter = remember { LookAfter(app) }
    val care by lookAfter.state.collectAsState()
    var picking by remember { mutableStateOf(false) }
    fun change(next: (Care) -> Care) {
        lookAfter.update(next)
        app.schedules.arm()
    }
    RowCard {
        MarkRow(Mark.Switch, t("companion.care"), t("companion.care_detail"), care.on, { on -> change { it.copy(on = on) } })
        if (care.on) NavRow(t("companion.care_limit"), t("companion.care_times", "count" to care.limit), { picking = true })
    }
    if (picking) {
        val title = t("companion.care_limit")
        val labels = CARE_LIMITS.map { it to t("companion.care_times", "count" to it) }
        PickSheet(title, { picking = false }) {
            items(labels) { (count, label) ->
                Choose(label, null, null, count == care.limit) {
                    picking = false
                    change { it.copy(limit = count) }
                }
            }
        }
    }
}

/** What the phone lets omp see, and what leads to changing it. */
internal class Access(val calendar: Boolean, val listening: Boolean, val changeCalendar: () -> Unit, val changeNotices: () -> Unit)

@Composable
internal fun rememberAccess(): Access {
    val context = LocalContext.current
    val calendar = rememberPermission(CALENDAR)
    var listening by remember { mutableStateOf(false) }
    // It can be changed in the system settings while this page stays.
    LifecycleResumeEffect(Unit) {
        listening = NoticeListener.allowed(context)
        onPauseOrDispose {}
    }
    return Access(calendar.granted, listening, calendar.change) { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
}

/** Permissions the system asks for together, and what leads to changing them. */
internal class PhonePermission(val granted: Boolean, val change: () -> Unit)

@Composable
internal fun rememberPermission(names: Array<String>): PhonePermission {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var granted by remember { mutableStateOf(false) }
    // It can be changed in the system settings while the page stays.
    LifecycleResumeEffect(Unit) {
        granted = names.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        onPauseOrDispose {}
    }
    var couldAsk by remember { mutableStateOf(false) }
    fun rationale() = activity != null && names.any(activity::shouldShowRequestPermissionRationale)
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        granted = result.isNotEmpty() && result.values.all { it }
        // No rationale before or after a refusal: the system no longer shows its dialog.
        if (!granted && !couldAsk && !rationale()) openAppSettings(context)
    }
    return PhonePermission(granted) {
        if (granted) openAppSettings(context) else {
            couldAsk = rationale()
            request.launch(names)
        }
    }
}

/** Both are off until the user turns them on. */
@Composable
private fun AccessRows(app: App, onPickApps: () -> Unit) {
    val access = rememberAccess()
    RowCard {
        NavRow(t("companion.calendar"), t(if (access.calendar) "companion.allowed" else "companion.off"), access.changeCalendar)
    }
    val chosen by app.notices.apps.collectAsState()
    RowCard {
        NavRow(t("companion.notices"), t(if (access.listening) "companion.allowed" else "companion.off"), access.changeNotices)
        if (access.listening) {
            NavRow(t("companion.apps"), t("companion.apps_count", "count" to chosen.size), onPickApps)
        }
        Text(t("companion.notices_help"), style = Type.caption, color = colors.ink3)
        var forgetting by remember { mutableStateOf(false) }
        OmpButton(t("companion.notices_forget"), { forgetting = true }, kind = ButtonKind.Text)
        if (forgetting) ConfirmSheet(
            t("companion.notices_forget_title"), t("companion.notices_forget_lost"), t("companion.notices_forget"),
            { forgetting = false }, app.notices::forget,
        )
    }
}

@Composable
private fun Planned(app: App) {
    val schedules by app.schedules.all.collectAsState()
    val watches by app.watches.all.collectAsState()
    val planned = upcoming(app, schedules.filter { it.id != Schedule.MORNING })
    var shown by remember { mutableStateOf<Upcoming?>(null) }
    Heading(t("companion.planned"), Modifier.padding(horizontal = space4))
    RowCard {
        if (planned.isEmpty()) Empty(t("companion.planned_empty"))
        planned.forEach { NavRow(it.name, it.detail, { shown = it }, valueLines = 4) }
        if (watches.any { it.minutesBefore == null }) Text(t("watch.limit", "count" to WATCH_RUNS_A_DAY), Modifier.padding(bottom = space8), style = Type.caption, color = colors.ink3)
    }
    shown?.let { it.sheet { shown = null } }
}

/** Ways to the assistant from outside the app. */
@Composable
private fun Reach() {
    val context = LocalContext.current
    val label = t("omp.input", "name" to t("omp.name"))
    Heading(t("reach.title"), Modifier.padding(horizontal = space4))
    RowCard {
        val widgets = AppWidgetManager.getInstance(context)
        if (widgets.isRequestPinAppWidgetSupported) NavRow(t("reach.widget"), null, {
            widgets.requestPinAppWidget(ComponentName(context, QuickWidget::class.java), null, null)
        })
        if (Build.VERSION.SDK_INT >= 33) NavRow(t("reach.tile"), null, {
            context.getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(context, QuickTile::class.java), label, Icon.createWithResource(context, R.drawable.ic_notify), context.mainExecutor,
            ) {}
        })
        NavRow(t("reach.assist"), null, { context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) })
        Text(t("reach.assist_detail"), Modifier.padding(bottom = space8), style = Type.caption, color = colors.ink3)
    }
}

@Composable
private fun Remembered(app: App) {
    val memories by app.memories.all.collectAsState()
    val past by app.memories.past.collectAsState()
    val language = LocalLanguage.current
    var changes by remember { mutableStateOf(false) }
    Heading(t("companion.memories"), Modifier.padding(horizontal = space4))
    RowCard {
        if (memories.isEmpty()) Empty(t("companion.memories_empty"))
        memories.asReversed().forEach {
            Removable(it.text, null, t("companion.remove")) {
                val store = DreamStore(app)
                val back = app.memories.remove(it.id)
                store.refuse(it)
                deleted(language, language.text("companion.removed_memory")) {
                    back()
                    store.accept(it)
                }
            }
        }
        if (past.isNotEmpty()) NavRow(t("dream.changes"), t("dream.changes_count", "count" to past.size), { changes = true })
    }
    if (changes) ChangesSheet(app.memories, null) { changes = false }
}

@Composable
private fun ToDo(app: App) {
    val todos by app.todos.all.collectAsState()
    val open = todos.filter { it.done == null }
    val language = LocalLanguage.current
    val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(language.locale)
    Heading(t("companion.todos"), Modifier.padding(horizontal = space4))
    RowCard {
        if (open.isEmpty()) Empty(t("companion.todos_empty"))
        open.forEach {
            Removable(it.text, it.due?.let { due -> t("companion.todo_due", "date" to dates.format(due)) }, t("companion.remove_todo")) {
                deleted(language, language.text("companion.removed_todo"), app.todos.remove(it.id))
            }
        }
    }
}

@Composable
internal fun Removable(title: String, detail: String?, label: String, onRemove: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp),
    Arrangement.spacedBy(space8), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(vertical = space4)) {
        Text(title, style = Type.body, color = colors.ink)
        if (detail != null) Text(detail, style = Type.caption, color = colors.ink3)
    }
    OmpIconButton(Icons.Outlined.Close, label, onRemove)
}

@Composable
internal fun AppPicker(app: App, onBack: () -> Unit) = Framed(t("companion.apps"), onBack) {
    val context = LocalContext.current
    val chosen by app.notices.apps.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    // Ordered once: a row must not jump away when it is checked.
    val apps by produceState<List<LaunchableApp>?>(null) {
        val first = app.notices.apps.value
        value = withContext(Dispatchers.IO) { launchableApps(context, first) }
    }
    val all = apps ?: return@Framed
    var warning by rememberSaveable { mutableStateOf<String?>(null) }
    all.firstOrNull { it.id == warning }?.let { money ->
        MoneyWarning(money.name, onDismiss = { warning = null }) {
            app.notices.setChosen(money.id, true, warned = true)
            warning = null
        }
    }
    val typed = query.trim()
    val shown = if (typed.isEmpty()) all else all.filter { it.name.contains(typed, true) || it.id.contains(typed, true) }
    SearchField(query, { query = it }, t("companion.apps_search"), Modifier.padding(horizontal = space16, vertical = space8))
    if (shown.isEmpty()) Empty(t("companion.apps_none"))
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = space16)) {
        items(shown, key = { it.id }) {
            val money = BlockedApps.isMoney(it.id)
            MarkRow(Mark.Check, it.name, if (money) t("companion.money_detail") else null, it.id in chosen, { on ->
                if (on && money) warning = it.id else app.notices.setChosen(it.id, on)
            })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoneyWarning(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = ModalBottomSheet(
    onDismiss, sheetState = feltSheetState(),
    containerColor = colors.card, scrimColor = colors.scrim, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = space16, end = space16, bottom = space12),
        Arrangement.spacedBy(space12),
    ) {
        Text(t("companion.money_title", "app" to name), Modifier.semantics { heading() }, style = Type.heading, color = colors.ink)
        Text(t("companion.money_sent"), style = Type.body, color = colors.ink)
        Text(t("companion.money_screen"), style = Type.caption, color = colors.ink2)
        OmpButton(t("companion.money_allow"), onConfirm)
        OmpButton(t("companion.money_cancel"), onDismiss, kind = ButtonKind.Text)
    }
}

private fun launchableApps(context: Context, first: Set<String>): List<LaunchableApp> {
    val manager = context.packageManager
    val collator = Collator.getInstance()
    return manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .asSequence()
        .distinctBy { it.activityInfo.packageName }
        .filter { it.activityInfo.packageName != context.packageName && BlockedApps.mayReadNotices(it.activityInfo.packageName) }
        .map { LaunchableApp(it.activityInfo.packageName, it.activityInfo.applicationInfo.loadLabel(manager).toString()) }
        .sortedWith(compareBy<LaunchableApp> { it.id !in first }.thenComparator { a, b -> collator.compare(a.name, b.name) })
        .toList()
}

private fun openAppSettings(context: Context) = context.startActivity(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
)

@Composable
private fun clock(time: LocalTime): String =
    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(LocalLanguage.current.locale).format(time)
