package sh.omp.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.omp.app.App
import sh.omp.app.env.FolderSize
import sh.omp.app.env.clearCaches
import sh.omp.app.env.clearContents
import sh.omp.app.env.deleteTree
import sh.omp.app.env.measure
import sh.omp.app.env.projectFolders
import sh.omp.app.i18n.t

private class Project(val folder: File, val size: FolderSize)

private class Sizes(val installed: Long, val temporary: Long, val projects: List<Project>)

private sealed interface Question {
    class Caches(val project: Project) : Question
    class Delete(val project: Project) : Question
}

/** What takes the phone's space, and what of it can be thrown away. */
@Composable
internal fun StorageSettings(app: App, onBack: () -> Unit) {
    var browsing by rememberSaveable { mutableStateOf<String?>(null) }
    browsing?.let { path ->
        val close = { browsing = null }
        BackHandler(onBack = close)
        Files(File(path), close, onMention = null)
        return
    }
    var version by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var question by remember { mutableStateOf<Question?>(null) }
    val scope = rememberCoroutineScope()
    val installing by app.environment.progress.collectAsState()
    val environment = app.environment
    val temporary = remember { environment.temporary.map(::File) }
    val sizes by produceState<Sizes?>(null, version) {
        value = withContext(Dispatchers.IO) {
            val context = coroutineContext
            val check = { context.ensureActive() }
            val inTemporary = temporary.sumOf { measure(it, check).size }
            // The temporary folder of the tools lies inside them and is counted on its own.
            val inTools = measure(environment.prefix, check).size - measure(File(environment.prefix, "tmp"), check).size
            val projects = projectFolders(environment.projects).map { Project(it, measure(it, check)) }.sortedByDescending { it.size.size }
            Sizes(inTools.coerceAtLeast(0), inTemporary, projects)
        }
    }
    val failed = t("storage.failed")
    val busyHere = t("storage.busy")
    fun inUse(folder: File) = app.agents.any { it.worksIn(folder) }
    fun run(work: () -> Boolean) {
        working = true
        problem = null
        scope.launch {
            if (!withContext(Dispatchers.IO) { work() }) problem = failed
            working = false
            version++
        }
    }

    Framed(t("settings.storage"), onBack) {
        val loaded = sizes
        if (loaded == null) {
            Text(t("storage.measuring"), Modifier.padding(space16), style = Type.caption, color = colors.ink3)
            return@Framed
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(space16), verticalArrangement = Arrangement.spacedBy(space12)) {
            problem?.let { item("problem") { Text(it, style = Type.caption, color = colors.red) } }
            item("installed") { Card(Modifier.fillMaxWidth()) { SizeRow(t("storage.installed"), loaded.installed) } }
            item("temporary") {
                Card(Modifier.fillMaxWidth()) {
                    SizeRow(t("storage.temporary"), loaded.temporary)
                    // Running work and installing keep files there.
                    val busy = app.agents.any { it.busy } || installing != null
                    if (busy) Text(t("storage.temporary_busy"), style = Type.caption, color = colors.ink3)
                    OmpButton(
                        t("storage.temporary_clear"),
                        {
                            if (app.agents.none { it.busy } && environment.progress.value == null) run { clearContents(temporary) }
                        },
                        kind = ButtonKind.Quiet, enabled = !busy && !working && loaded.temporary > 0,
                    )
                }
            }
            item("projects-title") { Text(t("storage.projects"), style = Type.bodyStrong, color = colors.ink) }
            if (loaded.projects.isEmpty()) item("none") { Text(t("storage.none"), style = Type.body, color = colors.ink2) }
            items(loaded.projects, key = { it.folder.name }) { project ->
                Card(Modifier.fillMaxWidth()) {
                    SizeRow(project.folder.name, project.size.size)
                    for (cache in project.size.caches.take(5)) SizeRow(cache.path, cache.size, small = true)
                    val more = project.size.caches.size - 5
                    if (more > 0) Text(t("storage.more", "count" to more), style = Type.caption, color = colors.ink3)
                    OmpButton(t("storage.browse"), { browsing = project.folder.path }, kind = ButtonKind.Text, icon = Icons.Outlined.FolderOpen)
                    if (project.size.caches.isNotEmpty()) {
                        OmpButton(t("storage.caches_clear"), { question = Question.Caches(project) }, kind = ButtonKind.Quiet, enabled = !working)
                    }
                    OmpButton(t("storage.delete"), { question = Question.Delete(project) }, kind = ButtonKind.Text, enabled = !working, icon = Icons.Outlined.DeleteOutline)
                }
            }
        }
    }

    when (val asked = question) {
        null -> {}
        is Question.Caches -> {
            val folder = asked.project.folder
            Confirm(
                t("storage.caches_title"), folder.name, t("storage.caches_why"), t("storage.caches_clear"), inUse(folder), busyHere,
                asked.project.size.caches.map { it.path to it.size }, { question = null },
            ) {
                if (!inUse(folder)) run { clearCaches(folder, asked.project.size.caches.map { it.path }) }
            }
        }
        is Question.Delete -> {
            val folder = asked.project.folder
            Confirm(
                t("storage.delete_title", "name" to folder.name), null, t("storage.delete_why"), t("storage.delete"),
                inUse(folder), busyHere, emptyList(), { question = null },
            ) {
                if (inUse(folder)) return@Confirm
                if (app.agent.project.startsWith(folder)) app.agent.chooseProject(environment.projects)
                // A new folder of the same name must not inherit what was allowed in this one.
                app.settings.standing.value.filter { File(it.project).startsWith(folder) }.forEach { app.settings.setStanding(it, false) }
                run { deleteTree(folder) }
            }
        }
    }
}

@Composable
private fun SizeRow(name: String, size: Long, small: Boolean = false) = Row(
    Modifier.fillMaxWidth(), Arrangement.spacedBy(space12), Alignment.CenterVertically,
) {
    Text(
        name, Modifier.weight(1f), style = if (small) Type.caption else Type.body, color = if (small) colors.ink2 else colors.ink,
        maxLines = 1, overflow = if (small) TextOverflow.StartEllipsis else TextOverflow.Ellipsis,
    )
    Text(fileSize(size), style = Type.captionNumber, color = colors.ink3)
}

/** A sheet that says what will be deleted; the paths are never shortened. */
@Composable
private fun Confirm(
    title: String,
    name: String?,
    why: String,
    action: String,
    busy: Boolean,
    busyText: String,
    paths: List<Pair<String, Long>>,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val cancel = t("ai.cancel")
    PickSheet(title, onDismiss) {
        item {
            Column(Modifier.padding(horizontal = space12), Arrangement.spacedBy(space8)) {
                if (name != null) Text(name, style = Type.bodyStrong, color = colors.ink)
                Text(why, style = Type.body, color = colors.ink2)
                if (busy) Text(busyText, style = Type.body, color = colors.red)
            }
        }
        items(paths, key = { it.first }) { (path, size) ->
            Column(Modifier.padding(horizontal = space12)) {
                Text(path, style = Type.code, color = colors.ink)
                Text(fileSize(size), style = Type.captionNumber, color = colors.ink3)
            }
        }
        item {
            Column(Modifier.padding(horizontal = space12), Arrangement.spacedBy(space8)) {
                OmpButton(action, { onDismiss(); onConfirm() }, enabled = !busy, icon = Icons.Outlined.DeleteOutline)
                OmpButton(cancel, onDismiss, kind = ButtonKind.Text)
            }
        }
    }
}
