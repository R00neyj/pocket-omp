package sh.omp.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import kotlinx.coroutines.launch
import androidx.compose.runtime.derivedStateOf
import kotlinx.coroutines.delay
import sh.omp.app.acp.Question
import sh.omp.app.acp.SubAgent
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.original
import sh.omp.app.i18n.t

/** What the hub shows, free of the agent so that extreme values can be tried. */
@Immutable
class HubState(val waiting: List<Waiting>, val running: List<Running>, val done: List<Done>, val problem: String? = null, val assistant: Assistant? = null, /** Set while the phone shows none of the app's notifications: turns them on. */ val notifications: (() -> Unit)? = null, /** Finished sessions put away from [done]. */ val archived: List<Done> = emptyList()) {
    /** The lasting chat. [news] counts cards the user has not seen. */
    class Assistant(val name: String, val last: String?, val time: String?, val news: Int, val running: Boolean, override val id: String = "", override val open: () -> Unit) : Session {
        override val key get() = id
        override val title get() = name
        override val project: String? get() = null
    }

    /** What the search finds it by. */
    interface Session {
        val key: String
        /** The conversation's own id. */
        val id: String get() = key
        val title: String
        val project: String?
        val open: () -> Unit
        val archived: Boolean get() = false
    }

    /** [approve] is null when the request needs more than a yes. */
    class Waiting(override val key: String, override val title: String, val command: String, val approve: (() -> Unit)?, /** What the command does, instead of the command. */ val question: Question? = null, override val project: String? = null, /** The key of what is asked, when it is not about a command. */ val asks: String = "approval.card_title", override val open: () -> Unit) : Session {
        override val id get() = key.substringBefore(' ')
    }
    class Running(override val key: String, override val title: String, val activity: String?, val startedAt: Long, val done: Int, val total: Int, val agents: List<SubAgent> = emptyList(), override val project: String? = null, override val open: () -> Unit) : Session
    class Done(override val key: String, override val title: String, val result: String?, val time: String, val delete: (() -> Unit)? = null, /** Replies not seen yet. */ val unread: Int = 0, override val project: String? = null, val rename: ((String) -> Unit)? = null, /** Puts it away, or takes it out again when [archived]. */ val archive: (() -> Unit)? = null, override val archived: Boolean = false, override val open: () -> Unit) : Session

    val sessions: List<Session> get() = waiting + running + done + archived + listOfNotNull(assistant?.takeIf { it.id.isNotEmpty() })
    val planet = if (waiting.isNotEmpty()) PlanetState.Wait else if (running.isNotEmpty()) PlanetState.Run else PlanetState.Idle
}

