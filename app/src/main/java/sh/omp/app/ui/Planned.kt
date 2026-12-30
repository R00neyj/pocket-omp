package sh.omp.app.ui

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import sh.omp.app.App
import sh.omp.app.companion.LastRun
import sh.omp.app.companion.Outcome
import sh.omp.app.companion.Schedule
import sh.omp.app.companion.Watch
import sh.omp.app.companion.changed
import sh.omp.app.companion.morningNews
import sh.omp.app.companion.nextFire
import sh.omp.app.i18n.Language
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.t
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

private const val MAX_WHAT = 2000

/** "오전 8:00" today, "1월 2일 오전 8:00" otherwise. */
private fun Language.at(instant: Instant): String {
    val zone = ZoneId.systemDefault()
    val moment = instant.atZone(zone)
    val clock = moment.format(DateTimeFormatter.ofPattern(text("time.pattern.clock"), locale))
    return if (moment.toLocalDate() == Instant.now().atZone(zone).toLocalDate()) clock
    else moment.format(DateTimeFormatter.ofPattern(text("time.pattern.day"), locale)) + " " + clock
}

internal fun Language.nextLine(schedule: Schedule): String =
    if (!schedule.enabled) text("companion.off")
    else nextFire(schedule, Instant.now())?.let { text("companion.next", "time" to at(it)) }.orEmpty()

internal fun Language.nextLine(watch: Watch, planned: Instant?): String = when {
    !watch.enabled -> text("companion.off")
    planned != null -> text("companion.next", "time" to at(planned))
    else -> text("companion.next_event")
}

private fun Language.lastLine(run: LastRun?): String {
    if (run == null) return text("companion.last_none")
    val result = when (run.outcome) {
        Outcome.Told -> "companion.result_told"
        Outcome.Nothing -> "companion.result_nothing"
        Outcome.Failed -> "companion.result_failed"
    }
    return text("companion.last", "time" to at(run.at), "result" to text(result))
}

internal enum class Editing { Nothing, Time, Days, Text, Removal }

