package sh.omp.app

import android.app.Application
import sh.omp.app.acp.AgentController
import sh.omp.app.env.Environment
import sh.omp.app.mcp.DeviceTools
import sh.omp.app.mcp.McpServer

class App : Application() {
    lateinit var environment: Environment
        private set
    lateinit var settings: Settings
        private set
    lateinit var agent: AgentController
        private set

    override fun onCreate() {
        super.onCreate()
        environment = Environment(this)
        settings = Settings(this)
        val tools = McpServer("omp-mobile", DeviceTools(this, environment).all).apply { start() }
        agent = AgentController(this, environment, settings, tools)
    }
}
