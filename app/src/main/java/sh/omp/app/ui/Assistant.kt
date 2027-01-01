package sh.omp.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sh.omp.app.App
import sh.omp.app.acp.Entry
import sh.omp.app.companion.Memories
import sh.omp.app.companion.News
import sh.omp.app.companion.isDream
import sh.omp.app.companion.Schedule
import sh.omp.app.companion.Watch
import sh.omp.app.i18n.Language
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.t
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle

/** Something the assistant will tell: at a time, or when something happens. [sheet] shows it and changes it. */
class Upcoming(val id: String, val name: String, val detail: String, val on: Boolean, val sheet: @Composable (onDismiss: () -> Unit) -> Unit)

@Composable
internal fun upcoming(app: App, schedules: List<Schedule>): List<Upcoming> {
    val watches by app.watches.all.collectAsState()
    val language = LocalLanguage.current
    fun item(id: String, name: String, detail: String, on: Boolean) = Upcoming(id, name, detail, on) { PlannedSheet(app, id, it) }
    return schedules.map { item(it.id, it.name, language.describe(it) + "\n" + language.nextLine(it), it.enabled) } +
        watches.map { item(it.id, it.name, language.describe(it) + "\n" + language.nextLine(it, app.schedules.planned(it.id)), it.enabled) }
}

/** "카카오톡 알림 · 택배, 배송", "일정 30분 전". */
internal fun Language.describe(watch: Watch): String {
    val first = watch.minutesBefore?.let { text("watch.calendar", "minutes" to it) } ?: text("watch.notice", "app" to (watch.appName ?: text("watch.any_app")))
    return listOfNotNull(first, watch.words.joinToString().ifEmpty { null }).joinToString(" · ")
}

/** What the assistant's chat shows beyond a conversation. */
class Assistant(
    val name: String,
    val schedules: List<Upcoming>, val working: List<kotlin.Pair<String, () -> Unit>>,
    val delegate: (News) -> Unit, val handled: (News) -> Unit, val settings: () -> Unit,
    /** How the composer begins, once; see [sh.omp.app.Quick]. */
    val start: String? = null, val started: () -> Unit = {},
    val memories: Memories? = null,
) {
    /** The schedule a step has just made, which is shown as a card instead of a step. */
    internal fun schedule(entries: List<Entry>): Upcoming? {
        val id = entries.asReversed().firstNotNullOfOrNull { (it as? Entry.Tool)?.takeIf { tool -> "schedule_create" in tool.title || "schedule_update" in tool.title || "watch_create" in tool.title }?.output?.let(MADE::find)?.groupValues?.get(1) }
        return schedules.firstOrNull { it.id == id }
    }

    private companion object {
        val MADE = Regex("schedule:(\\w+)")
    }
}

@Composable
internal fun AssistantTop(assistant: Assistant, running: Boolean, onBack: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf<Upcoming?>(null) }
    val scheduled = assistant.schedules.count { it.on }
    Row(Modifier.fillMaxWidth().padding(horizontal = space4), verticalAlignment = Alignment.CenterVertically) {
        OmpIconButton(Icons.AutoMirrored.Outlined.ArrowBack, t("common.back"), onBack)
        Row(
            Modifier.weight(1f).pressable({ open = true }, shape = RoundedCornerShape(12.dp), role = Role.Button).heightIn(min = 48.dp).padding(end = space8),
            Arrangement.spacedBy(space8), Alignment.CenterVertically,
        ) {
            MiniPlanet(if (running) PlanetState.Run else PlanetState.Idle, colors.isLight)
            Column(Modifier.weight(1f)) {
                Text(assistant.name, Modifier.semantics { heading() }, style = Type.bodyStrong, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (assistant.working.isEmpty() && scheduled == 0) t("omp.activity_none")
                    else t("omp.header", "tasks" to assistant.working.size, "scheduled" to scheduled),
                    style = Type.caption, color = colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(22.dp), tint = colors.ink3)
        }
        OmpIconButton(Icons.Outlined.Settings, t("settings.companion", "name" to assistant.name), assistant.settings)
    }
    if (open) {
        val none = t("omp.activity_none")
        PickSheet(t("omp.activity"), { open = false }) {
            if (assistant.working.isEmpty() && assistant.schedules.isEmpty()) item { Text(none, Modifier.padding(space12), style = Type.body, color = colors.ink3) }
            items(assistant.working) { (title, show) -> Choose(title, t("hub.section.running"), null, false) { open = false; show() } }
            items(assistant.schedules, key = { it.id }) { schedule ->
                Column(
                    Modifier.fillMaxWidth().pressable({ open = false; shown = schedule }, shape = RoundedCornerShape(12.dp), role = Role.Button)
                        .heightIn(min = 48.dp).padding(horizontal = space12, vertical = space8),
                ) {
                    Text(schedule.name, style = Type.body, color = colors.ink)
                    Text(schedule.detail, style = Type.caption, color = colors.ink3)
                }
            }
        }
    }
    shown?.let { it.sheet { shown = null } }
}

