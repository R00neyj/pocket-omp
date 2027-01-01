package sh.omp.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Login
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.merge
import sh.omp.app.App
import sh.omp.app.Quick
import sh.omp.app.acp.AgentController
import sh.omp.app.acp.Moment
import sh.omp.app.acp.AgentStatus
import sh.omp.app.acp.AgentTask
import sh.omp.app.acp.AppCommand
import sh.omp.app.acp.Attachment
import sh.omp.app.acp.Begun
import sh.omp.app.acp.Entry
import sh.omp.app.acp.FormPrompt
import sh.omp.app.acp.PermissionPrompt
import sh.omp.app.acp.question
import sh.omp.app.acp.Transcript
import sh.omp.app.acp.mergeSessions
import sh.omp.app.companion.Briefing
import sh.omp.app.companion.Shared
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.original
import sh.omp.app.i18n.t
import sh.omp.app.screen.ScreenService
import sh.omp.app.update.Updates

private enum class Page { Hub, Task, Files, Shared, Settings }

@Composable
fun Home(app: App) {
    val installed by app.environment.installed.collectAsState()
    val omp = app.agent
    val agyVersion by app.agyInstall.installed.collectAsState()
    val engine by app.settings.engine.collectAsState()
    fun controller(id: String) = if (id == app.agy.engine.id && agyVersion != null) app.agy else omp
    // Whose conversation the task page shows.
    var shownEngine by rememberSaveable { mutableStateOf(omp.engine.id) }
    var page by rememberSaveable { mutableStateOf(Page.Hub) }
    var settingsFirst by rememberSaveable { mutableStateOf(Sub.List) }
    // What the agent offered to connect, searched for as the page opens.
    var serviceSearch by rememberSaveable { mutableStateOf<String?>(null) }
    var sharedLink by rememberSaveable { mutableStateOf("") }
    fun openSettings(first: Sub) {
        settingsFirst = first
        page = Page.Settings
    }
    // Survives rotation but not a new process: the launch animation belongs to a cold start.
    var launching by remember { mutableStateOf(!launched) }
    BackHandler(page != Page.Hub) { page = if (page == Page.Files || page == Page.Shared) Page.Task else Page.Hub }

    // How the assistant's composer begins, when it was asked for from outside the app.
    var starting by remember { mutableStateOf<String?>(null) }
    val route by app.route.collectAsState()
    LaunchedEffect(route, omp.status) {
        val open = route
        if (open != null && open.startsWith(Quick.TASK)) {
            app.route.value = null
            shownEngine = open.removePrefix(Quick.TASK)
            page = Page.Task
        } else if (open != null && open.startsWith(Quick.CONNECT)) {
            app.route.value = null
            serviceSearch = open.removePrefix(Quick.CONNECT).ifEmpty { null }
            openSettings(Sub.Connections)
        } else if (open != null && omp.status == AgentStatus.Ready) {
            app.route.value = null
            starting = open.takeIf { it == Quick.TYPE || it == Quick.SPEAK }
            omp.openCompanion()
            shownEngine = omp.engine.id
            page = Page.Task
        }
    }
    val agreed by app.settings.noticeAgreed.collectAsState()
    if (!agreed) {
        val activity = LocalActivity.current
        Readable { WelcomeScreen(app::agreeToNotice) { activity?.finish() } }
        return
    }
    val setupDone by app.settings.setupDone.collectAsState()
    if (!setupDone || !remember(installed) { app.environment.ready }) {
        Surface(Modifier.fillMaxSize(), color = Palette.background) { Readable { SetupScreen(app) } }
        return
    }
    val view = LocalView.current
    // A field that keeps the focus behind a sheet would bring its closed keyboard back with it.
    val focused = LocalWindowInfo.current.isWindowFocused
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val focusManager = LocalFocusManager.current
    LaunchedEffect(focused) { if (!focused && !typing) focusManager.clearFocus() }
    LaunchedEffect(view) {
        merge(omp.moments, app.agy.moments).collect {
            view.feel(when (it) { Moment.Reply -> Tap.Reply; Moment.AgentReply -> Tap.Agent; Moment.Ask -> Tap.Ask; Moment.Fail -> Tap.Fail })
        }
    }
    fun openOn(agent: AgentController) {
        shownEngine = agent.engine.id
        page = Page.Task
    }
    // What another app shared goes into the hub's composer. Left on another page, it would turn up there much later.
    LaunchedEffect(Unit) { Shared.draft.collect { if (it != null) page = Page.Hub } }
    val wanted by ScreenService.wanted.collectAsState()
    wanted?.let { ControlQuestion({ it.complete(true) }) { it.complete(false) } }
    val skillAsked by app.skills.asked.collectAsState()
    skillAsked?.let { key(it) { SkillApproval(it) } }
    val syncAsked by app.sync.asked.collectAsState()
    syncAsked?.let { key(it) { SyncApproval(it) } }
    val eraseAsked by app.erasing.asked.collectAsState()
    eraseAsked?.let { key(it) { EraseApproval(it) } }
    LaunchedEffect(omp) {
        omp.screens.collect {
            when (it) {
                // The hub holds both the composer for a new session and the old ones.
                AppCommand.New, AppCommand.Resume -> page = Page.Hub
                AppCommand.Settings -> openSettings(Sub.List)
                AppCommand.Accounts -> openSettings(Sub.Ai)
                AppCommand.Models -> openSettings(Sub.Models)
                else -> {}
            }
        }
    }
    val focus = LocalFocusManager.current
    // Kept here, so that it survives a turn between one column and two.
    var draft by rememberSaveable { mutableStateOf("") }
    val pictures = remember { mutableStateListOf<Attachment>() }
    val hubNotices = remember { Notices() }
    val texts = remember { SessionTexts(app.environment.sessions) }
    // The conversation a search was opened in, and the search.
    var sought by rememberSaveable { mutableStateOf<kotlin.Pair<String, String>?>(null) }
    LaunchedEffect(page) { if (page == Page.Hub) sought = null }
    val language = LocalLanguage.current
    val syncing = app.sync.view.collectAsState().value.state.connected
    val show: @Composable (Page) -> Unit = { shown ->
        when (shown) {
            Page.Hub -> Hub(
                hubState(app, if (agyVersion != null) listOf(omp, app.agy) else listOf(omp), ::openOn), onSettings = { openSettings(Sub.List) },
                onRetry = { omp.restart() }, pull = if (syncing) ({ synced(app.sync.pull(), hubNotices, language) { openSettings(Sub.Sync) } }) else null, notices = hubNotices,
                texts = texts, onFind = { id, query -> sought = id to query },
            ) {
                val agent = controller(engine)
                val projects = Projects(app.environment.projects, agent.project, agent::chooseProject)
                LaunchedEffect(agent, agent.status, agent.project, agent.fresh == null) { if (agent.status == AgentStatus.Ready && !agent.signedOut) agent.prepare() }
                val shared by Shared.draft.collectAsState()
                LaunchedEffect(shared) {
                    Shared.take()?.let { draft = (listOf(draft, it.text) + it.files.map { file -> "@" + file.path }).filter(String::isNotBlank).joinToString(" ") }
                }
                val fresh = agent.fresh
                // Kept while the next one is made, so the model line does not blink.
                var transcript by remember(agent) { mutableStateOf(fresh?.transcript ?: Transcript()) }
                if (fresh != null) transcript = fresh.transcript
                Column {
                    if (!agent.engine.extras) EngineProblem(agent) { openSettings(Sub.Ai) }
                    Composer(
                        transcript, running = false, draft, if (agent.engine.extras) t("hub.input") else "${agent.engine.id} · ${t("hub.input")}", { draft = it },
                        appCommands = agent.engine.extras, images = pictures,
                        onSend = { text, images ->
                            val began = agent.begin(text, images) { why ->
                                draft = listOf(text, draft).filter(String::isNotBlank).joinToString("\n")
                                pictures += images
                                if (page == Page.Task && agent.current == null) page = Page.Hub
                                hubNotices.show(why)
                            }
                            // Beside an open page the hub stays, and with it the keyboard.
                            focus.clearFocus()
                            if (began == Begun.Conversation) openOn(agent) else pictures += images
                            if (began == Begun.Refused) draft = text
                        },
                        onStop = {}, catalog = agent.models, onOption = { option, value -> agent.setOption(agent.fresh, option, value) }, projects = projects,
                        engines = if (agyVersion != null) EngineChoice(agent.engine.id, app.settings::setEngine) else null,
                    )
                }
            }
            Page.Task -> {
                val agent = controller(shownEngine)
                val task = agent.current
                val paused by ScreenService.paused.collectAsState()
                val schedules by app.schedules.all.collectAsState()
                val name by app.settings.companionName.collectAsState()
                val assistant = if (task?.companion != true) null else Assistant(
                    name ?: t("omp.name"),
                    upcoming(app, schedules), agent.working.map { (it.transcript.title ?: "") to { agent.show(it) } },
                    { item -> item.proposals.filterNot { it.done }.forEach { omp.hand(it.prompt) }; app.news.add(item.copy(proposals = item.proposals.map { it.copy(done = true) })) },
                    { item -> app.news.add(item.copy(handled = true)) },
                    { openSettings(Sub.Companion) }, starting, { starting = null }, app.memories,
                )
                val front = agent.visible
                // As they were when the page came to the front; reading clears them right after.
                val unread = remember(task, front) { task?.let { app.settings.unread.value[it.id] } ?: 0 }
                val newsSince = remember(task, front) { app.settings.newsSeen.value }
                DisposableEffect(task, front) {
                    fun seen() {
                        if (task?.companion == true) {
                            app.settings.setNewsSeen(System.currentTimeMillis())
                            Briefing.clear(app, app.news.all.value)
                        }
                    }
                    if (front) {
                        agent.open = task
                        task?.let { app.settings.setUnread(it.id, 0) }
                        seen()
                    }
                    onDispose {
                        if (front) seen()
                        if (agent.open === task) agent.open = null
                    }
                }
                val introduced by app.settings.companionIntroduced.collectAsState()
                // Someone who has everything on already is not stopped.
                if (assistant != null && !introduced && remember { introNeeded(app) }) AssistantIntro(app, assistant.name, app.settings::introduceCompanion)
                else key(task) {
                    CompositionLocalProvider(LocalFolder provides task?.let { File(it.cwd) }) { TaskScreen(
                        TaskView(agent.transcript, agent.running, task?.startedAt ?: 0, agent.prompts, task?.draft, (ScreenService::resume).takeIf { paused && task?.usesScreen == true }, agent.models, assistant, agent.engine.extras, agent.sharedLink.takeIf { agent.isShared(task) }, task?.images ?: pictures, unread, if (assistant != null) newsSince else Long.MAX_VALUE,
                            remember(task, sought) { sought?.takeIf { it.first == task?.id }?.let { Find(it.second) } }, limits = if (agent.engine.extras) ({ askLimits(app) }) else null),
                        TaskActions(
                            { page = Page.Hub }, { task?.draft = it }, agent::send, agent::cancel, { option, value -> agent.setOption(task, option, value) }, { page = Page.Files }, endFind = { sought = null },
                            openShare = { sharedLink = it; page = Page.Shared }, endShare = { agent.endSharing() },
                            delete = task?.takeIf { agent.engine.extras && !it.companion && !agent.running && !agent.isShared(it) }?.let { open -> { page = Page.Hub; agent.delete(open.id) } },
                            usage = { openSettings(Sub.Usage) },
                        ),
                    ) }
                }
            }
            Page.Files -> {
                val agent = controller(shownEngine)
                Files(agent.current?.let { File(it.cwd) } ?: agent.project, { page = Page.Task }) { path ->
                    agent.current?.run { draft = (draft.trimEnd() + " @" + path.path + " ").trimStart() }
                    page = Page.Task
                }
            }
            Page.Shared -> {
                // The page is dead once the sharing ended, and after the app was made anew.
                if (omp.sharedLink != sharedLink) LaunchedEffect(Unit) { page = Page.Task }
                else SharedPage(sharedLink) { page = Page.Task }
            }
            Page.Settings -> key(settingsFirst) { SettingsScreen(app, settingsFirst, serviceSearch, { serviceSearch = null }) { serviceSearch = null; page = if (settingsFirst.fromChat) Page.Task else Page.Hub } }
        }
    }
    val updates = remember { Updates.of(app) }
    LaunchedEffect(updates) { updates.lookBack() }
    val arrived by updates.arrived.collectAsState()
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.pane)) {
        val onePane = maxWidth < TWO_PANES
        if (!onePane || !launching) arrived?.let { notes ->
            PickSheet(t("update.whats_new", "version" to notes.version), updates::seen) {
                item { Markdown(notes.text, Modifier.padding(horizontal = space12)) }
            }
        }
        if (onePane) Readable {
            show(page)
            if (launching) Box(Modifier.thinSides()) { LaunchOverlay(heroPlanet, LAUNCH_FROM, colors.isLight, onContent = {}, onDone = { launching = false; launched = true }) }
        } else Row {
            // The list stays while its tasks are opened beside it. The launch animation is drawn for one column, so it is left out.
            Box(Modifier.width(LIST_WIDTH)) { show(Page.Hub) }
            VerticalDivider(color = colors.line)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (page != Page.Hub) Readable { show(page) }
                else Text(t("hub.pick"), Modifier.align(Alignment.Center), style = Type.body, color = colors.ink3, textAlign = TextAlign.Center)
            }
        }
    }
}

