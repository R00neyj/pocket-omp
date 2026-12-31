package sh.omp.app.ui

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import sh.omp.app.App
import sh.omp.app.acp.AccountLimits
import sh.omp.app.acp.AgentStatus
import sh.omp.app.acp.Limit
import sh.omp.app.acp.RpcException
import sh.omp.app.acp.SessionUsage
import sh.omp.app.acp.Spent
import sh.omp.app.acp.parseLimits
import sh.omp.app.acp.providerName
import sh.omp.app.acp.readUsage
import sh.omp.app.acp.sessionName
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.t

/** Null while omp is being asked; [accounts] is null when it could not say. */
internal class Limits(val accounts: List<AccountLimits>?, val error: String? = null)

internal suspend fun askLimits(app: App) = try {
    Limits(parseLimits(app.agent.usageReports()))
} catch (e: RpcException) {
    Limits(null, e.message)
} catch (e: IOException) {
    Limits(null, e.message)
}

internal class Group(val key: String, val name: String, val detail: String?, val spent: Spent)

/** What is left of each account's limits, and what the conversations on this phone have spent. */
@Composable
internal fun UsageSettings(app: App, onBack: () -> Unit) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    var again by remember { mutableIntStateOf(0) }
    val status = app.agent.status
    val limits by produceState<Limits?>(null, status, again) {
        value = null
        value = when (status) {
            is AgentStatus.Ready -> askLimits(app)
            is AgentStatus.Failed -> Limits(null, status.message.lineSequence().first())
            AgentStatus.Stopped -> Limits(null)
            AgentStatus.Starting -> null
        }
    }
    val sessions by produceState<List<SessionUsage>?>(null) {
        value = withContext(Dispatchers.IO) {
            val context = coroutineContext
            readUsage(app.environment.sessions, System.currentTimeMillis(), check = { context.ensureActive() })
        }
    }
    val untitled = t("usage.untitled")
    val companion = app.settings.companionName.value ?: t("omp.name")
    val known = app.agent.sessions
    fun projectName(cwd: String) = if (cwd == app.agent.companionHome.path) companion else File(cwd).name
    fun spentIn(session: SessionUsage) = if (days == 7) session.week else session.month
    val shown = remember(sessions, days) { sessions.orEmpty().filter { !spentIn(it).none } }
    val projects = remember(shown, days, companion) {
        shown.groupBy { it.cwd }.map { (cwd, list) -> Group(cwd, projectName(cwd), null, list.fold(Spent()) { sum, it -> sum + spentIn(it) }) }
            .sortedByDescending { it.spent.cost }
    }
    val byCost = remember(shown, days, companion, untitled, known) {
        shown.sortedByDescending { spentIn(it).cost }.map { session ->
            val home = app.agent.companionHome.path
            val title = sessionName(session, home, companion, known.firstOrNull { it.id == session.id }?.title, untitled)
            Group(session.id, title, projectName(session.cwd).takeIf { session.cwd != home }, spentIn(session))
        }
    }

    val daily = remember(shown, days) {
        val today = LocalDate.now()
        (days - 1L downTo 0).map { ago -> today.minusDays(ago).let { day -> Day(day, shown.fold(Spent()) { sum, it -> sum + (it.days[day.toEpochDay()] ?: Spent()) }) } }
    }

    Framed(t("settings.usage"), onBack) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(space16), verticalArrangement = Arrangement.spacedBy(space12)) {
            item("limits") {
                Card(Modifier.fillMaxWidth()) { LimitList(limits) { if (status !is AgentStatus.Ready) app.agent.start(); again++ } }
            }
            item("period") {
                Column(verticalArrangement = Arrangement.spacedBy(space8)) {
                    Pair(
                        t("usage.days", "count" to 7), { days = 7 }, t("usage.days", "count" to 30), { days = 30 },
                        startKind = if (days == 7) ButtonKind.Primary else ButtonKind.Quiet,
                        endKind = if (days == 30) ButtonKind.Primary else ButtonKind.Quiet,
                    )
                    Text(t("usage.cost_note"), style = Type.caption, color = colors.ink3)
                }
            }
            if (sessions == null) item("loading") { Text(t("usage.loading"), style = Type.caption, color = colors.ink3) }
            else if (shown.isEmpty()) item("none") { Text(t("usage.none"), style = Type.body, color = colors.ink2) }
            else {
                item("total") {
                    Card(Modifier.fillMaxWidth()) {
                        SpentRow(Group("total", t("usage.total"), null, projects.fold(Spent()) { sum, it -> sum + it.spent }))
                        DayBars(daily)
                    }
                }
                item("projects-title") { Text(t("usage.projects"), style = Type.bodyStrong, color = colors.ink) }
                items(projects, key = { "p:" + it.key }) { Card(Modifier.fillMaxWidth()) { SpentRow(it, projects) } }
                item("sessions-title") { Text(t("usage.sessions"), style = Type.bodyStrong, color = colors.ink) }
                items(byCost, key = { "s:" + it.key + it.detail }) { Card(Modifier.fillMaxWidth()) { SpentRow(it, byCost) } }
            }
        }
    }
}

/** What is compared: money, or tokens where nothing has a price. */
private fun sizes(all: List<Spent>): List<Double> = if (all.any { it.cost > 0 }) all.map { it.cost } else all.map { it.tokens.toDouble() }