/** "매일 오전 8:00", "월, 수 오전 8:00", "1월 2일 오전 8:00". */
internal fun Language.describe(schedule: Schedule): String =
    if (schedule.days.size == DayOfWeek.entries.size) text("omp.schedule.daily", "time" to clock(schedule))
    else days(schedule) + " " + clock(schedule)

internal fun Language.clock(schedule: Schedule): String =
    clock(schedule.time.atDate(LocalDate.now()).atZone(schedule.zone).toInstant(), schedule.zone)

/** "매일", "월, 수", a date, or that it does not repeat. */
internal fun Language.days(schedule: Schedule): String = when {
    schedule.days.size == DayOfWeek.entries.size -> text("companion.every_day")
    schedule.days.isNotEmpty() -> schedule.days.sorted().joinToString { it.getDisplayName(TextStyle.SHORT, locale) }
    else -> schedule.date?.format(java.time.format.DateTimeFormatter.ofPattern(text("time.pattern.day"), locale)) ?: text("companion.once")
}

private fun Language.clock(at: Instant, zone: ZoneId): String =
    at.atZone(zone).format(java.time.format.DateTimeFormatter.ofPattern(text("time.pattern.clock"), locale))

@Composable
internal fun Bubble(content: @Composable () -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    Column(
        Modifier.widthIn(max = maxWidth * 0.9f).background(colors.card, RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp)).padding(horizontal = space12, vertical = space8),
    ) { content() }
}

/** The time, when an hour or a day lies between this message and the one before. [lines] run from newest to oldest. */
@Composable
internal fun WhenSaid(entry: Entry.User, lines: List<Line>, at: Int) {
    val said = entry.at ?: return
    val before = lines.drop(at + 1).firstNotNullOfOrNull { (it.entries.first() as? Entry.User)?.at }
    val zone = ZoneId.systemDefault()
    fun day(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    if (before != null && said - before < 3_600_000 && day(before) == day(said)) return
    val language = LocalLanguage.current
    val clock = language.clock(Instant.ofEpochMilli(said), zone)
    val date = day(said)
    val today = LocalDate.now(zone)
    val name = when (date) {
        today -> t("time.today")
        today.minusDays(1) -> t("time.yesterday")
        else -> date.format(java.time.format.DateTimeFormatter.ofPattern(t("time.pattern.day"), language.locale))
    }
    Text("$name $clock", Modifier.fillMaxWidth(), style = Type.caption, color = colors.ink3, textAlign = TextAlign.Center)
}

@Composable
internal fun NewsCard(news: News, assistant: Assistant?) = Card(Modifier.fillMaxWidth()) {
    var later by remember(news.id) { mutableStateOf(false) }
    Text(news.title, style = Type.heading, color = colors.ink)
    if (news.body.isNotBlank()) Markdown(news.body)
    news.late?.let { Text(t("omp.schedule.late", "duration" to Format.duration(it.toMillis(), LocalLanguage.current)), style = Type.caption, color = colors.ink3) }
    for (proposal in news.proposals) Column(Modifier.padding(top = space8)) {
        Text(proposal.title, style = Type.bodyStrong, color = if (proposal.done) colors.ink3 else colors.ink)
        // The whole request is shown: it was written from text others may have a hand in.
        Text(proposal.prompt, style = Type.caption, color = colors.ink3)
        if (proposal.done) Text(t("omp.delegated"), style = Type.caption, color = colors.run)
    }
    // There is nothing to deal with in a dream, only something to take back.
    if (news.isDream()) {
        assistant?.memories?.let { DreamtChanges(it, news.id) }
        return@Card
    }
    val open = news.proposals.count { !it.done }
    if (news.handled) Text(t("omp.handled"), Modifier.padding(top = space4), style = Type.caption, color = colors.ink3)
    if (open > 0 && !later && !news.handled && assistant != null) Pair(
        t("omp.later"), { later = true }, t("omp.delegate", "count" to open), { assistant.delegate(news) }, Modifier.padding(top = space12),
    )
    if (!news.handled && assistant != null) OmpButton(t("omp.handle"), { assistant.handled(news) }, Modifier.padding(top = space4), ButtonKind.Text)
}

@Composable
internal fun ScheduleCard(schedule: Upcoming, assistant: Assistant?) = Card(Modifier.fillMaxWidth()) {
    var shown by remember(schedule.id) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .then(if (assistant != null) Modifier.pressable({ shown = true }, shape = RowShape, role = Role.Button) else Modifier)
            .heightIn(min = 48.dp),
        Arrangement.spacedBy(space12), Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Schedule, null, Modifier.size(22.dp), tint = colors.ink3)
        Column(Modifier.weight(1f)) {
            Text(schedule.name, style = Type.bodyStrong, color = colors.ink)
            Text(schedule.detail, style = Type.caption, color = colors.ink3)
        }
        if (assistant != null) Icon(Icons.Outlined.ChevronRight, null, Modifier.size(22.dp), tint = colors.ink3)
    }
    if (shown) schedule.sheet { shown = false }
}
