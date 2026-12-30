package sh.omp.app.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import sh.omp.app.App
import sh.omp.app.KeepAliveService
import sh.omp.app.acp.string
import sh.omp.app.companion.COMPANION
import sh.omp.app.i18n.say
import sh.omp.app.mcp.Tool
import sh.omp.app.mcp.ToolResult
import sh.omp.app.mcp.phoneTool

private val STEPS = """Next, with the bash tool:
1. If the repository does not exist yet: gh repo create {repository} --private
2. printf '%s\n' '{key}' > sync-key.pub && gh repo deploy-key add sync-key.pub -R {repository} --title 'Pocket omp' --allow-write
3. Call sync_connect. The user confirms there.
If gh is missing, add it with package_install. If gh is not logged in, run `gh auth login --hostname github.com --git-protocol https --web` in the background, open https://github.com/login/device with url_open, then call screen_handover with the one-time code it printed, so that the user sees the code over the page. Tell them the code in the chat too. Go on when they say they are done.
If the user would rather not log in with gh, they can do the same by hand on Settings, Sync between devices, where the key is shown too."""

/** What the assistant is told about how sync stands. */
internal fun describe(view: SyncView): String {
    val state = view.state
    return buildString {
        append(
            when {
                state.repository == null -> "Sync is off. Set it up with sync_prepare."
                !state.connected -> "Prepared for ${state.repository}, not connected yet. Deploy key to add with write access: ${view.publicKey}"
                else -> "Connected to ${state.repository}. Last sync: ${state.last ?: "never"}."
            },
        )
        view.problem?.let { append("\nThe last attempt failed: ${hint(it)}") }
        if (state.waiting.isNotEmpty() || view.emptied.isNotEmpty() || state.held.isNotEmpty()) append("\nSomething waits for the user on Settings, Sync between devices.")
    }
}

private fun hint(problem: Problem) = when (problem.kind) {
    Problem.Kind.Access -> "no access. The repository does not exist, or the deploy key is not added to it."
    Problem.Kind.ReadOnly -> "the deploy key may not write. Delete it on GitHub and add it again with write access."
    Problem.Kind.Public -> "the repository is public, so nothing was sent. It has to be private."
    Problem.Kind.Unchecked -> "GitHub did not say whether the repository is private, so nothing was sent. Try again later."
    Problem.Kind.Unreadable -> "the repository holds something else. Use one only for this."
    else -> problem.kind.name + if (problem.detail.isEmpty()) "" else " (${problem.detail})"
}

/** Lets the assistant do the legwork of setting sync up. Which repository the user's notes go to stays their press in the app. */
fun syncTools(app: App): List<Tool> {
    fun tool(name: String, description: String, fields: Map<String, String> = emptyMap(), call: suspend (JsonObject) -> ToolResult) = phoneTool(
        name, description,
        { fields.forEach { (field, about) -> putJsonObject(field) { put("type", "string"); put("description", about) } } },
        fields.keys.toList(), only = COMPANION,
    ) { arguments -> withContext(Dispatchers.Main) { call(arguments) } }
    return listOf(
        tool("sync_status", "Whether the user's notes, to-dos and skills are synced with their other devices, and what is missing.") { ToolResult(describe(app.sync.view.value)) },
        tool(
            "sync_prepare",
            "First step to sync notes, to-dos and skills with the user's other devices through a private GitHub repository of their own: makes a key for it and says how to go on. Only when they ask to set sync up.",
            mapOf("repository" to "owner/name, used only for this, such as <their GitHub name>/omp-sync. It need not exist yet; on a second device use the same one"),
        ) { arguments ->
            val state = app.sync.view.value.state
            check(!state.connected) { "Already connected to ${state.repository}. Only the user can disconnect it, on Settings, Sync between devices." }
            val repository = requireNotNull(repositoryOf(arguments.string("repository").orEmpty())) { "Not a GitHub repository: use owner/name" }
            // The same key again, if it was already made: it may have been added.
            if (state.repository != repository || app.sync.view.value.publicKey == null) app.sync.choose(repository).join()
            val view = app.sync.view.value
            val key = view.publicKey
            if (key == null || view.problem != null) ToolResult(describe(view), isError = true)
            else ToolResult("Deploy key for $repository: $key\n\n" + STEPS.replace("{repository}", repository).replace("{key}", key))
        },
        tool("sync_connect", "Last step after sync_prepare: the app asks the user whether to sync with the prepared repository, and does it if they press yes. This call waits for that.") {
            val state = app.sync.view.value.state
            check(!state.connected) { "Already connected to ${state.repository}." }
            checkNotNull(state.repository) { "Call sync_prepare first" }
            val away = !app.agent.visible
            if (away) KeepAliveService.alert(app, say("sync.ask_title"), say("sync.ask_why"))
            val yes = try {
                app.sync.askToConnect()
            } finally {
                if (away) KeepAliveService.clearAlert(app)
            }
            when (yes) {
                null -> ToolResult("The user did not answer; nothing was connected. Do not ask again unless they bring it up.", isError = true)
                false -> ToolResult("The user did not approve; nothing was connected. Do not ask again unless they bring it up.", isError = true)
                true -> app.sync.view.value.let { ToolResult(describe(it), isError = !it.state.connected) }
            }
        },
        tool("sync_now", "Sync with the user's other devices right now. It also happens by itself after changes and when the app opens.") {
            check(app.sync.view.value.state.connected) { "Sync is not connected" }
            app.sync.pull().let { ToolResult(describe(it), isError = it.problem != null) }
        },
    )
}
