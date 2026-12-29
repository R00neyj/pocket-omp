package sh.omp.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.omp.app.i18n.t
import java.io.File

/** The folder new conversations start in: one inside [root], or [root] itself for no project. */
class Projects(val root: File, val current: File, val choose: (File) -> Unit) {
    val name: String? get() = current.name.takeIf { current != root }

    /** What the composer says; a long name must not push out what sending does. */
    @Composable
    fun hint(): String = name?.let { t("hub.input_in", "project" to if (it.codePointCount(0, it.length) > 16) it.substring(0, it.offsetByCodePoints(0, 15)).trimEnd() + "…" else it) } ?: t("hub.input")
}

/** Why [name] cannot be a new folder in [taken], as a string key; null when it can. */
internal fun folderProblem(name: String, taken: Collection<String>): String? = when {
    name.isEmpty() -> null
    '/' in name || name.startsWith('.') || name.any { it.isISOControl() } -> "project.bad_name"
    name.toByteArray().size > 200 -> "project.long_name"
    taken.any { it.equals(name, ignoreCase = true) } -> "project.taken"
    else -> null
}

@Composable
fun ProjectSheet(projects: Projects, onDismiss: () -> Unit) {
    var making by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val folders by produceState<List<File>?>(null, projects.root) {
        value = withContext(Dispatchers.IO) {
            projects.root.listFiles { file -> file.isDirectory && !file.name.startsWith(".") }.orEmpty().sortedByDescending { it.lastModified() }
        }
    }
    fun pick(folder: File) {
        projects.choose(folder)
        onDismiss()
    }
    PickSheet(t(if (making) "project.new" else "project.title"), onDismiss) {
        val all = folders ?: return@PickSheet
        if (making) {
            item {
            var name by remember { mutableStateOf("") }
            val problem = folderProblem(name.trim(), all.map { it.name })
            CompositionLocalProvider(LocalOnCard provides true) {
                Column(Modifier.padding(horizontal = space12, vertical = space8), Arrangement.spacedBy(space16)) {
                    Field(name, { name = it }, t("project.name"), error = problem?.let { t(it) })
                    Pair(t("project.back"), { making = false }, t("project.make"), {
                        pick(File(projects.root, name.trim()).apply { mkdirs() })
                    }, endEnabled = name.isNotBlank() && problem == null)
                }
            }
            }
            return@PickSheet
        }
        item(key = "/new") { Choose(t("project.new"), null, null, false) { making = true } }
        item(key = "/none") { Choose(t("project.none"), t("project.none_help"), null, projects.current == projects.root) { pick(projects.root) } }
        if (all.size > SEARCH_FROM) searchRow(query) { query = it }
        items(all.filter { it.name.contains(query.trim(), ignoreCase = true) }, key = { it.name }) { Choose(it.name, null, null, it == projects.current) { pick(it) } }
    }
}