/** From this width the hub and a page fit side by side (docs/design/foundations/layout.md). */
private val TWO_PANES = 840.dp
private val LIST_WIDTH = 400.dp
private const val MINUTE = 60_000L

/** Why the chosen engine cannot take a session, above the composer. */
@Composable
private fun EngineProblem(agent: AgentController, onSignIn: () -> Unit) {
    val failed = (agent.status as? AgentStatus.Failed)?.message
    if (!agent.signedOut && failed == null) return
    Card(Modifier.fillMaxWidth().padding(horizontal = space16, vertical = space4)) {
        if (agent.signedOut) {
            Text(t("agy.signed_out"), style = Type.body, color = colors.ink)
            OmpButton(t("agy.login"), onSignIn, Modifier.padding(top = space8), ButtonKind.Quiet, icon = Icons.Outlined.Login)
        } else {
            Text(t("agy.start_failed"), style = Type.heading, color = colors.ink)
            Text(failed.orEmpty(), style = Type.caption, color = colors.ink3, maxLines = 3, overflow = TextOverflow.Ellipsis)
            OmpButton(t("common.retry"), { agent.restart() }, Modifier.padding(top = space8), ButtonKind.Quiet)
        }
    }
}

/** Asked when omp first reaches for another app, so that nobody has to look for the switch. */
@Composable
private fun ControlQuestion(onAllow: () -> Unit, onRefuse: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(300 + APPROVE_DELAY_MS); armed = true }
    PickSheet(t("screen_control.turn_on_title"), onRefuse) {
        item {
            Column(Modifier.padding(horizontal = space12), Arrangement.spacedBy(space8)) {
                Original(original("screen_control.turn_on_title"))
                Text(t("screen_control.intro"), style = Type.body, color = colors.ink2)
                Original(original("screen_control.intro"))
                Text(t("screen_control.caution") + "\n" + t("screen_control.note.restart"), style = Type.caption, color = colors.ink3)
                DecisionButton("screen_control.turn_on", { if (armed) onAllow() })
                DecisionButton("screen_control.refuse", onRefuse, kind = ButtonKind.Quiet)
            }
        }
    }
}

