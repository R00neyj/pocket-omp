package sh.omp.app.acp

import sh.omp.app.Settings
import sh.omp.app.env.Agy
import sh.omp.app.env.Environment
import sh.omp.app.env.agySettings
import sh.omp.app.mcp.McpServer
import java.io.File

/** A coding agent that speaks ACP over stdio. */
interface AgentEngine {
    /** Also what the user calls it. */
    val id: String
    /** The parts only omp has: our extension, the assistant's chat, `_omp/` notifications and the model catalogue. */
    val extras: Boolean
    /** Installed, with the tools it needs. */
    val ready: Boolean
    /** The command line. Writes the policy files anew, because the agent can edit any file of this app. */
    fun command(approval: Settings.Approval): List<String>
    fun variables(): Map<String, String>
    /** Which phone tools its conversations are offered, as [McpServer.urlFor] takes it. */
    fun toolKind(approval: Settings.Approval): String?
}

class OmpEngine(private val environment: Environment, private val tools: McpServer) : AgentEngine {
    override val id = "omp"
    override val extras = true
    override val ready get() = environment.ready
    override fun command(approval: Settings.Approval) =
        ompCommand(environment.binary("omp").path, approval, environment.writePolicy(approval).path, environment.writeExtension().path)
    override fun variables() = mapOf("OMP_MOBILE_URL" to tools.reportUrl, "OMP_MOBILE_TOKEN" to tools.token)
    override fun toolKind(approval: Settings.Approval): String? = null
}

class AgyEngine(private val environment: Environment, private val agy: Agy) : AgentEngine {
    override val id = "agy"
    override val extras = false
    override val ready get() = environment.ready && agy.installed.value != null
    override fun command(approval: Settings.Approval): List<String> {
        File(environment.home, ".gemini/antigravity-cli/settings.json").apply {
            parentFile!!.mkdirs()
            writeText(agySettings(approval))
        }
        return agyCommand(agy.binary.path, approval)
    }
    override fun variables() = AGY_VARIABLES
    override fun toolKind(approval: Settings.Approval) = agyToolKind(approval)
}

/** The app updates agy itself; `agy update` does not work on Android. */
internal val AGY_VARIABLES = mapOf("AGY_CLI_DISABLE_AUTO_UPDATE" to "true")

/** The terminal omp that shares [session], under the same rules as the conversations. */
internal fun ompShareCommand(binary: String, session: String, approval: Settings.Approval, policy: String, sharing: String, extension: String) =
    listOf(binary, "--resume", session, "--approval-mode", if (approval == Settings.Approval.All) "yolo" else "write", "--config", policy, "--config", sharing, "--trusted-extension", extension)

/** Only the app's own extension is loaded. Those lying in a project would run without a question as soon as it is opened. */
internal fun ompCommand(binary: String, approval: Settings.Approval, policy: String, extension: String) =
    listOf(binary, "acp", "--approval-mode", if (approval == Settings.Approval.All) "yolo" else "write", "--config", policy, "--trusted-extension", extension)

internal fun agyCommand(binary: String, approval: Settings.Approval) =
    listOfNotNull(binary, "acp", "--dangerously-skip-permissions".takeIf { approval == Settings.Approval.All })

/** Another app's screen is untrusted text, and agy can only be kept from sending it away by asking about every command. */
internal fun agyToolKind(approval: Settings.Approval): String? = McpServer.NO_SCREEN.takeIf { approval != Settings.Approval.Ask }