private const val WAITING_SHOWN = 3
private const val DONE_SHOWN = 5
private const val MAX_SQUARES = 12
/** Longer commands are approved where they can be read whole. */
private const val COMMAND_LINES = 3
/** A finger aimed at what was there before must not approve. */
const val APPROVE_DELAY_MS = 500L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Hub(
    state: HubState, onSettings: () -> Unit, onRetry: () -> Unit, /** Syncs when the list is pulled down, and says whether it went well; null while sync is off. */ pull: (suspend () -> Boolean)? = null,
    notices: Notices? = null, texts: SessionTexts? = null, onFind: (id: String, query: String) -> Unit = { _, _ -> }, composer: @Composable () -> Unit,
) {
    var allWaiting by rememberSaveable { mutableStateOf(false) }
    var allDone by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    // The session a long press picked. Kept here: the keyboard can push its row off the list, and the sheet must stay.
    var held by rememberSaveable { mutableStateOf<String?>(null) }
    var archive by rememberSaveable { mutableStateOf(false) }
    // Emptied, it must not open by itself when the next session is put away.
    LaunchedEffect(state.archived.isEmpty()) { if (state.archived.isEmpty()) archive = false }
    val pane = colors.pane
    val bar = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
    Column(Modifier.fillMaxSize().thinSides().background(pane).navigationBarsPadding().imePadding()) {
        val list = rememberLazyListState()
        val drag = rememberPullToRefreshState()
        val pulled = remember { HubPull { drag.distanceFraction } }
        // The pull is changing the planet's height. A sync holds it still at exactly 1.
        val resizing = remember { derivedStateOf { pulled.fraction().let { it > 0f && !(pulled.syncing && it == 1f) } } }
        val rows: @Composable () -> Unit = {
            LazyColumn(
                Modifier.fillMaxSize().drawWithContent {
                    drawContent()
                    // The planet thins out under the clock by itself; rows would run into it.
                    if (list.firstVisibleItemIndex > 0) drawRect(pane, size = Size(size.width, bar))
                    // Rows thin out above the composer instead of being cut by its edge.
                    val fade = space24.toPx()
                    drawRect(Brush.verticalGradient(listOf(pane.copy(alpha = 0f), pane), size.height - fade, size.height), Offset(0f, size.height - fade), Size(size.width, fade))
                },
                list, contentPadding = PaddingValues(bottom = space24),
            ) {
                item(key = "planet") { HeroPlanet(state.planet, colors.isLight, pull = pulled) }
                item(key = "title") {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = space8), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            pullTitle(drag, pulled) ?: when {
                                state.waiting.isNotEmpty() -> t("hub.title.waiting", "count" to state.waiting.size)
                                state.running.isNotEmpty() -> t("hub.title.running", "count" to state.running.size)
                                (state.assistant?.news ?: 0) > 0 -> t("hub.title.news", "count" to state.assistant!!.news)
                                else -> t("hub.title.idle")
                            },
                            Modifier.weight(1f).semantics { heading() }, style = Type.title, color = colors.ink,
                        )
                        if (state.sessions.isNotEmpty()) OmpIconButton(Icons.Outlined.Search, t("hub.search"), { searching = true })
                        OmpIconButton(Icons.Outlined.Settings, t("hub.settings"), onSettings)
                    }
                }
                state.problem?.let { problem ->
                    item(key = "problem") {
                        Card(Modifier.section(space4)) {
                            Text(t("hub.start_failed"), style = Type.heading, color = colors.ink)
                            Text(problem, style = Type.caption, color = colors.ink3, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            OmpButton(t("common.retry"), onRetry, Modifier.padding(top = space8), ButtonKind.Quiet)
                        }
                    }
                }
                state.notifications?.let { turnOn ->
                    item(key = "notifications") {
                        Card(Modifier.section(space4)) {
                            Text(t("notifications.off"), style = Type.heading, color = colors.ink)
                            Text(t("notifications.off_why"), style = Type.body, color = colors.ink2)
                            OmpButton(t("notifications.turn_on"), turnOn, Modifier.padding(top = space8), icon = Icons.Outlined.Notifications)
                        }
                    }
                }
                val asked = if (allWaiting) state.waiting else state.waiting.take(WAITING_SHOWN)
                itemsIndexed(asked, key = { _, it -> "ask " + it.key }) { i, it -> Ask(it, Modifier.section(if (i == 0) space4 else space8).then(itemMotion(resizing))) }
                if (asked.size < state.waiting.size) item(key = "more") {
                    val rest = t("hub.more", "count" to state.waiting.size - asked.size)
                    OmpButton(rest, { allWaiting = true }, Modifier.section(space4), ButtonKind.Text)
                }
                state.assistant?.let { item(key = "omp") { AssistantRow(it, Modifier.section(space8)) } }
                if (state.running.isNotEmpty()) {
                    section("running") { t("hub.section.running") }
                    rows(state.running, { it.key }, resizing) { RunningRow(it) }
                }
                if (state.done.isNotEmpty()) {
                    section("done") { t("hub.section.done") }
                    val shown = if (allDone) state.done else state.done.take(DONE_SHOWN)
                    rows(shown, { it.key }, resizing) { row ->
                        TaskRow(row.title, row.time, row.open, { held = row.key }, row.unread) { row.result?.let { result -> OneLine(result) } }
                    }
                    if (shown.size < state.done.size) item(key = "all") { OmpButton(t("hub.see_all"), { allDone = true }, Modifier.section(space4), ButtonKind.Text) }
                }
                if (state.archived.isNotEmpty()) item(key = "archive") {
                    OmpButton(t("hub.archive", "count" to state.archived.size), { archive = true }, Modifier.section(space4), ButtonKind.Text, icon = Icons.Outlined.Archive)
                }
                item(key = "credit") { Credit() }
            }
        }
        Box(Modifier.weight(1f)) { if (pull == null) rows() else Pulled(drag, pulled, pull, rows) }
        notices?.let { Notice(it, Modifier.padding(start = space16, end = space16, bottom = space8)) }
        composer()
    }
    if (searching) SessionSearch(state.sessions, texts, onFind) { searching = false }
    // One sheet at a time: what a long press opens takes the archive's place until it closes.
    if (archive && held == null && state.archived.isNotEmpty()) ArchiveSheet(state.archived, { held = it.key }) { archive = false }
    held?.let { key -> (state.done.firstOrNull { it.key == key } ?: state.archived.firstOrNull { it.key == key })?.let { SessionSheets(it) { held = null } } }
}

