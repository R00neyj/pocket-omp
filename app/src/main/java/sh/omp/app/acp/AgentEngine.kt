package sh.omp.app.acp

/** A coding agent that speaks ACP over stdio. Adding one (for example `agy acp`) means adding an entry here. */
data class AgentEngine(val name: String, val binary: String, val arguments: List<String>) {
    companion object {
        val OMP = AgentEngine("omp", "omp", listOf("acp", "--approval-mode", "write"))
    }
}
