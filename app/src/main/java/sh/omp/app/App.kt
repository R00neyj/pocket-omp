package sh.omp.app

import android.app.Application
import sh.omp.app.acp.AgentController
import sh.omp.app.acp.AgyEngine
import sh.omp.app.acp.OmpEngine
import sh.omp.app.acp.ProjectChoice
import sh.omp.app.env.Agy
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import sh.omp.app.companion.Briefing
import sh.omp.app.companion.EraseQuestions
import sh.omp.app.companion.Memories
import sh.omp.app.companion.Shared
import sh.omp.app.companion.ServiceNews
import sh.omp.app.companion.Skills
import sh.omp.app.companion.NewsStore
import sh.omp.app.companion.NoticeStore
import sh.omp.app.companion.PhoneCalendar
import sh.omp.app.companion.Schedules
import sh.omp.app.companion.Todos
import sh.omp.app.companion.Watches
import sh.omp.app.companion.briefLines
import sh.omp.app.companion.companionFolder
import sh.omp.app.companion.companionTools
import sh.omp.app.connect.Connections
import sh.omp.app.connect.serviceName
import sh.omp.app.connect.serviceTools
import sh.omp.app.env.Environment
import sh.omp.app.i18n.Appearance
import sh.omp.app.i18n.Languages
import sh.omp.app.i18n.speaking
import sh.omp.app.sync.Sync
import sh.omp.app.mcp.DeviceTools
import sh.omp.app.screen.BackScreen
import sh.omp.app.screen.Draft
import sh.omp.app.screen.ScreenException
import sh.omp.app.mcp.McpServer
import sh.omp.app.mcp.instructions
import java.io.File
import kotlin.concurrent.thread
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val SEND_MS = 2 * 60_000L

class App : Application() {
    lateinit var environment: Environment
        private set
    lateinit var settings: Settings
        private set
    /** The hidden screen of the helper app. */
    lateinit var background: BackScreen
        private set
    /** omp, which the assistant and everything around it run on. */
    lateinit var agent: AgentController
        private set
    /** Google's Antigravity CLI, idle until it is installed. */
    lateinit var agy: AgentController
        private set
    lateinit var agyInstall: Agy
        private set
    val agents: List<AgentController> get() = listOf(agent, agy)
    lateinit var languages: Languages
        private set
    lateinit var calendar: PhoneCalendar
        private set
    lateinit var schedules: Schedules
        private set
    lateinit var watches: Watches
        private set
    lateinit var notices: NoticeStore
        private set
    lateinit var memories: Memories
        private set
    lateinit var skills: Skills
        private set
    val erasing = EraseQuestions()
    lateinit var todos: Todos
        private set
    lateinit var news: NewsStore
        private set
    lateinit var connections: Connections
        private set
    /** Notes, to-dos and skills through the user's own private repository; off until the user sets it up. */
    lateinit var sync: Sync
        private set

    /** Where an intent asked the app to open; taken by the first screen that sees it. */
    val route = MutableStateFlow<String?>(null)

    /** Starts what waited for the first-start notice. */
    fun agreeToNotice() {
        settings.agreeToNotice()
        schedules.arm(retry = true)
        agents.forEach { it.start() }
    }

    /** Asks in the conversation that is sending [draft], and throws unless the user allows it. */
    suspend fun approveSend(draft: Draft) {
        val answer = withTimeoutOrNull(SEND_MS) { agents.firstNotNullOfOrNull { it.askToSend(draft) } ?: throw ScreenException("Nothing was sent: the user cannot be asked from here. Use screen_handover.") }
            ?: throw ScreenException("Nothing was sent: the user has not answered yet. The message is still in the field. Say in your reply that it waits for them, and call screen_send again when they tell you to.")
        if (!answer) throw ScreenException("Nothing was sent: the user did not allow it. Do not send it another way; ask what they want changed.")
    }

    override fun onCreate() {
        super.onCreate()
        environment = Environment(this)
        languages = Languages(assets::open, File(filesDir, "languages"))
        val appearance = Appearance.of(this)
        speaking = { appearance.current.value }
        settings = Settings(this)
        settings.findCutOff { since -> Exits.cause(this, since) }
        calendar = PhoneCalendar(this)
        schedules = Schedules(this)
        watches = Watches(this)
        notices = NoticeStore(this)
        memories = Memories(this)
        todos = Todos(this)
        news = NewsStore(this)
        skills = Skills(this, companionFolder(environment.home))
        sync = Sync(this)
        background = BackScreen(this)
        connections = Connections(File(filesDir, "connections.json"), MainScope())
        serviceName = { id -> connections.services.value.firstOrNull { it.id == id }?.name }
        thread(name = "exits") { Exits.record(this, File(filesDir, "exits.log")) }
        thread(name = "shared-prune") { Shared.prune(File(environment.home, "shared")) }
        val tools = McpServer("pocket-omp", DeviceTools(this, environment).all + companionTools(this) + serviceTools(connections) { route.value = Quick.CONNECT + it.orEmpty() }) { kind ->
            instructions(kind, settings.companionName.value ?: appearance.current.value.text("omp.name"))
        }.apply { start() }
        agyInstall = Agy(environment.files, File(cacheDir, "agy"))
        val project = ProjectChoice(settings, environment)
        val fleet = ArrayList<AgentController>()
        agent = AgentController(this, environment, settings, tools, memories, skills, news, OmpEngine(environment, tools), project, fleet)
        agy = AgentController(this, environment, settings, tools, memories, skills, news, AgyEngine(environment, agyInstall), project, fleet)
        schedules.arm(retry = true)
        MainScope().launch {
            combine(environment.progress, agyInstall.progress) { tools, agy -> tools ?: agy }.conflate().collect {
                KeepAliveService.installing(this@App, it)
                // Android drops notifications that change more often.
                if (it != null) delay(500)
            }
        }
        MainScope().launch { watches.refresh() }
        Briefing.notices = { since -> briefLines(notices.recent(since)) }
        Briefing.skill = { skills.text("briefing") }
        Briefing.careSkills = { listOfNotNull(skills.text("follow-up"), skills.text("watching")) }
        val serviceNews = ServiceNews(connections)
        Briefing.services = { since -> serviceNews.read(since).map { it.title to it.lines } }
        Briefing.tasks = {
            agent.waiting.map { "Waiting for the user's answer: ${it.transcript.title}" } + agent.working.map { "Running: ${it.transcript.title}" } +
                agent.sessions.filter { it.cwd != agent.companionHome.path && it.id !in settings.archived.value }.take(10).map { "Finished or stopped, last active ${it.updatedAt}: ${it.title}" }
        }
    }
}