@Composable
private fun ArchiveSheet(sessions: List<HubState.Done>, onHold: (HubState.Done) -> Unit, onDismiss: () -> Unit) = PickSheet(t("hub.archive_title"), onDismiss) {
    items(sessions, key = { it.key }) { row ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TaskRow(row.title, row.time, { onDismiss(); row.open() }, { onHold(row) }, row.unread) { row.result?.let { OneLine(it) } }
            }
            row.archive?.let { OmpIconButton(Icons.Outlined.Unarchive, t("session.unarchive"), it) }
        }
    }
}

/** The planet and the title show how far it is and what goes on; there is no spinner. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Pulled(state: PullToRefreshState, pulled: HubPull, pull: suspend () -> Boolean, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    fun start(): Boolean {
        if (!pulled.syncing) scope.launch {
            pulled.syncing = true
            pulled.well = false
            try {
                pulled.well = pull()
            } finally {
                pulled.syncing = false
            }
        }
        return true
    }
    val label = t("sync.now")
    val view = LocalView.current
    val ready by remember { derivedStateOf { state.distanceFraction >= 1f && !pulled.syncing } }
    LaunchedEffect(ready) { if (ready && !pulled.syncing) view.feel(Tap.Press) }
    PullToRefreshBox(
        pulled.syncing, { start() },
        // Pulling is out of reach for a screen reader.
        Modifier.fillMaxSize().semantics { customActions = listOf(CustomAccessibilityAction(label, ::start)) }, state, indicator = {},
    ) { content() }
}

/** What to say instead of the title, or null while nobody pulls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun pullTitle(state: PullToRefreshState, pulled: HubPull): String? {
    val step by remember { derivedStateOf { if (pulled.syncing) 3 else if (state.distanceFraction >= 1f) 2 else if (state.distanceFraction > .25f) 1 else 0 } }
    // On its way back after a sync it is not being pulled.
    var back by remember { mutableStateOf(false) }
    LaunchedEffect(step) { if (step == 3) back = true else if (step == 0) back = false }
    return if (step == 3) t("sync.running") else if (back || step == 0) null else t(if (step == 2) "sync.release" else "sync.pull")
}

private fun Modifier.section(top: androidx.compose.ui.unit.Dp) = padding(start = space16, end = space16, top = top)

private fun LazyListScope.section(key: String, name: @Composable () -> String) = item(key = "section $key") {
    Text(name(), Modifier.padding(start = 20.dp, top = space16, bottom = space4).semantics { heading() }, style = Type.captionStrong, color = colors.ink3)
}

/** Items glide to a new place, except while [resizing] moves them each frame: the glide would trail behind the rest. */
private fun LazyItemScope.itemMotion(resizing: State<Boolean>) =
    if (resizing.value) Modifier.animateItem(placementSpec = null) else Modifier.animateItem()