private var launched = false
/** The logo has already been seen as the system's splash icon, so the animation starts where it breaks up. */
private const val LAUNCH_FROM = 0.56f

@Composable
internal fun Framed(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Surface(Modifier.fillMaxSize(), color = Palette.background) {
        Column(Modifier.systemBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = space4), verticalAlignment = Alignment.CenterVertically) {
                OmpIconButton(Icons.AutoMirrored.Filled.ArrowBack, t("common.back"), onBack)
                Text(title, Modifier.weight(1f).padding(end = space16), style = Type.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            content()
        }
    }

@Composable
private fun hubState(app: App, agents: List<AgentController>, onOpen: (AgentController) -> Unit): HubState {
    val agent = app.agent
    // "3 minutes ago" grows old while nothing else changes.
    val minute by produceState(0L) {
        while (true) {
            delay(MINUTE - System.currentTimeMillis() % MINUTE)
            value = System.currentTimeMillis() / MINUTE
        }
    }
    minute.let {}
    val untitled = t("hub.untitled")
    val answered = t("hub.done.answered")
    val stopped = t("hub.done.cut")
    val language = LocalLanguage.current
    fun open(owner: AgentController, task: AgentTask) = { owner.show(task); onOpen(owner) }
    /** The small caption that tells the second engine's work apart. */
    fun caption(owner: AgentController) = owner.engine.id.takeUnless { owner.engine.extras }
    fun project(cwd: String) = File(cwd).takeIf { it != app.environment.projects }?.name
    fun labelled(owner: AgentController, text: String?) = listOfNotNull(caption(owner), text).joinToString(" · ").ifEmpty { null }
    val waiting = agents.flatMap { owner -> owner.waiting.map { owner to it } }.sortedBy { it.second.waitingSince }.map { (owner, task) ->
        val prompt = task.prompts.first()
        val once = (prompt as? PermissionPrompt)?.options?.firstOrNull { it.kind == "allow_once" }
        HubState.Waiting(
            // A new request must not inherit the state of the one before it.
            key = "${task.id} ${System.identityHashCode(prompt)}", title = labelled(owner, task.transcript.title ?: untitled)!!,
            command = when (prompt) { is PermissionPrompt -> prompt.detail; is FormPrompt -> prompt.message },
            approve = once?.let { { (prompt as PermissionPrompt).reply(it.id) } }, question = (prompt as? PermissionPrompt)?.let { asked -> asked.command?.let { language.question(it, asked.folder) } }, project = project(task.cwd),
            asks = (prompt as? PermissionPrompt)?.kind?.takeIf { it == PermissionPrompt.Kind.Send }?.title ?: "approval.card_title", open = open(owner, task),
        )
    }
    val thinking = t("hub.activity.thinking")
    val running = agents.flatMap { owner -> owner.working.map { owner to it } }.sortedByDescending { it.second.startedAt }.map { (owner, task) ->
        val plan = task.transcript.plan
        val activity = task.activity?.let(language::toolName)
        HubState.Running(
            task.id, task.transcript.title ?: untitled, if (owner.engine.extras) activity else labelled(owner, activity ?: thinking),
            task.startedAt, plan.count { it.status == "completed" }, plan.size, task.transcript.agents.toList(), project(task.cwd), open(owner, task),
        )
    }
    val finished = agents.map { owner ->
        owner to owner.sessions.filterNot { it.id == owner.fresh?.id || it.cwd == owner.companionHome.path || owner.isRunning(it.id) || owner.isWaiting(it.id) }
    }
    val unread by app.settings.unread.collectAsState()
    val putAway by app.settings.archived.collectAsState()
    val cutOff by app.settings.cutOff.collectAsState()
    val (archived, done) = mergeSessions(finished).map { (owner, session) ->
        val away = session.id in putAway
        val changed = owner.task(session.id)?.takeIf { it.transcript.entries.isNotEmpty() }?.changedFiles
        HubState.Done(
            session.id, session.title, labelled(owner, if (session.id in cutOff) stopped else changed?.let { if (it > 0) language.text("hub.done.changed", "count" to it) else answered }),
            Format.moment(session.updatedAt, language), if (owner.engine.extras) ({ owner.delete(session.id) }) else null, unread[session.id] ?: 0, project(session.cwd),
            rename = { owner.rename(session.id, it) }, archive = { app.settings.setArchived(session.id, !away) }, archived = away,
        ) { owner.openSession(session); onOpen(owner) }
    }.partition { it.archived }
    val news by app.news.all.collectAsState()
    val seen by app.settings.newsSeen.collectAsState()
    val chat = agent.companion
    val newest = news.maxByOrNull { it.at }
    val said = chat?.transcript?.entries?.lastOrNull { it is Entry.Agent || it is Entry.User }
    val at = chat?.transcript?.entries?.filterIsInstance<Entry.User>()?.lastOrNull()?.at
    val freshNews = newest != null && newest.at.toEpochMilli() > (at ?: 0)
    val name by app.settings.companionName.collectAsState()
    val assistant = HubState.Assistant(
        name = name ?: t("omp.name"),
        last = if (freshNews) newest!!.title else ((said as? Entry.Agent)?.text?.let(::plainText) ?: (said as? Entry.User)?.text)?.let { Format.title(it) },
        time = (if (freshNews) newest!!.at else at?.let(Instant::ofEpochMilli))?.let { Format.moment(it.toString(), language) },
        news = news.count { it.at.toEpochMilli() > seen } + (chat?.let { unread[it.id] } ?: 0), running = chat?.running == true, id = chat?.id.orEmpty(),
    ) { agent.openCompanion(); onOpen(agent) }
    return HubState(waiting, running, done, (agent.status as? AgentStatus.Failed)?.message, assistant, rememberNotificationFix(), archived)
}
