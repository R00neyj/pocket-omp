package sh.omp.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import sh.omp.app.App
import sh.omp.app.companion.SkillChange
import sh.omp.app.companion.SkillQuestion
import sh.omp.app.i18n.Language
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.t
import sh.omp.app.sync.Kind
import sh.omp.app.sync.Problem
import sh.omp.app.sync.SyncQuestion
import sh.omp.app.sync.SyncView
import sh.omp.app.sync.Waiting
import sh.omp.app.sync.kindOf
import sh.omp.app.sync.repositoryOf
import sh.omp.app.sync.skillOf

private val Kind.title
    get() = when (this) {
        Kind.Memories -> "sync.kind.memories"
        Kind.Todos -> "sync.kind.todos"
        Kind.Skills -> "sync.kind.skills"
    }

internal val Problem.Kind.message
    get() = when (this) {
        Problem.Kind.Network -> "sync.problem.network"
        Problem.Kind.HostKey -> "sync.problem.host_key"
        Problem.Kind.Access -> "sync.problem.access"
        Problem.Kind.ReadOnly -> "sync.problem.read_only"
        Problem.Kind.Public -> "sync.problem.public"
        Problem.Kind.Unchecked -> "sync.problem.unchecked"
        Problem.Kind.Newer -> "sync.problem.newer"
        Problem.Kind.Unreadable -> "sync.problem.unreadable"
        Problem.Kind.Busy -> "sync.problem.busy"
        Problem.Kind.NoRoom -> "sync.problem.no_room"
        Problem.Kind.Other -> "sync.problem.other"
    }

@Composable
internal fun SyncPage(app: App, onBack: () -> Unit) = SettingsPage(t("sync.title"), onBack) {
    val view by app.sync.view.collectAsState()
    val installing by app.environment.progress.collectAsState()
    val open = LocalUriHandler.current
    val repository = view.state.repository

    Note(t("sync.what"))
    Note(t("sync.never"))
    view.problem?.let { Card(Modifier.fillMaxWidth()) { Problem(it) } }
    view.removed?.let {
        Card(Modifier.fillMaxWidth()) {
            Text(t("sync.remove_key", "repository" to it), style = Type.body, color = colors.ink)
            OmpButton(t("sync.open_keys") + " ↗", { open.openUri("https://github.com/$it/settings/keys") }, kind = ButtonKind.Quiet)
        }
    }
    when {
        repository == null -> Choose(app, view.running) { installing?.let { ProgressBar(it.fraction, it.label) } }
        !view.state.connected -> AddKey(app, view, repository)
        else -> Connected(app, view, repository)
    }
}

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(horizontal = space4), style = Type.caption, color = colors.ink2)

@Composable
private fun Problem(problem: Problem) {
    Text(t(problem.kind.message), style = Type.body, color = colors.ink)
    if (problem.detail.isNotEmpty()) SelectionContainer { Text(problem.detail, style = Type.code, color = colors.ink2) }
}

@Composable
private fun Choose(app: App, running: Boolean, progress: @Composable () -> Unit) {
    val open = LocalUriHandler.current
    var typed by rememberSaveable { mutableStateOf("") }
    val repository = repositoryOf(typed)
    Card(Modifier.fillMaxWidth()) {
        Text(t("sync.step.create"), style = Type.body, color = colors.ink)
        OmpButton(t("sync.create") + " ↗", { open.openUri("https://github.com/new") }, kind = ButtonKind.Quiet)
        Text(t("sync.step.enter"), style = Type.body, color = colors.ink)
        Field(typed, { typed = it.trim() }, t("sync.repository"), hint = t("sync.repository_hint"))
        progress()
        OmpButton(t(if (running) "sync.preparing" else "sync.make_key"), { repository?.let(app.sync::choose) }, enabled = repository != null && !running)
    }
}

@Composable
private fun AddKey(app: App, view: SyncView, repository: String) {
    val context = LocalContext.current
    val open = LocalUriHandler.current
    Card(Modifier.fillMaxWidth()) {
        Text(repository, style = Type.bodyStrong, color = colors.ink)
        Text(t("sync.step.key"), style = Type.body, color = colors.ink)
        view.publicKey?.let { key ->
            SelectionContainer { Text(key, style = Type.code, color = colors.ink2) }
            OmpButton(t("sync.copy_key"), { copy(context, key) }, kind = ButtonKind.Quiet)
        }
        OmpButton(t("sync.add_key") + " ↗", { open.openUri("https://github.com/$repository/settings/keys/new") }, kind = ButtonKind.Quiet)
        Text(t("sync.step.write"), style = Type.body, color = colors.ink)
        Text(t("sync.key_reach"), style = Type.caption, color = colors.ink2)
        view.emptied.takeIf { it.isNotEmpty() }?.let { Emptied(app, view) }
        OmpButton(t(if (view.running) "sync.running" else "sync.connect"), app.sync::connect, enabled = !view.running && view.publicKey != null)
        OmpButton(t("sync.change_repository"), app.sync::disconnect, kind = ButtonKind.Text, enabled = !view.running)
    }
}