/** One card made of separate items, so that a thousand rows cost no more than those on screen. */
private fun <T> LazyListScope.rows(list: List<T>, key: (T) -> String, resizing: State<Boolean>, row: @Composable (T) -> Unit) =
    itemsIndexed(list, key = { _, it -> key(it) }) { i, it ->
        val top = if (i == 0) 16.dp else 0.dp
        val bottom = if (i == list.lastIndex) 16.dp else 0.dp
        Column(
            itemMotion(resizing).padding(horizontal = space16)
                .background(colors.card, RoundedCornerShape(top, top, bottom, bottom))
                .padding(top = if (i == 0) space4 else 0.dp, bottom = if (i == list.lastIndex) space4 else 0.dp),
        ) {
            if (i > 0) HorizontalDivider(Modifier.padding(horizontal = space12), color = colors.line)
            row(it)
        }
    }

@Composable
private fun Ask(item: HubState.Waiting, modifier: Modifier) = Card(modifier.fillMaxWidth()) {
    var whole by remember(item.command) { mutableStateOf(true) }
    var wholeEnglish by remember(item.command) { mutableStateOf(true) }
    var armed by remember(item.key) { mutableStateOf(false) }
    LaunchedEffect(item.key) { delay(APPROVE_DELAY_MS); armed = true }
    Text(item.question?.title ?: t(item.asks), style = Type.captionStrong, color = colors.omp)
    Original(if (item.question == null) original(item.asks) else item.question.english?.title)
    Text(item.title, style = Type.heading, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(
        item.question?.about ?: item.command, Modifier.padding(bottom = space8), style = if (item.question == null) Type.code else Type.body, color = colors.ink2,
        maxLines = COMMAND_LINES, overflow = TextOverflow.Ellipsis, onTextLayout = { whole = !it.hasVisualOverflow },
    )
    item.question?.english?.about?.ifEmpty { null }?.let {
        Text(it, Modifier.padding(bottom = space8), style = Type.caption, color = colors.ink3, maxLines = COMMAND_LINES, overflow = TextOverflow.Ellipsis, onTextLayout = { shown -> wholeEnglish = !shown.hasVisualOverflow })
    }
    val approve = item.approve
    if (whole && wholeEnglish && approve != null) {
        val view = LocalView.current
        val open = withHaptic(onClick = item.open)
        // Where the app cannot tell what a command does, allowing is not what stands out.
        val unsure = item.question?.known == false
        CompositionLocalProvider(LocalTap provides Tap.None) {
            Pair(t("approval.view"), open, t("approval.allow_once"), {
                if (armed) {
                    view.feel(Tap.Allow)
                    approve()
                }
            }, startKind = if (unsure) ButtonKind.Primary else ButtonKind.Quiet, endKind = if (unsure) ButtonKind.Quiet else ButtonKind.Primary,
                startOriginal = original("approval.view"), endOriginal = original("approval.allow_once"))
        }
    } else DecisionButton("approval.view", item.open)
}

/** The one row with an outline: it is the agent that hands out the work, not one more conversation. */
@Composable
private fun AssistantRow(item: HubState.Assistant, modifier: Modifier) = Row(
    modifier.fillMaxWidth().pressable(item.open, shape = RoundedCornerShape(16.dp), role = Role.Button, tap = Tap.Agent).background(colors.card, RoundedCornerShape(16.dp))
        .turningOutline(16.dp, working = item.running)
        .heightIn(min = 64.dp).padding(horizontal = space12, vertical = space8).semantics(mergeDescendants = true) {},
    Arrangement.spacedBy(space12), Alignment.CenterVertically,
) {
    MiniPlanet(if (item.news > 0) PlanetState.Wait else if (item.running) PlanetState.Run else PlanetState.Idle, colors.isLight)
    Column(Modifier.weight(1f)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(space8)) {
            Row(Modifier.weight(1f).alignByBaseline(), Arrangement.spacedBy(space8)) {
                Text(item.name, Modifier.weight(1f, fill = false).alignByBaseline(), style = Type.bodyStrong, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    t("hub.omp.label"), Modifier.alignByBaseline().background(colors.raised, RoundedCornerShape(8.dp)).padding(horizontal = space8),
                    style = Type.captionStrong, color = colors.ink, softWrap = false,
                )
            }
            if (item.news > 0) Badge(item.news, Modifier.alignByBaseline())
            item.time?.let { Text(it, Modifier.alignByBaseline(), style = Type.captionNumber, color = colors.ink3, softWrap = false) }
        }
        Text(
            if (item.running) t("hub.activity.thinking") else item.last ?: t("omp.start"), style = Type.caption,
            color = if (item.running) colors.run else if (item.news > 0) colors.omp else colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TaskRow(title: String, time: String, onOpen: () -> Unit, onHold: (() -> Unit)? = null, unread: Int = 0, below: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().pressable(onOpen, onHold, shape = RoundedCornerShape(12.dp), role = Role.Button)
        .heightIn(min = 48.dp).padding(horizontal = space12, vertical = space8)
        .semantics(mergeDescendants = true) {},
    Arrangement.Center,
) {
    Row {
        Text(title, Modifier.weight(1f).alignByBaseline(), style = Type.bodyStrong, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (unread > 0) Badge(unread, Modifier.padding(start = space8).alignByBaseline())
        Text(time, Modifier.padding(start = space12).alignByBaseline(), style = Type.captionNumber, color = colors.ink3, maxLines = 1, softWrap = false)
    }
    below()
}

@Composable
private fun OneLine(text: String, running: Boolean = false) =
    Text(text, style = Type.caption, color = if (running) colors.run else colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun RunningRow(item: HubState.Running) = Column {
    RunningTask(item)
    SubAgentRows(item.agents)
}

/** How many are new. */
@Composable
private fun Badge(count: Int, modifier: Modifier) {
    val spoken = t("hub.unread", "count" to count)
    Text(
        if (count > 99) "99+" else "$count",
        modifier.background(colors.omp, CircleShape).widthIn(min = 20.dp).padding(horizontal = 6.dp, vertical = 1.dp).clearAndSetSemantics { contentDescription = spoken },
        style = Type.captionStrong, color = colors.pane, textAlign = TextAlign.Center, softWrap = false,
    )
}

@Composable
private fun RunningTask(item: HubState.Running) = TaskRow(item.title, elapsed(item.startedAt), item.open) {
    OneLine(item.activity ?: t("hub.activity.thinking"), running = true)
    if (item.total > 0) {
        val label = t("hub.trace", "total" to item.total, "done" to item.done)
        Row(
            Modifier.padding(top = space4).clearAndSetSemantics { contentDescription = label },
            Arrangement.spacedBy(space4), Alignment.CenterVertically,
        ) {
            if (item.total <= MAX_SQUARES) repeat(item.total) { i ->
                Box(Modifier.size(6.dp).background(if (i < item.done) colors.ink3 else if (i == item.done) colors.run else colors.line, RoundedCornerShape(2.dp)))
            }
            Text("${item.done}/${item.total}", Modifier.padding(start = if (item.total <= MAX_SQUARES) space4 else 0.dp), style = Type.captionNumber, color = colors.ink3)
        }
    }
}

/** Counts on by itself, so that nothing else redraws each second. */
@Composable
internal fun elapsed(since: Long): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(since) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000 - (now - since).mod(1000L))
        }
    }
    return Format.duration(now - since, LocalLanguage.current)
}

@Composable
private fun Credit() = Column(Modifier.section(space24).padding(bottom = space16)) {
    val open = LocalUriHandler.current
    Text(t("hub.credit"), Modifier.padding(start = space4, bottom = space8), style = Type.caption, color = colors.ink3)
    Pair("omp.sh ↗", { open.openUri("https://omp.sh") }, "stencil.so ↗", { open.openUri("https://stencil.so") }, endKind = ButtonKind.Quiet)
}
