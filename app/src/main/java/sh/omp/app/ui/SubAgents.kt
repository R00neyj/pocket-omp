package sh.omp.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sh.omp.app.acp.SubAgent
import sh.omp.app.acp.shortModel
import sh.omp.app.i18n.t

/** A card for each subagent: who, how long, what it does now, and with which model. Those at work come first. */
@Composable
internal fun SubAgents(agents: List<SubAgent>) {
    if (agents.isEmpty()) return
    var open by remember { mutableStateOf<String?>(null) }
    var listing by remember { mutableStateOf(false) }
    // Those that are done share one card, or they would push out the ones at work.
    val (working, done) = agents.partition { it.running }
    val alone = working.size + (if (done.isEmpty()) 0 else 1) == 1
    val scroll = rememberLazyListState()
    LazyRow(Modifier.fillMaxWidth().padding(vertical = space4).sideHint(scroll), scroll, contentPadding = PaddingValues(horizontal = space12), horizontalArrangement = Arrangement.spacedBy(space8)) {
        items(working, key = { it.id }) { AgentCard(it, if (alone) Modifier.fillParentMaxWidth() else Modifier.width(220.dp)) { open = it.id } }
        if (done.isNotEmpty()) item(key = "/done") {
            Column(
                (if (alone) Modifier.fillParentMaxWidth() else Modifier.width(160.dp)).pressable({ listing = true }, shape = RoundedCornerShape(12.dp), role = Role.Button)
                    .background(colors.card, RoundedCornerShape(12.dp)).padding(horizontal = space12, vertical = space8),
            ) {
                Text(t("agents.done", "count" to done.size), style = Type.captionStrong, color = colors.ink)
                Text(done.asReversed().joinToString { it.id }, style = Type.caption, color = colors.ink3, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (listing) PickSheet(t("agents.done", "count" to done.size), { listing = false }) {
        items(done.asReversed(), key = { it.id }) { Choose(it.id, about(it), null, false) { listing = false; open = it.id } }
    }
    agents.firstOrNull { it.id == open }?.let { SubAgentSheet(it) { open = null } }
}

/** All that is known of what [agent] did, newest first. */
@Composable
internal fun SubAgentSheet(agent: SubAgent, onDismiss: () -> Unit) {
    PickSheet(agent.id, onDismiss) {
            item { Text(about(agent), Modifier.padding(horizontal = space12, vertical = space4), style = Type.caption, color = colors.ink3) }
            if (agent.steps.isEmpty()) item { Text(t("hub.activity.thinking"), Modifier.padding(space12), style = Type.body, color = colors.ink2) }
            items(agent.steps.asReversed()) { step ->
                Column(Modifier.fillMaxWidth().padding(horizontal = space12, vertical = space4)) {
                    Text(step.about.ifEmpty { step.tool }, style = Type.body, color = colors.ink)
                    if (step.about.isNotEmpty()) Text(step.tool, style = Type.caption, color = colors.ink3)
                }
            }
    }
}

private const val ROWS = 3

/** The subagents of a task in the hub's list: each one's name, what it does and how it stands. */
@Composable
internal fun SubAgentRows(agents: List<SubAgent>) {
    if (agents.isEmpty()) return
    var open by remember { mutableStateOf<String?>(null) }
    val sorted = agents.sortedByDescending { it.running }
    Column(Modifier.padding(horizontal = space12).padding(bottom = space8)) {
        sorted.take(ROWS).forEach { agent ->
            Row(
                Modifier.fillMaxWidth().pressable({ open = agent.id }, shape = RoundedCornerShape(8.dp), role = Role.Button).heightIn(min = 48.dp),
                Arrangement.spacedBy(space8), Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).background(if (agent.running) colors.run else if (agent.failed) colors.red else colors.ink3, CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(agent.id, style = Type.captionStrong, color = colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(agent.steps.lastOrNull()?.let { it.about.ifEmpty { it.tool } } ?: t("hub.activity.thinking"), style = Type.caption, color = colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(standing(agent), style = Type.captionNumber, color = if (agent.failed) colors.red else colors.ink3, softWrap = false)
            }
        }
        if (sorted.size > ROWS) Text(t("conversation.more_agents", "count" to sorted.size - ROWS), style = Type.caption, color = colors.ink3)
    }
    agents.firstOrNull { it.id == open }?.let { SubAgentSheet(it) { open = null } }
}

@Composable
private fun standing(agent: SubAgent) = if (agent.running) elapsed(agent.startedAt) else t(if (agent.failed) "agents.failed" else "hub.section.done")

private fun about(agent: SubAgent) = listOfNotNull(agent.kind.ifEmpty { null }, agent.model?.let(::shortModel), agent.effort).joinToString(" · ")

@Composable
private fun AgentCard(agent: SubAgent, modifier: Modifier, onOpen: () -> Unit) = Column(
    modifier.pressable(onOpen, shape = RoundedCornerShape(12.dp), role = Role.Button).background(colors.card, RoundedCornerShape(12.dp)).padding(horizontal = space12, vertical = space8),
) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(space8), Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(if (agent.running) colors.run else if (agent.failed) colors.red else colors.ink3, CircleShape))
        Text(agent.id, Modifier.weight(1f), style = Type.captionStrong, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(standing(agent), style = Type.captionNumber, color = colors.ink3, softWrap = false)
    }
    val step = agent.steps.lastOrNull()
    Text(step?.let { it.about.ifEmpty { it.tool } } ?: t("hub.activity.thinking"), style = Type.caption, color = colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(space8)) {
        Text(listOfNotNull(agent.model?.let(::shortModel), agent.effort).joinToString(" · "), Modifier.weight(1f), style = Type.caption, color = colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        agent.percent?.let { Text("${it.toInt()}%", style = Type.captionNumber, color = colors.ink3, softWrap = false) }
    }
}