@Composable
private fun Emptied(app: App, view: SyncView) {
    for (emptied in view.emptied) {
        Text(t(if (emptied.here) "sync.emptied_here" else "sync.emptied_there", "kind" to t(emptied.kind.title)), style = Type.body, color = colors.ink)
    }
    OmpButton(t("sync.restore"), { app.sync.answerEmptied(true) }, enabled = !view.running)
    OmpButton(t("sync.delete_too"), { app.sync.answerEmptied(false) }, kind = ButtonKind.Quiet, enabled = !view.running)
}

@Composable
private fun Connected(app: App, view: SyncView, repository: String) {
    val language = LocalLanguage.current
    val state = view.state
    var disconnecting by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<Waiting?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Text(repository, style = Type.bodyStrong, color = colors.ink)
        val last = state.last?.let {
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(language.locale).format(it.atZone(ZoneId.systemDefault()))
        }
        Text(if (last == null) t("sync.never_synced") else t("sync.last", "time" to last), style = Type.caption, color = colors.ink2)
        OmpButton(t(if (view.running) "sync.running" else "sync.now"), app.sync::now, enabled = !view.running)
    }
    if (view.emptied.isNotEmpty()) Card(Modifier.fillMaxWidth()) { Emptied(app, view) }
    if (state.waiting.isNotEmpty()) {
        Heading(t("sync.waiting"), Modifier.padding(horizontal = space4))
        Card(Modifier.fillMaxWidth()) {
            for (waiting in state.waiting) key(waiting.path) {
                val (name, change) = skillOf(waiting.path)!!
                val title = if (change) t("skill.$name.name") else name
                NavRow(title, t(if (waiting.theirs == null) "sync.waiting_delete" else "sync.waiting_change"), { opened = waiting })
            }
        }
    }
    if (state.held.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
        Text(t("sync.held"), style = Type.body, color = colors.ink)
        for ((kind, paths) in state.held.groupBy { kindOf(it) }) {
            if (kind != null) Text(t("sync.held_count", "kind" to t(kind.title), "count" to paths.size), style = Type.caption, color = colors.ink2)
        }
    }
    if (state.skipped > 0) Note(t("sync.skipped", "count" to state.skipped))
    OmpButton(t("sync.disconnect"), { disconnecting = true }, kind = ButtonKind.Text, enabled = !view.running)

    if (disconnecting) ConfirmSheet(
        t("sync.disconnect_title"), t("sync.disconnect_lost"), t("sync.disconnect"), { disconnecting = false }, app.sync::disconnect,
    )
    // Gone from the list once answered, or replaced when the other side changed again.
    opened?.takeIf { it in state.waiting }?.let { waiting ->
        key(waiting) { Ask(app, waiting) { opened = null } }
    }
}

/** Asked the way the assistant's own change of a skill is; closing the sheet leaves it waiting. */
@Composable
private fun Ask(app: App, waiting: Waiting, onClose: () -> Unit) {
    val (name, change) = skillOf(waiting.path)!!
    val skill = app.skills.find(name)
    val mine = app.skills.written().firstOrNull { it.name == name }
    val theirs = waiting.theirs
    val question = remember {
        SkillQuestion(
            SkillChange(name, theirs?.description?.ifEmpty { null } ?: mine?.description ?: waiting.mine?.description.orEmpty(), theirs?.text, mine?.text, change, skill?.on ?: true),
            CompletableDeferred(),
        )
    }
    LaunchedEffect(question) {
        app.sync.answer(waiting, question.answer.await())
        onClose()
    }
    val earlier = mine?.description?.takeIf { theirs != null && !change && it != theirs.description }
    SkillApproval(question, fromSync = true, earlierDescription = earlier, onDismiss = onClose)
}

/** One line about a sync the user asked for on the hub, with the way to what still needs them. False if it failed. */
internal fun synced(view: SyncView, notices: Notices, language: Language, open: () -> Unit): Boolean {
    val problem = view.problem
    val waits = view.emptied.isNotEmpty() || view.state.waiting.isNotEmpty() || view.state.held.isNotEmpty()
    when {
        problem != null -> notices.show(language.text(problem.kind.message), language.text("sync.look"), onAction = open)
        waits -> notices.show(language.text("sync.done_waiting"), language.text("sync.look"), onAction = open)
        else -> notices.show(language.text("sync.done"))
    }
    return problem == null
}

/** The assistant prepared the repository; where the user's notes go is for them to say. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SyncApproval(question: SyncQuestion) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(300 + APPROVE_DELAY_MS); armed = true }
    ModalBottomSheet(
        { question.answer.complete(false) }, sheetState = feltSheetState(),
        containerColor = colors.card, scrimColor = colors.scrim, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        CompositionLocalProvider(LocalOnCard provides true) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = space16, end = space16, bottom = space12),
                Arrangement.spacedBy(space8),
            ) {
                Text(t("sync.ask_heading"), Modifier.semantics { heading() }, style = Type.heading, color = colors.ink)
                Text(question.repository, style = Type.bodyStrong, color = colors.ink)
                Text(t("sync.ask_check"), style = Type.body, color = colors.ink)
                Text(t("sync.what"), style = Type.caption, color = colors.ink2)
                CompositionLocalProvider(LocalTap provides Tap.None) {
                    OmpButton(t("sync.connect"), { if (armed) question.answer.complete(true) })
                    OmpButton(t("sync.ask_refuse"), { question.answer.complete(false) }, kind = ButtonKind.Quiet)
                }
            }
        }
    }
}
