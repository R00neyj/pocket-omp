package sh.omp.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.omp.app.App
import sh.omp.app.companion.DreamStore
import sh.omp.app.companion.Dreaming
import sh.omp.app.companion.EraseQuestion
import sh.omp.app.companion.Memories
import sh.omp.app.companion.Outcome
import sh.omp.app.companion.undoable
import sh.omp.app.i18n.Language
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.t

/** All that goes is shown before the button that deletes it, which cannot be undone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EraseApproval(question: EraseQuestion) {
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
                Text(t("erase.title"), Modifier.semantics { heading() }, style = Type.heading, color = colors.ink)
                Text(t("erase.lost"), style = Type.body, color = colors.ink)
                for (said in question.said) {
                    Text(said.text, style = Type.body, color = if (said.user) colors.ink else colors.ink2)
                }
                Text(t("erase.limits"), style = Type.caption, color = colors.ink2)
                CompositionLocalProvider(LocalTap provides Tap.None) {
                    OmpButton(t("erase.delete"), { if (armed) question.answer.complete(true) })
                    OmpButton(t("erase.keep"), { question.answer.complete(false) }, kind = ButtonKind.Quiet)
                }
            }
        }
    }
}

/** Off until the user turns it on: it sends the chat to the model while they are away. */
@Composable
internal fun NightTidying(app: App, now: Boolean = true) {
    val store = remember { DreamStore(app) }
    val dream by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val clock = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(LocalLanguage.current.locale)
    RowCard {
        MarkRow(Mark.Switch, t("dream.switch"), t("dream.detail"), dream.on, { on ->
            store.update { it.copy(on = on) }
            app.schedules.arm()
            if (on) scope.launch {
                Dreaming(app).settle()
                app.schedules.arm()
            }
        })
        if (dream.on) Text(t("dream.time", "time" to clock.format(dream.time)), Modifier.padding(bottom = space8), style = Type.caption, color = colors.ink3)
        if (now) TidyNow(app)
    }
}

/** What the nights do, at once; what came of it is shown here as well as in the chat. */
@Composable
private fun TidyNow(app: App) {
    val tidying by Dreaming.tidying.collectAsState()
    Column(Modifier.padding(bottom = space8), Arrangement.spacedBy(space4)) {
        OmpButton(t(if (tidying.running) "dream.running" else "dream.now"), { Dreaming(app).now() }, kind = ButtonKind.Quiet, enabled = !tidying.running)
        when (tidying.outcome) {
            Outcome.Told -> tidying.run?.let { DreamtChanges(app.memories, it) }
            Outcome.Nothing -> Text(t("dream.nothing"), style = Type.caption, color = colors.ink3)
            Outcome.Failed -> Text(t("dream.failed"), style = Type.caption, color = colors.red)
            null -> {}
        }
    }
}

/** On the card of a dream: the way to what really changed. */
@Composable
internal fun DreamtChanges(memories: Memories, run: String) {
    val past by memories.past.collectAsState()
    var open by remember(run) { mutableStateOf(false) }
    val count = past.count { it.run == run }
    if (count > 0) OmpButton(t("dream.show", "count" to count), { open = true }, Modifier.padding(top = space12), ButtonKind.Quiet)
    if (open) ChangesSheet(memories, run) { open = false }
}

/** What was changed in the notes, by the night [run] or by any, the newest first. */
@Composable
internal fun ChangesSheet(memories: Memories, run: String?, onDismiss: () -> Unit) {
    val past by memories.past.collectAsState()
    val now by memories.all.collectAsState()
    val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LocalLanguage.current.locale)
    PickSheet(t("dream.changes"), onDismiss) {
        items(past.filter { run == null || it.run == run }.asReversed()) { change ->
            val before = change.before
            val after = change.after
            val kind = if (before == null) "dream.added" else if (after == null) "dream.removed" else "dream.changed"
            Column(Modifier.fillMaxWidth().padding(horizontal = space12, vertical = space8), Arrangement.spacedBy(space4)) {
                Text(t(kind, "date" to dates.format(change.at.atZone(ZoneId.systemDefault()))), style = Type.caption, color = colors.ink3)
                Text((after ?: before)!!.text, style = Type.body, color = colors.ink)
                if (before != null && after != null) Text(t("dream.before", "text" to before.text), style = Type.caption, color = colors.ink2)
                if (undoable(change, now)) OmpButton(t("dream.undo"), { memories.undo(change) }, kind = ButtonKind.Text)
                else Text(t("dream.stale"), style = Type.caption, color = colors.ink3)
            }
        }
    }
}

/** What the nightly tidying wrote down of the chat, so that the user sees and can delete all that is kept. */
@Composable
internal fun Outline(app: App) {
    val store = remember { DreamStore(app) }
    val dream by store.state.collectAsState()
    val language = LocalLanguage.current
    if (dream.outline.isEmpty()) return
    Heading(t("dream.outline"), Modifier.padding(horizontal = space4))
    RowCard {
        dream.outline.asReversed().forEach { chapter ->
            Removable(chapter.text, language.chapter(chapter.key), t("dream.outline_remove")) {
                store.forget(chapter.key)?.let { undo -> deleted(language, language.text("dream.outline_removed"), undo) }
            }
        }
    }
}

private fun Language.chapter(key: String): String {
    val monday = runCatching { LocalDate.parse(key) }.getOrNull()
        ?: return runCatching { DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(YearMonth.parse(key)) }.getOrDefault(key)
    return text("dream.week", "date" to DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(monday))
}
