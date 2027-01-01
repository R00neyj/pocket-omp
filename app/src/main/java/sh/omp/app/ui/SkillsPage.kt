package sh.omp.app.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import sh.omp.app.App
import sh.omp.app.companion.MAX_SKILL_TEXT
import sh.omp.app.companion.Skill
import sh.omp.app.companion.SkillQuestion
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.original
import sh.omp.app.i18n.t

/** A built-in skill is named in the app's language; one of the user's own goes by what they or omp called it. */
@Composable
private fun title(skill: Skill) = if (skill.builtin == null) skill.name else t("skill.${skill.name}.name")

@Composable
private fun about(skill: Skill) = if (skill.builtin == null) skill.description else t("skill.${skill.name}.description")

@Composable
internal fun SkillsPage(app: App, onBack: () -> Unit) {
    val skills by app.skills.all.collectAsState()
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    val skill = skills.firstOrNull { it.name == opened }
    if (skill != null) {
        SkillPage(app, skill) { opened = null }
        return
    }
    BackHandler(onBack = onBack)
    SettingsPage(t("skills.title"), onBack, scroll) {
        Text(t("skills.help"), Modifier.padding(horizontal = space4), style = Type.caption, color = colors.ink2)
        val (builtin, own) = skills.partition { it.builtin != null }
        for ((heading, rows) in listOf("skills.own" to own, "skills.builtin" to builtin)) {
            Heading(t(heading), Modifier.padding(horizontal = space4))
            RowCard {
                if (rows.isEmpty()) Empty(t("skills.own_empty"))
                rows.forEach {
                    val marks = listOfNotNull(
                        t("skills.off").takeIf { _ -> !it.on },
                        t("skills.changed").takeIf { _ -> it.builtin != null && it.text != null },
                        about(it),
                    )
                    NavRow(title(it), marks.joinToString(" · "), { opened = it.name }, valueLines = 3)
                }
            }
        }
    }
}

@Composable
private fun SkillPage(app: App, skill: Skill, onBack: () -> Unit) {
    var draft by rememberSaveable(skill.name) { mutableStateOf<String?>(null) }
    val language = LocalLanguage.current
    val scroll = rememberScrollState()
    BackHandler { if (draft != null) draft = null else onBack() }
    SettingsPage(title(skill), { if (draft != null) draft = null else onBack() }, scroll) {
        val typed = draft
        if (typed != null) {
            if (skill.builtin != null) Text(t("skills.change_help"), Modifier.padding(horizontal = space4), style = Type.caption, color = colors.ink2)
            Field(typed, { draft = it.take(MAX_SKILL_TEXT) }, t("skills.text"), kind = FieldKind.Lines)
            OmpButton(t("skills.save"), {
                app.skills.save(skill.name, skill.description, typed)
                draft = null
            }, enabled = typed.isNotBlank())
            return@SettingsPage
        }
        Text(about(skill), Modifier.padding(horizontal = space4), style = Type.body, color = colors.ink2)
        RowCard { MarkRow(Mark.Switch, t("skills.use"), null, skill.on, { app.skills.setOn(skill.name, it) }) }
        skill.builtin?.let { Body(t("skills.base_text"), it.body) }
        skill.text?.let { Body(t(if (skill.builtin == null) "skills.text" else "skills.user_text"), it) }
        OmpButton(t(if (skill.text == null) "skills.add_change" else "skills.edit"), { draft = skill.text.orEmpty() }, kind = ButtonKind.Quiet)
        if (skill.text != null) {
            val own = skill.builtin == null
            OmpButton(t(if (own) "skills.delete" else "skills.remove_change"), {
                if (own) onBack()
                deleted(language, language.text(if (own) "skills.deleted" else "skills.change_deleted"), app.skills.remove(skill.name))
            }, kind = ButtonKind.Text)
        }
    }
}

@Composable
private fun Body(title: String, text: String) {
    Heading(title, Modifier.padding(horizontal = space4))
    Card(Modifier.fillMaxWidth()) { SelectionContainer { Markdown(text) } }
}

/**
 * What omp asks to save, shown as written, not as Markdown, so that nothing of it is hidden. The buttons are at its
 * end, so it has been scrolled through when they are pressed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SkillApproval(
    question: SkillQuestion,
    /** The change was made on another device. */
    fromSync: Boolean = false,
    earlierDescription: String? = null,
    onDismiss: () -> Unit = { question.answer.complete(false) },
) {
    val change = question.change
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(300 + APPROVE_DELAY_MS); armed = true }
    val title = when {
        change.remove -> if (change.builtin) "approval.skill.remove_change_title" else "approval.skill.delete_title"
        change.new -> "approval.skill.new_title"
        else -> "approval.skill.change_title"
    }
    ModalBottomSheet(
        onDismiss, sheetState = feltSheetState(),
        containerColor = colors.card, scrimColor = colors.scrim, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        CompositionLocalProvider(LocalOnCard provides true) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = space16, end = space16, bottom = space12),
                Arrangement.spacedBy(space8),
            ) {
                Text(t(title), Modifier.semantics { heading() }, style = Type.heading, color = colors.ink)
                Original(original(title))
                if (fromSync) Text(t("sync.skill_from"), style = Type.body, color = colors.ink)
                val name = if (change.builtin) t("skill.${change.name}.name") + " (${change.name})" else change.name
                val about = if (change.builtin) t("skill.${change.name}.description") else change.description
                Text(t("approval.skill.name", "name" to name), style = Type.body, color = colors.ink)
                Text(t("approval.skill.when", "description" to about), style = Type.body, color = colors.ink)
                earlierDescription?.let { Text(t("sync.skill_earlier", "description" to it), style = Type.caption, color = colors.ink2) }
                if (!change.on) Text(t("approval.skill.off"), style = Type.caption, color = colors.ink2)
                change.text?.let { Written(t("approval.skill.text"), it) }
                change.before?.let { Written(t(if (change.remove) "approval.skill.lost" else "approval.skill.before"), it) }
                if (!change.remove) Text(t(if (fromSync) "sync.skill_note" else "approval.skill.note"), style = Type.caption, color = colors.ink2)
                CompositionLocalProvider(LocalTap provides Tap.None) {
                    DecisionButton(
                        if (!change.remove) "approval.skill.save" else if (change.builtin) "approval.skill.remove_change" else "approval.skill.delete",
                        { if (armed) question.answer.complete(true) },
                    )
                    DecisionButton(
                        if (change.remove) "approval.skill.keep" else "approval.skill.refuse",
                        { question.answer.complete(false) }, kind = ButtonKind.Quiet,
                    )
                }
            }
        }
    }
}

@Composable
private fun Written(label: String, text: String) {
    Text(label, style = Type.bodyStrong, color = colors.ink)
    SelectionContainer { Text(text, style = Type.body, color = colors.ink2) }
}