/** With [among], a bar shows it beside the largest of them. */
@Composable
internal fun SpentRow(group: Group, among: List<Group> = emptyList()) = Column(verticalArrangement = Arrangement.spacedBy(space8)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(space12), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(group.name, style = Type.body, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            group.detail?.let { Text(it, style = Type.caption, color = colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Format.cost(group.spent.cost), style = Type.captionNumber, color = colors.ink)
            Text(t("usage.tokens", "count" to Format.tokens(group.spent.tokens)), style = Type.captionNumber, color = colors.ink3)
        }
    }
    val sizes = remember(among) { sizes(among.map { it.spent }) }
    val most = sizes.maxOrNull() ?: 0.0
    // Alone it would always be full.
    if (sizes.size > 1 && most > 0) ShareBar((sizes[among.indexOf(group)] / most).toFloat())
}

internal class Day(val date: LocalDate, val spent: Spent)

/** A bar for each day. A touch tells what one stands for. */
@Composable
internal fun DayBars(days: List<Day>) {
    val locale = LocalLanguage.current.locale
    val format = remember(locale) { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale) }
    val sizes = remember(days) { sizes(days.map { it.spent }) }
    val most = sizes.max()
    var picked by remember(days) { mutableStateOf<Int?>(null) }
    val ink = colors.ink
    val rest = colors.ink3
    val line = colors.line
    val said = t("usage.daily")
    Column(Modifier.padding(top = space12), Arrangement.spacedBy(space8)) {
        val day = picked?.let(days::get)
        Text(
            if (day == null) t("usage.daily_hint")
            else listOf(day.date.format(format), Format.cost(day.spent.cost), t("usage.tokens", "count" to Format.tokens(day.spent.tokens))).joinToString(" · "),
            style = Type.captionNumber, color = if (day == null) colors.ink3 else colors.ink,
        )
        Canvas(
            Modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = said }.pointerInput(days) {
                detectTapGestures { at -> (at.x / size.width * days.size).toInt().coerceIn(days.indices).let { picked = if (picked == it) null else it } }
            },
        ) {
            val step = size.width / days.size
            val width = minOf(step * 0.7f, 28.dp.toPx())
            val low = 2.dp.toPx()
            val round = CornerRadius(minOf(3.dp.toPx(), width / 2))
            sizes.forEachIndexed { at, value ->
                val height = if (value > 0) maxOf(low * 2, (size.height * value / most).toFloat()) else low
                val color = if (value <= 0) line else if (picked == null || picked == at) ink else rest
                drawRoundRect(color, Offset(step * at + (step - width) / 2, size.height - height), Size(width, height), round)
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            for (end in listOf(days.first(), days.last())) Text(end.date.format(format), style = Type.captionNumber, color = colors.ink3)
        }
    }
}

/** With [provider], only the accounts of the one in use. An API key has no limits, and those of another account would mislead. */
@Composable
internal fun LimitList(limits: Limits?, provider: String? = null, onRetry: () -> Unit) = Column {
    Text(t("usage.limits"), style = Type.bodyStrong, color = colors.ink)
    val accounts = limits?.accounts?.filter { provider == null || it.provider == provider }
    when {
        limits == null -> Text(t("usage.loading"), style = Type.caption, color = colors.ink3)
        accounts == null -> {
            Text(t("usage.limits_failed"), style = Type.caption, color = colors.ink2)
            limits.error?.let { Text(it, style = Type.caption, color = colors.red, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            OmpButton(t("common.retry"), onRetry, kind = ButtonKind.Quiet)
        }
        accounts.isEmpty() -> Text(t("usage.limits_none"), style = Type.caption, color = colors.ink2)
        else -> {
            val language = LocalLanguage.current
            val now = System.currentTimeMillis()
            for (account in accounts) Column(Modifier.padding(top = space8), Arrangement.spacedBy(space12)) {
                Text(listOfNotNull(providerName(account.provider), account.account).joinToString(" · "), style = Type.body, color = colors.ink)
                if (account.limits.isEmpty()) Text(t("usage.account_none"), style = Type.caption, color = colors.ink3)
                for (limit in account.limits) Column(verticalArrangement = Arrangement.spacedBy(space4)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(space12)) {
                        Text(listOfNotNull(limit.label, limit.window).joinToString(" · "), Modifier.weight(1f), style = Type.caption, color = colors.ink2)
                        Text(leftText(limit), style = Type.captionNumber, color = colors.ink)
                    }
                    limit.left?.let { ShareBar(it.toFloat(), if (it <= 0.1) colors.red else colors.ink) }
                    limit.resetsAt?.takeIf { it > now }?.let {
                        Text(t("usage.resets_in", "time" to Format.duration(it - now, language)), style = Type.captionNumber, color = colors.ink3)
                    }
                }
            }
        }
    }
}

@Composable
private fun leftText(limit: Limit): String {
    val left = limit.left
    fun number(value: Double) = if (limit.unit == "usd") Format.cost(value) else "${Format.tokens(value.toLong())} ${limit.unit}"
    return when {
        // Neither empty nor full until it really is.
        left != null -> t("usage.left", "percent" to (Format.percent((left * 10_000).toInt(), 10_000) ?: 0))
        limit.remaining != null -> t("usage.left_amount", "amount" to number(limit.remaining))
        limit.used != null -> t("usage.used_amount", "amount" to number(limit.used))
        else -> t("usage.unknown")
    }
}
