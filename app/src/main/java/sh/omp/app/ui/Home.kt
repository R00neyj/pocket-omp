package sh.omp.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import sh.omp.app.screen.ScreenService
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import sh.omp.app.acp.Transcript
import androidx.compose.runtime.DisposableEffect
import sh.omp.app.acp.Entry
import sh.omp.app.companion.Shared
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import sh.omp.app.App
import sh.omp.app.acp.AgentController
import sh.omp.app.acp.AgentStatus
import sh.omp.app.acp.AgentTask
import sh.omp.app.acp.FormPrompt
import sh.omp.app.acp.PermissionPrompt
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.t
import java.io.File
import java.time.Instant

private enum class Page { Hub, Task, Files, Settings }

@Composable
fun Home(app: App) {
    val installed by app.environment.installed.collectAsState()
    val agent = app.agent
    var page by rememberSaveable { mutableStateOf(Page.Hub) }
    // Survives rotation but not a new process: the launch animation belongs to a cold start.
    var launching by remember { mutableStateOf(!launched) }
    BackHandler(page != Page.Hub) { page = if (page == Page.Files) Page.Task else Page.Hub }

    val route by app.route.collectAsState()
    LaunchedEffect(route, agent.status) {
        if (route == "companion" && agent.status == AgentStatus.Ready) {
            app.route.value = null
            agent.openCompanion()
            page = Page.Task
        }
    }
    val setupDone by app.settings.setupDone.collectAsState()
    if (!setupDone || !remember(installed) { app.environment.ready }) {
        Surface(Modifier.fillMaxSize(), color = Palette.background) { SetupScreen(app) }
        return
    }
    Box {
        when (page) {
            Page.Hub -> Hub(
                hubState(app) { page = Page.Task }, onSettings = { page = Page.Settings },
                onRetry = { agent.restart() }, 
            ) {
                var draft by rememberSaveable { mutableStateOf("") }
                val projects = Projects(app.environment.projects, agent.project, agent::chooseProject)
                LaunchedEffect(agent.status, agent.project, agent.fresh == null) { if (agent.status == AgentStatus.Ready) agent.prepare() }
                val shared by Shared.draft.collectAsState()
                LaunchedEffect(shared) {
                    Shared.take()?.let { draft = (listOf(draft, it.text) + it.files.map { file -> "@" + file.path }).filter(String::isNotBlank).joinToString(" ") }
                }
                val fresh = agent.fresh
                // Kept while the next one is made, so the model line does not blink.
                var transcript by remember { mutableStateOf(fresh?.transcript ?: Transcript()) }
                if (fresh != null) transcript = fresh.transcript
                Composer(
                    transcript, running = false, draft, projects.hint(), { draft = it },
                    onSend = { text, images -> agent.begin(text, images); page = Page.Task },
                    onStop = {}, catalog = agent.models, onOption = { option, value -> agent.setOption(agent.fresh, option, value) }, projects = projects,
                )
            }
            Page.Task -> {
                val task = agent.current
                val paused by ScreenService.paused.collectAsState()
                val schedules by app.schedules.all.collectAsState()
                val name by app.settings.companionName.collectAsState()
                val assistant = if (task?.companion != true) null else Assistant(
                    name ?: t("omp.name"),
                    schedules, agent.working.map { (it.transcript.title ?: "") to { agent.show(it) } }, app.schedules::remove,
                    { item -> item.proposals.filterNot { it.done }.forEach { agent.hand(it.prompt) }; app.news.add(item.copy(proposals = item.proposals.map { it.copy(done = true) })) },
                    { page = Page.Settings },
                )
                if (assistant != null) DisposableEffect(task) {
                    app.settings.setNewsSeen(System.currentTimeMillis())
                    onDispose { app.settings.setNewsSeen(System.currentTimeMillis()) }
                }
                key(task) {
                    TaskScreen(
                        TaskView(agent.transcript, agent.running, task?.startedAt ?: 0, agent.prompts, task?.draft, (ScreenService::resume).takeIf { paused && task?.usesScreen == true }, agent.models, assistant),
                        TaskActions({ page = Page.Hub }, { task?.draft = it }, agent::send, agent::cancel, { option, value -> agent.setOption(task, option, value) }) { page = Page.Files },
                    )
                }
            }
            Page.Files -> Files(agent.current?.let { File(it.cwd) } ?: agent.project, { page = Page.Task }) { path ->
                agent.current?.run { draft = (draft.trimEnd() + " @" + path.path + " ").trimStart() }
                page = Page.Task
            }
            Page.Settings -> SettingsScreen(app) { page = Page.Hub }
        }
        if (launching) LaunchOverlay(heroPlanet, LAUNCH_FROM, colors.isLight, onContent = {}, onDone = { launching = false; launched = true })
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
private fun hubState(app: App, onOpen: () -> Unit): HubState {
    val agent = app.agent
    val untitled = t("hub.untitled")
    val answered = t("hub.done.answered")
    val language = LocalLanguage.current
    fun open(task: AgentTask) = { agent.show(task); onOpen() }
    val waiting = agent.waiting.map { task ->
        val prompt = task.prompts.first()
        val once = (prompt as? PermissionPrompt)?.options?.firstOrNull { it.kind == "allow_once" }
        HubState.Waiting(
            // A new request must not inherit the state of the one before it.
            key = "${task.id} ${System.identityHashCode(prompt)}", title = task.transcript.title ?: untitled,
            command = when (prompt) { is PermissionPrompt -> prompt.detail; is FormPrompt -> prompt.message },
            approve = once?.let { { (prompt as PermissionPrompt).reply(it.id) } }, open = open(task),
        )
    }
    val running = agent.working.map { task ->
        val plan = task.transcript.plan
        HubState.Running(task.id, task.transcript.title ?: untitled, task.activity?.let(language::toolName), task.startedAt, plan.count { it.status == "completed" }, plan.size, open(task))
    }
    val done = agent.sessions.filterNot { it.id == agent.fresh?.id || it.cwd == agent.companionHome.path || agent.isRunning(it.id) || agent.isWaiting(it.id) }.map { session ->
        val changed = agent.task(session.id)?.takeIf { it.transcript.entries.isNotEmpty() }?.changedFiles
        HubState.Done(
            session.id, session.title, changed?.let { if (it > 0) language.text("hub.done.changed", "count" to it) else answered },
            Format.moment(session.updatedAt, language),
        ) { agent.openSession(session); onOpen() }
    }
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
        last = if (freshNews) newest!!.title else ((said as? Entry.Agent)?.text ?: (said as? Entry.User)?.text)?.let { Format.title(it) },
        time = (if (freshNews) newest!!.at else at?.let(Instant::ofEpochMilli))?.let { Format.moment(it.toString(), language) },
        news = news.count { it.at.toEpochMilli() > seen }, running = chat?.running == true,
    ) { agent.openCompanion(); onOpen() }
    return HubState(waiting, running, done, (agent.status as? AgentStatus.Failed)?.message, assistant, rememberNotificationFix())
}