/**
 * One planned schedule or watch with everything that can be done to it. With [start] it opens on that
 * editor alone and closes once it is saved.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlannedSheet(app: App, id: String, onDismiss: () -> Unit, start: Editing = Editing.Nothing) {
    val schedules by app.schedules.all.collectAsState()
    val watches by app.watches.all.collectAsState()
    val results by app.schedules.results.collectAsState()
    val language = LocalLanguage.current
    val watch = watches.firstOrNull { it.id == id }
    val morning = morningNews(schedules, language)
    val schedule = if (watch != null) null else schedules.firstOrNull { it.id == id } ?: morning.takeIf { id == Schedule.MORNING }
    if (watch == null && schedule == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    var editing by rememberSaveable { mutableStateOf(start) }
    val done = { if (start == Editing.Nothing) editing = Editing.Nothing else onDismiss() }
    fun change(time: LocalTime? = null, days: Set<DayOfWeek>? = null, what: String? = null, name: String? = null) {
        app.schedules.add(changed(schedule!!, Instant.now(), name, what, time, days, zone = ZoneId.systemDefault()))
    }
    ModalBottomSheet(
        onDismiss, sheetState = feltSheetState(),
        containerColor = colors.card, scrimColor = colors.scrim, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        BackHandler(editing != start) { editing = start }
        CompositionLocalProvider(LocalOnCard provides true) {
            Column(
                Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start = space16, end = space16, bottom = space12),
                Arrangement.spacedBy(space12),
            ) {
                Text(watch?.name ?: schedule!!.name, Modifier.semantics { heading() }, style = Type.heading, color = colors.ink)
                when (editing) {
                    Editing.Nothing -> {
                        val past = schedule != null && !schedule.enabled && nextFire(schedule.copy(enabled = true), Instant.now()) == null
                        Text(t(if (watch != null) "companion.kind_watch" else "companion.kind_time"), style = Type.caption, color = colors.ink3)
                        MarkRow(
                            Mark.Switch, t("companion.planned_on"), if (past) t("companion.past") else null,
                            watch?.enabled ?: schedule!!.enabled,
                            { on -> if (watch != null) app.watches.set(watch.copy(enabled = on)) else app.schedules.add(schedule!!.copy(enabled = on)) },
                            enabled = !past,
                        )
                        if (watch != null) {
                            Text(language.describe(watch), style = Type.body, color = colors.ink)
                        } else {
                            NavRow(t("companion.planned_time"), language.clock(schedule!!), { editing = Editing.Time })
                            NavRow(t("companion.planned_days"), language.days(schedule), { editing = Editing.Days }, valueLines = 3)
                        }
                        Text(t("companion.planned_what"), style = Type.captionStrong, color = colors.ink2)
                        SelectionContainer { Text(watch?.what ?: schedule!!.what, style = Type.body, color = colors.ink) }
                        OmpButton(t("companion.planned_edit"), { editing = Editing.Text }, kind = ButtonKind.Quiet)
                        Column {
                            Text(
                                if (watch != null) language.nextLine(watch, app.schedules.planned(id)) else language.nextLine(schedule!!),
                                style = Type.caption, color = colors.ink3,
                            )
                            Text(language.lastLine(results[id]), style = Type.caption, color = colors.ink3)
                        }
                        // The morning news that was never turned on has nothing to remove.
                        if (watch != null || schedules.any { it.id == id }) OmpButton(t("screen_control.remove"), { editing = Editing.Removal }, kind = ButtonKind.Text)
                    }
                    Editing.Time -> {
                        val state = rememberTimePickerState(schedule!!.time.hour, schedule.time.minute, DateFormat.is24HourFormat(LocalContext.current))
                        TimePicker(state, Modifier.align(Alignment.CenterHorizontally))
                        OmpButton(t("companion.save"), {
                            change(time = LocalTime.of(state.hour, state.minute))
                            done()
                        })
                    }
                    Editing.Days -> {
                        var picked by rememberSaveable { mutableStateOf(schedule!!.days.joinToString(",") { it.name }) }
                        val days = picked.split(',').filter { it.isNotEmpty() }.mapTo(LinkedHashSet()) { DayOfWeek.valueOf(it) }
                        Column {
                            for (day in DayOfWeek.entries) MarkRow(Mark.Check, day.getDisplayName(TextStyle.FULL, language.locale), null, day in days, { on ->
                                picked = (if (on) days + day else days - day).joinToString(",") { it.name }
                            })
                        }
                        OmpButton(t("companion.save"), {
                            if (days != schedule!!.days) change(days = days)
                            done()
                        }, enabled = id != Schedule.MORNING || days.isNotEmpty())
                    }
                    Editing.Text -> {
                        var text by rememberSaveable { mutableStateOf(watch?.what ?: schedule!!.what) }
                        Field(text, { text = it.take(MAX_WHAT) }, t("companion.planned_what"), kind = FieldKind.Lines)
                        OmpButton(t("companion.save"), {
                            if (watch != null) app.watches.set(watch.copy(what = text.trim())) else change(what = text.trim())
                            done()
                        }, enabled = text.isNotBlank())
                        val usual = language.text("companion.morning_what")
                        if (id == Schedule.MORNING && schedule!!.what != usual) OmpButton(t("advanced.reset"), {
                            change(what = usual, name = language.text("companion.morning"))
                            done()
                        }, kind = ButtonKind.Text)
                    }
                    Editing.Removal -> {
                        Text(t("companion.remove_confirm"), style = Type.body, color = colors.ink)
                        Pair(t("companion.cancel"), { editing = Editing.Nothing }, t("screen_control.remove"), {
                            if (watch != null) app.watches.remove(id) else app.schedules.remove(id)
                            onDismiss()
                        })
                    }
                }
            }
        }
    }
}
