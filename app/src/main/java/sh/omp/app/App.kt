package sh.omp.app

import android.app.Application
import sh.omp.app.acp.AgentController
import sh.omp.app.env.Environment
import sh.omp.app.i18n.Appearance
import sh.omp.app.i18n.Languages
import sh.omp.app.mcp.DeviceTools
import sh.omp.app.mcp.McpServer
import java.io.File

class App : Application() {
    lateinit var environment: Environment
        private set
    lateinit var settings: Settings
        private set
    lateinit var agent: AgentController
        private set
    lateinit var languages: Languages
        private set

    override fun onCreate() {
        super.onCreate()
        environment = Environment(this)
        languages = Languages(assets::open, File(filesDir, "languages"))
        Appearance.of(this)
        settings = Settings(this)
        val tools = McpServer("omp-mobile", DeviceTools(this, environment).all).apply { start() }
        agent = AgentController(this, environment, settings, tools)
    }
}
