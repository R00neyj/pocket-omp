package sh.omp.app.ui

import sh.omp.app.acp.Fill
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.omp.app.App
import sh.omp.app.acp.AppCommand
import sh.omp.app.acp.Attachment
import sh.omp.app.acp.Choice
import sh.omp.app.acp.Command
import sh.omp.app.acp.ConfigOption
import sh.omp.app.acp.Diff
import sh.omp.app.acp.Entry
import sh.omp.app.connect.actionKey
import sh.omp.app.connect.productName
import sh.omp.app.acp.FormPrompt
import sh.omp.app.acp.PermissionPrompt
import sh.omp.app.acp.question
import sh.omp.app.acp.Prompt
import sh.omp.app.acp.Transcript
import sh.omp.app.acp.Usage
import sh.omp.app.i18n.Language
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.acp.ModelInfo
import sh.omp.app.acp.Compaction
import sh.omp.app.acp.shortModel
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.runtime.rememberUpdatedState
import android.content.Intent
import android.speech.RecognizerIntent
import sh.omp.app.Quick
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.style.TextAlign
import kotlin.math.abs
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.drawWithContent
import sh.omp.app.i18n.original
import sh.omp.app.i18n.say
import sh.omp.app.i18n.t
import java.util.WeakHashMap


/** One row of the conversation: a message, or a run of thinking and tool calls folded together. */
internal class Line(val start: Int, val entries: List<Entry>)

private val Entry.isStep get() = this is Entry.Tool || this is Entry.Thought

private fun lines(entries: List<Entry>): List<Line> {
    val lines = ArrayList<Line>()
    var i = 0
    while (i < entries.size) {
        val start = i++
        if (entries[start].isStep) while (i < entries.size && entries[i].isStep) i++
        // Work still going on is shown above the composer, not among what was done.
        val shown = entries.subList(start, i).filterNot { it is Entry.Tool && it.running }
        if (shown.isNotEmpty()) lines += Line(start, shown)
    }
    return lines
}

/** What the conversation screen shows, free of the agent so that extreme values can be tried. */
internal class TaskView(
    val transcript: Transcript,
    val running: Boolean,
    val startedAt: Long,
    val prompts: List<Prompt<*>>,
    /** Null while the conversation is being made. */
    val draft: String?,
    /** Screen control waits because the user opened this app; calling this goes on. */
    val resume: (() -> Unit)? = null,
    val catalog: Map<String, ModelInfo> = emptyMap(),
    /** Set for the one lasting chat, which looks like a chat. */
    val assistant: Assistant? = null,
    /** omp's conversations, where the app answers some commands itself. */
    val appCommands: Boolean = false,
    /** The link while this conversation is shared. A card of an earlier sharing has nothing to open or end. */
    val sharedLink: String? = null,
    val images: SnapshotStateList<Attachment> = mutableStateListOf(),
    /** How many replies, and since when news, had not been seen as this page opened. */
    val unread: Int = 0,
    val newsSince: Long = Long.MAX_VALUE,
    /** The search this conversation was opened with. */
    val find: Find? = null,
    /** Asks for what is left of the accounts' limits. Null where omp does not know them. */
    val limits: (suspend () -> Limits)? = null,
)

class TaskActions(
    val back: () -> Unit,
    val draft: (String) -> Unit,
    val send: (String, List<Attachment>) -> Unit,
    val stop: () -> Unit,
    val option: (ConfigOption, String) -> Unit,
    val files: () -> Unit,
    val endFind: () -> Unit = {},
    val openShare: (String) -> Unit = {},
    val endShare: () -> Unit = {},
    /** Null while the conversation cannot be deleted. */
    val delete: (() -> Unit)? = null,
    /** Opens the page with all usage. */
    val usage: () -> Unit = {},
)

@Composable
internal fun TaskScreen(view: TaskView, actions: TaskActions) {
    val typing = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(colors.pane)) {
        Column(Modifier.systemBarsPadding().imePadding()) {
            if (view.assistant != null) AssistantTop(view.assistant, view.running, actions.back) else Top(view.transcript.title, actions)
            // A title found by itself leaves nothing to show in here.
            view.find?.let { if (it.found?.isEmpty() != true) FindBar(it, actions.endFind) }
            if (view.running && view.resume != null) Banner(t("screen_control.paused_here"), t("screen_control.resume"), view.resume)
            Talk(view, actions, Modifier.weight(1f))
            if (view.running) Live(view)
            if (view.running) SubAgents(view.transcript.agents)
            Todos(view.transcript.plan)
            Notice(appNotices, Modifier.padding(horizontal = space16, vertical = space4))
            if (view.draft != null) Composer(view.transcript, view.running, view.draft, view.assistant?.let { t("omp.input", "name" to it.name) } ?: t("conversation.input"), actions.draft, actions.send, actions.stop, actions.option, typing, images = view.images, catalog = view.catalog, start = view.assistant?.start, onStarted = { view.assistant?.started?.invoke() }, appCommands = view.appCommands, limits = view.limits, onUsage = actions.usage,
                light = if (!view.running || view.assistant != null) null else if (view.prompts.isEmpty()) PlanetState.Run else PlanetState.Wait)
        }
        Approval(view.prompts) { typing.requestFocus() }
    }
}

@Composable
private fun Top(title: String?, actions: TaskActions) = Row(Modifier.fillMaxWidth().padding(horizontal = space4), verticalAlignment = Alignment.CenterVertically) {
    OmpIconButton(Icons.AutoMirrored.Outlined.ArrowBack, t("common.back"), actions.back)
    Text(
        title ?: t("conversation.new"), Modifier.weight(1f).semantics { heading() },
        style = Type.bodyStrong, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
    OmpIconButton(Icons.Outlined.FolderOpen, t("conversation.files"), actions.files)
    actions.delete?.let { delete ->
        var asking by remember { mutableStateOf(false) }
        OmpIconButton(Icons.Outlined.DeleteOutline, t("session.delete"), { asking = true })
        if (asking) DeleteSession(title, { asking = false }, delete)
    }
}

@Composable
internal fun DeleteSession(title: String?, onDismiss: () -> Unit, onDelete: () -> Unit) = PickSheet(t("session.delete_title"), onDismiss) {
    item {
        Column(Modifier.padding(horizontal = space12), Arrangement.spacedBy(space8)) {
            if (title != null) Text(title, style = Type.bodyStrong, color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(t("session.delete_why"), style = Type.body, color = colors.ink2)
            OmpButton(t("session.delete"), { onDismiss(); onDelete() }, icon = Icons.Outlined.DeleteOutline)
            OmpButton(t("ai.cancel"), onDismiss, kind = ButtonKind.Text)
        }
    }
}

@Composable
private fun Talk(view: TaskView, actions: TaskActions, modifier: Modifier) {
    val transcript = view.transcript
    val lines by remember(transcript) { derivedStateOf { lines(transcript.entries).asReversed() } }
    val list = remember(transcript) { LazyListState() }
    val animate = remember { ValueAnimator.areAnimatorsEnabled() }
    // Whether the end stays in view. Only the user's own scrolling ends it; reaching the end or sending something starts it again.
    var following by remember(transcript) { mutableStateOf(true) }
    val near = with(LocalDensity.current) { space24.roundToPx() }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collect { if (!it) following = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset <= near }
    }
    LaunchedEffect(list) {
        while (true) {
            snapshotFlow { following && !list.isScrollInProgress && list.canScrollBackward }.first { it }
            list.requestScrollToItem(0)
            withFrameNanos {}
        }
    }
    LaunchedEffect(lines.firstOrNull { it.entries.first() is Entry.User }?.start) { following = true }
    // Where the first thing not seen yet stands; it stays there while the page is open.
    var newFrom by remember(transcript) { mutableStateOf<Int?>(null) }
    LaunchedEffect(transcript, transcript.live, view.unread, view.newsSince) {
        if (!transcript.live || view.find != null) return@LaunchedEffect
        val at = firstUnread(lines, view.unread, view.newsSince) ?: return@LaunchedEffect
        newFrom = lines[at].start
        snapshotFlow { list.layoutInfo.totalItemsCount > at }.first { it }
        following = false
        list.scrollToItem(at)
        withFrameNanos {}
        val info = list.layoutInfo
        // Its beginning goes to the top, unless all that is new fits below.
        info.visibleItemsInfo.firstOrNull { it.index == at }?.let { list.scrollToItem(at, it.size - info.viewportSize.height + near * 2) }
        following = !list.canScrollBackward
    }
    val find = view.find
    val listTop = remember { floatArrayOf(0f) }
    if (find != null) {
        LaunchedEffect(find, transcript.live, lines.size) {
            if (!transcript.live) return@LaunchedEffect
            val all = lines
            val found = withContext(Dispatchers.Default) {
                all.filter { line -> when (val entry = line.entries.first()) { is Entry.User -> find.words.inTalk(entry.text); is Entry.Agent -> find.words.inTalk(plainText(entry.text)); else -> false } }.map { it.start }
            }
            // The one being looked at stays so when more is said.
            val shown = find.line
            find.found = found
            find.at = found.indexOf(shown).coerceAtLeast(0)
        }
        LaunchedEffect(find, find.line) {
            val at = lines.indexOfFirst { it.start == (find.line ?: return@LaunchedEffect) }
            if (at < 0) return@LaunchedEffect
            snapshotFlow { list.layoutInfo.totalItemsCount > at }.first { it }
            following = false
            list.scrollToItem(at)
            // Its texts say where they are once they are laid out.
            withFrameNanos {}
            withFrameNanos {}
            find.reach(list, listTop[0])
        }
    }
    CompositionLocalProvider(LocalFind provides find) { Box(modifier.fillMaxWidth()) {
        if (lines.isEmpty() && view.draft != null && view.assistant != null) Text(
            t("omp.welcome"), Modifier.align(Alignment.Center).padding(horizontal = space32), style = Type.body, color = colors.ink3, textAlign = TextAlign.Center,
        )
        if (lines.isEmpty() && view.draft == null) Text(t("conversation.preparing"), Modifier.align(Alignment.Center), style = Type.body, color = colors.ink3)
        LazyColumn(
            Modifier.fillMaxSize().onGloballyPositioned { listTop[0] = it.positionInRoot().y }.fadingEdges(), list, reverseLayout = true, contentPadding = PaddingValues(start = space16, end = space16, top = space12, bottom = space24),
            verticalArrangement = Arrangement.spacedBy(space12, Alignment.Bottom),
        ) {
            // How many of the newest rows belong to the turn being worked on.
            val turn = if (!view.running || view.assistant != null) 0 else lines.indexOfFirst { it.entries.first() is Entry.User }.let { if (it < 0) lines.size else it }
            itemsIndexed(lines, key = { _, it -> it.start }) { i, line ->
                val height = remember { intArrayOf(0) }
                // The list holds its place from the bottom, so a growing reply would push away what is being read further up.
                val hold = if (i > 0) Modifier else Modifier.onGloballyPositioned {
                    val grown = it.size.height - height[0]
                    if (height[0] > 0 && grown != 0 && (!following || list.isScrollInProgress) && list.firstVisibleItemIndex == 0) list.dispatchRawDelta(grown.toFloat())
                    height[0] = it.size.height
                }
                // The heading of the first steps stands over the line.
                val heads = i == turn - 1 && line.entries.first().let { it is Entry.Tool || it is Entry.Thought }
                val rail = if (i < turn) Modifier.rail(if (heads) STEPS_HEADING else if (i == turn - 1) 0.dp else -space12, head = i == 0, waits = view.prompts.isNotEmpty(), failed = i == 0 && (line.entries.last() as? Entry.Tool)?.status == "failed") else Modifier
                CompositionLocalProvider(LocalFindHere provides (find != null && line.start == find.line)) { Column(hold.fillMaxWidth().then(rail)) {
                if (line.start == newFrom) NewFrom()
                when (val entry = line.entries.first()) {
                    is Entry.User -> Column(verticalArrangement = Arrangement.spacedBy(space12)) {
                        if (view.assistant != null) WhenSaid(entry, lines, i)
                        Mine(entry)
                    }
                    is Entry.Agent -> {
                        if (view.assistant != null) Bubble { SelectionContainer { Reply(entry.text, live = i == 0 && view.running, animate) } }
                        else SelectionContainer { Reply(entry.text, live = i == 0 && view.running, animate) }
                        // Under the end of a turn only, not between its steps.
                        if (if (i == 0) !view.running else lines[i - 1].entries.first() is Entry.User) ReplyActions(entry.text)
                    }
                    is Entry.Notice -> Remark(entry)
                    is Entry.Share -> ShareCard(entry, entry.link == view.sharedLink, actions.openShare, actions.endShare)
                is Entry.Compacted -> Text(
                    entry.before?.let { t("conversation.compacted_from", "before" to Format.tokens(it)) } ?: t("conversation.compacted"),
                    Modifier.fillMaxWidth(), style = Type.caption, color = colors.ink3, textAlign = TextAlign.Center,
                )
                    is Entry.Card -> NewsCard(entry.news, view.assistant)
                    else -> {
                        val card = view.assistant?.schedule(line.entries)
                        if (card != null) ScheduleCard(card, view.assistant) else Steps(line.entries, working = view.running && i <= 1, heads)
                    }
                } } }
            }
        }
        if (!following && list.canScrollBackward) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = space8).background(colors.raised, CircleShape)) {
            OmpIconButton(Icons.Outlined.ArrowDownward, t("conversation.scroll_down"), { following = true })
        }
    } }
}

/** The index in [lines], newest first, of the oldest line not seen: [unread] turns back, or the oldest news after [since]. */
internal fun firstUnread(lines: List<Line>, unread: Int, since: Long): Int? {
    var turns = 0
    var reply: Int? = null
    if (unread > 0) for (i in lines.indices) {
        if (lines[i].entries.first() !is Entry.User) reply = i else if (++turns == unread) break
    }
    val news = lines.indexOfLast { line -> (line.entries.first() as? Entry.Card)?.let { it.news.at.toEpochMilli() > since } == true }.takeIf { it >= 0 }
    return listOfNotNull(reply, news).maxOrNull()
}

@Composable
private fun NewFrom() = Row(Modifier.fillMaxWidth().padding(bottom = space12), Arrangement.spacedBy(space8), Alignment.CenterVertically) {
    HorizontalDivider(Modifier.weight(1f), color = colors.omp)
    Text(t("conversation.new_from"), style = Type.captionStrong, color = colors.omp)
    HorizontalDivider(Modifier.weight(1f), color = colors.omp)
}

@Composable
private fun ReplyActions(text: String) = Row {
    val context = LocalContext.current
    val share = t("conversation.share_reply")
    CompositionLocalProvider(LocalContentColor provides colors.ink3) {
        OmpIconButton(Icons.Outlined.ContentCopy, t("conversation.copy_reply"), { copy(context, text) })
        OmpIconButton(Icons.Outlined.Share, share, {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), share))
        })
    }
}

@Composable
private fun ShareCard(share: Entry.Share, live: Boolean, open: (String) -> Unit, end: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    val context = LocalContext.current
    Text(t(if (share.readOnly) "collab.title_view" else "collab.title"), Modifier.semantics { heading() }, style = Type.bodyStrong, color = colors.ink)
    Text(t(if (share.readOnly) "collab.warning_view" else "collab.warning"), style = Type.caption, color = colors.ink2)
    SelectionContainer { Text(share.link, style = Type.code, color = colors.ink2) }
    if (!live) return@Card
    val subject = t("collab.send")
    Row(Modifier.padding(top = space4), Arrangement.spacedBy(space8)) {
        OmpButton(
            subject,
            { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, share.link), subject)) },
            Modifier.weight(1f), ButtonKind.Quiet,
        )
        OmpButton(t("collab.open"), { open(share.link) }, Modifier.weight(1f))
    }
    OmpButton(t("collab.end"), end, Modifier.fillMaxWidth(), ButtonKind.Quiet)
}

@Composable
private fun Remark(entry: Entry.Notice) {
    var open by rememberSaveable { mutableStateOf(false) }
    Text(
        entry.text, Modifier.clickable(onClick = withHaptic { open = !open }), style = Type.caption, color = if (entry.error) colors.red else colors.ink3,
        maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
    )
}

/** Text thins out at both ends instead of being cut. */
private fun Modifier.fadingEdges() = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithCache {
    val top = space12.toPx() / size.height
    val bottom = 1 - space24.toPx() / size.height
    val mask = Brush.verticalGradient(0f to Color.Transparent, top to Color.Black, bottom to Color.Black, 1f to Color.Transparent)
    onDrawWithContent {
        drawContent()
        drawRect(mask, blendMode = BlendMode.DstIn)
    }
}

@Composable
private fun Mine(entry: Entry.User) = BoxWithConstraints(Modifier.fillMaxWidth(), Alignment.CenterEnd) {
    var open by rememberSaveable { mutableStateOf(false) }
    var long by remember { mutableStateOf(false) }
    Column(
        Modifier.widthIn(max = maxWidth * 0.85f).background(colors.raised, RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp))
            .clickable(enabled = long || open, onClick = withHaptic { open = !open }).padding(horizontal = space12, vertical = space8),
    ) {
        if (entry.text.isNotEmpty()) SelectionContainer {
            // What a search found may be further down than the lines shown.
            TalkText(
                remember(entry.text) { AnnotatedString(entry.text) }, style = Type.body, color = colors.ink,
                maxLines = if (open || LocalFind.current != null) Int.MAX_VALUE else MINE_LINES, overflow = TextOverflow.Ellipsis, onTextLayout = { long = it.hasVisualOverflow },
            )
        }
        if (entry.images > 0) Text(t("conversation.images", "count" to entry.images), style = Type.caption, color = colors.ink3)
    }
}

/**
 * Joins the rows of the turn being worked on with a line where their text would begin, and moves the text aside. Its
 * [head] beats once a second, or stands still while something [waits] for the user. The line is a gray track that fills
 * down to what was reached. It begins at [from], above the row to cover the gap to the one before. It is red while the
 * last step is one that [failed].
 */
@Composable
private fun Modifier.rail(from: Dp, head: Boolean, waits: Boolean, failed: Boolean): Modifier {
    val color = if (waits) colors.ompfill else if (failed) colors.red else colors.run
    val track = colors.ink3.copy(alpha = .4f)
    val beat = if (head && !waits) rememberTurn(1_000) else null
    val height = remember { mutableFloatStateOf(0f) }
    val filled = remember { Animatable(0f) }
    // A spring keeps its speed while a reply goes on growing.
    LaunchedEffect(head) { if (head) snapshotFlow { height.floatValue }.collectLatest { filled.animateTo(it, spring(stiffness = Spring.StiffnessVeryLow)) } }
    return onSizeChanged { height.floatValue = it.height.toFloat() }.drawBehind {
        val x = space4.toPx()
        val bottom = if (head) size.height - space4.toPx() else size.height
        val top = from.toPx()
        // Only the heading is there: the steps are folded.
        if (bottom <= top) return@drawBehind
        drawLine(track, Offset(x, top), Offset(x, bottom), 2.dp.toPx(), StrokeCap.Round)
        val end = if (head) filled.value.coerceIn(top, bottom) else bottom
        beat?.floatValue?.let { drawCircle(color.copy(alpha = .5f * (1 - it)), (4 + 4 * it).dp.toPx(), Offset(x, end)) }
        drawFilled(color, x, top, end, dot = head)
    }.padding(start = RAIL_INDENT)
}

private fun DrawScope.drawFilled(color: Color, x: Float, top: Float, end: Float, dot: Boolean) {
    val glow = 12.dp.toPx()
    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, color.copy(alpha = .12f), Color.Transparent), x - glow, x + glow), Offset(x - glow, top), Size(2 * glow, end - top))
    drawLine(color, Offset(x, top), Offset(x, end), 2.dp.toPx(), StrokeCap.Round)
    if (dot) drawCircle(color, 4.dp.toPx(), Offset(x, end))
}

private val RAIL_INDENT = space16
private val STEPS_HEADING = 32.dp

/** The step that says best what a run of them was for: what changed most, else what took longest. */
internal fun mainStep(tools: List<Entry.Tool>): Entry.Tool? = tools.filter { it.status != "failed" }.ifEmpty { tools }.maxWithOrNull(
    compareBy<Entry.Tool>({ tool -> tool.diffs.sumOf { diff -> changesOf(diff).let { it.added + it.removed } } }, { if (it.startedAt != null && it.endedAt != null) it.endedAt - it.startedAt else 0 }),
)

/** What the agent did, one line a step. Done, it folds to one line that says what it was. Where it [heads] the line, its own heading is not moved aside. */
@Composable
private fun Steps(entries: List<Entry>, working: Boolean, heads: Boolean) {
    val tools = entries.filterIsInstance<Entry.Tool>()
    var choice by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val open = choice ?: (tools.isNotEmpty() && working)
    val language = LocalLanguage.current
    val start = tools.mapNotNull { it.startedAt }.minOrNull()
    val end = tools.mapNotNull { it.endedAt }.maxOrNull()
    val failed = tools.count { it.status == "failed" }
    Column {
        Row(
            Modifier.offset(x = if (heads) -RAIL_INDENT else 0.dp).pressable({ choice = !open }, shape = RoundedCornerShape(8.dp), role = Role.Button).heightIn(min = STEPS_HEADING),
            Arrangement.spacedBy(space8), Alignment.CenterVertically,
        ) {
            val main = if (open) null else mainStep(tools)
            if (main != null) {
                val what = language.toolName(main)
                Text(
                    if (tools.size > 1) t("conversation.steps_summary", "what" to what, "count" to tools.size - 1) else what,
                    Modifier.weight(1f, fill = false), style = Type.caption, color = colors.ink2, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                )
                if (start != null && end != null) Text(Format.worked(end - start, language), style = Type.captionNumber, color = colors.ink3, softWrap = false)
                if (failed > 0) Text(t("conversation.steps_failed_some", "count" to failed), style = Type.caption, color = colors.red, softWrap = false)
            } else Text(
                when {
                    tools.isEmpty() -> t("conversation.thought")
                    start != null && end != null -> t("conversation.worked", "duration" to Format.worked(end - start, language))
                    else -> t("conversation.steps", "count" to tools.size)
                },
                style = Type.caption, color = colors.ink3,
            )
            Changes(tools.flatMap { it.diffs })
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(16.dp), tint = colors.ink3)
        }
        AnimatedVisibility(open, enter = expandVertically(tween(200)) + fadeIn(tween(200)), exit = shrinkVertically(tween(200)) + fadeOut(tween(150))) {
            Column {
                if (tools.isEmpty()) entries.forEach { if (it is Entry.Thought) Text(it.text.trim(), style = Type.caption, color = colors.ink3) }
                else tools.forEach { Step(it) }
            }
        }
    }
}

/** "+12 -3", or nothing when no line changed. */
@Composable
private fun Changes(diffs: List<Diff>) {
    if (diffs.isEmpty()) return
    var added = 0
    var removed = 0
    for (diff in diffs) changesOf(diff).let {
        added += it.added
        removed += it.removed
    }
    Text(
        buildAnnotatedString {
            if (added > 0) withStyle(SpanStyle(colors.add)) { append("+" + Format.count(added)) }
            if (added > 0 && removed > 0) append(" ")
            if (removed > 0) withStyle(SpanStyle(colors.red)) { append("-" + Format.count(removed)) }
        },
        style = Type.captionNumber, softWrap = false,
    )
}

private fun icon(kind: String) = when (kind) {
    "execute" -> Icons.Outlined.Terminal
    "edit" -> Icons.Outlined.Edit
    "delete" -> Icons.Outlined.Delete
    "read" -> Icons.Outlined.Description
    "search" -> Icons.Outlined.Search
    "fetch" -> Icons.Outlined.Language
    else -> Icons.Outlined.Build
}

@Composable
private fun Step(tool: Entry.Tool) {
    var open by rememberSaveable(tool.id) { mutableStateOf(false) }
    val failed = tool.status == "failed"
    val said = if (failed) t("conversation.failed") else null
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().pressable({ open = !open }, shape = RoundedCornerShape(8.dp), role = Role.Button)
                .semantics(mergeDescendants = true) { if (said != null) stateDescription = said }
                .heightIn(min = 32.dp).padding(vertical = space4),
            Arrangement.spacedBy(space8), Alignment.CenterVertically,
        ) {
            val dot = if (failed) colors.red else if (tool.running) colors.run else null
            val behind = colors.pane
            Icon(
                icon(tool.kind), null,
                Modifier.size(16.dp).drawWithContent {
                    drawContent()
                    if (dot != null) {
                        val at = Offset(size.width - 1.dp.toPx(), size.height - 1.dp.toPx())
                        drawCircle(behind, 4.5.dp.toPx(), at)
                        drawCircle(dot, 3.dp.toPx(), at)
                    }
                },
                tint = colors.ink3,
            )
            if (tool.diffs.isNotEmpty()) {
                Changes(tool.diffs)
                Text(tool.diffs.map { it.path }.distinct().joinToString(), Modifier.weight(1f), style = Type.code, color = colors.ink2, maxLines = if (open) 4 else 1, overflow = TextOverflow.StartEllipsis)
            } else Text(
                LocalLanguage.current.toolName(tool), Modifier.weight(1f), style = Type.caption, color = colors.ink2,
                maxLines = if (open) 4 else 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (open) SelectionContainer {
            val red = colors.red
            // Under the middle of the icon.
            val beside = if (failed) Modifier.drawBehind { drawFilled(red, space8.toPx(), 0f, size.height - 4.dp.toPx(), dot = true) } else Modifier
            Column(Modifier.padding(bottom = space8).then(beside).padding(start = space24), Arrangement.spacedBy(space8)) {
                // The agent's own words above hide what it really ran.
                val ran = tool.title.takeIf { it != tool.intent } ?: tool.name.orEmpty()
                if (tool.intent != null && ran.isNotBlank() && !ran.startsWith(PHONE_TOOL)) Text(ran, style = Type.code, color = colors.ink2)
                tool.diffs.forEach { DiffView(it) }
                if (tool.output.isNotEmpty()) Code(tool.output, Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()))
                else if (tool.diffs.isEmpty() && !tool.running) Text(t("conversation.no_output"), style = Type.caption, color = colors.ink3)
            }
        }
    }
}

@Composable
private fun DiffView(diff: Diff) = Column(Modifier.fillMaxWidth().background(colors.card, RoundedCornerShape(8.dp)).padding(horizontal = space12, vertical = space8)) {
    Text(diff.path, style = Type.code, color = colors.ink3, maxLines = 1, overflow = TextOverflow.StartEllipsis)
    Column(Modifier.sideScroll()) {
        changesOf(diff).lines.forEach { (sign, line) ->
            Text("$sign $line", style = Type.code, softWrap = false, color = if (sign == '+') colors.add else colors.red)
        }
    }
}

/** [lines] are only the first of those that [added] and [removed] count. */
internal data class Changed(val lines: List<Pair<Char, String>>, val added: Int, val removed: Int)

private const val DIFF_LINES = 200
/** Rows leave the list and come back, and a long file takes a while to compare. Only composition uses it. */
private val compared = WeakHashMap<Diff, Changed>()

private fun changesOf(diff: Diff) = compared.getOrPut(diff) { changesIn(diff) }

/** A diff that was cut down brings its own counts: its text no longer has all the lines. */
internal fun changesIn(diff: Diff): Changed {
    val shown = changedLines(diff.old.orEmpty(), diff.new)
    return diff.counts?.let { (added, removed) -> Changed(shown.lines, added, removed) } ?: shown
}

/** The differing middle of two texts, after their common first and last lines. */
internal fun changedLines(old: String, new: String): Changed {
    val before = if (old.isEmpty()) emptyList() else old.lines()
    val after = if (new.isEmpty()) emptyList() else new.lines()
    val shorter = minOf(before.size, after.size)
    var head = 0
    while (head < shorter && before[head] == after[head]) head++
    var tail = 0
    while (tail < shorter - head && before[before.size - 1 - tail] == after[after.size - 1 - tail]) tail++
    val removed = before.size - tail - head
    val added = after.size - tail - head
    val gone = minOf(removed, DIFF_LINES)
    val came = minOf(added, DIFF_LINES - gone)
    val lines = ArrayList<Pair<Char, String>>(gone + came)
    for (i in head until head + gone) lines += '-' to before[i]
    for (i in head until head + came) lines += '+' to after[i]
    return Changed(lines, added, removed)
}

/** What is happening now, with work that runs side by side drawn as branches. */
@Composable
private fun Live(view: TaskView) {
    val transcript = view.transcript
    val tools = transcript.entries.takeLastWhile { it !is Entry.User }.filterIsInstance<Entry.Tool>().filter { it.running }
    // The planet is the assistant's own; elsewhere light runs along the composer's edge.
    val planet = view.assistant != null
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = space4, bottom = space4)) {
        Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
            if (planet) MiniPlanet(if (view.prompts.isEmpty()) PlanetState.Run else PlanetState.Wait, colors.isLight)
            Text(
                transcript.chore?.let { t(it.key, *it.args.toTypedArray()) } ?: tools.singleOrNull()?.let(LocalLanguage.current::toolName) ?: t("hub.activity.thinking").takeIf { tools.isEmpty() } ?: t("conversation.steps_now", "count" to tools.size),
                Modifier.weight(1f).padding(start = if (planet) space8 else 0.dp, end = space8), style = Type.caption, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(elapsed(view.startedAt), style = Type.captionNumber, color = colors.ink3, softWrap = false)
        }
        // Subagents have cards of their own below.
        if (tools.size > 1 && transcript.agents.isEmpty()) {
            val shown = tools.take(BRANCHES)
            shown.forEachIndexed { i, tool ->
                val rest = tools.size - shown.size
                Branch(
                    if (i == shown.lastIndex && rest > 0) t("conversation.more_agents", "count" to rest + 1) else LocalLanguage.current.toolName(tool),
                    agent = tool.called.startsWith("task", ignoreCase = true) && !(i == shown.lastIndex && rest > 0), last = i == shown.lastIndex,
                    // Down from the middle of the planet, or from the first letter.
                    from = if (planet) 14.dp else 4.dp,
                )
            }
        }
    }
}

@Composable
private fun Branch(text: String, agent: Boolean, last: Boolean, from: Dp) {
    val line = colors.ink3
    Row(
        Modifier.fillMaxWidth().drawBehind {
            val x = from.toPx()
            val turn = 13.dp.toPx()
            drawLine(line, Offset(x, 0f), Offset(x, if (last) turn else size.height), 1.dp.toPx())
            drawLine(line, Offset(x, turn), Offset(x + 14.dp.toPx(), turn), 1.dp.toPx())
        }.padding(start = from + 22.dp, top = space4),
        Arrangement.spacedBy(space8),
    ) {
        if (agent) Text("Agent", style = Type.captionStrong, color = colors.ink3)
        Text(text, style = Type.caption, color = colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Offered beside the folder once a second engine is installed. */
internal class EngineChoice(val current: String, val choose: (String) -> Unit)

private val ENGINES = listOf("omp" to "omp", "agy" to "agy · Antigravity")

/** The one place to write to omp: the hub and every conversation use it. With [projects], the folder is chosen above it. */
@Composable
internal fun Composer(
    transcript: Transcript, running: Boolean, draft: String, hint: String, onDraft: (String) -> Unit, onSend: (String, List<Attachment>) -> Unit,
    onStop: () -> Unit, onOption: (ConfigOption, String) -> Unit, typing: FocusRequester = remember { FocusRequester() }, projects: Projects? = null,
    images: SnapshotStateList<Attachment> = remember { mutableStateListOf() }, catalog: Map<String, ModelInfo> = emptyMap(), engines: EngineChoice? = null,
    /** [Quick.TYPE] opens the keyboard, [Quick.SPEAK] listens. */
    start: String? = null, onStarted: () -> Unit = {}, appCommands: Boolean = false, limits: (suspend () -> Limits)? = null, onUsage: () -> Unit = {},
    /** Set while a session works: light on the line of its fill. */
    light: PlanetState? = null,
) {
    val context = LocalContext.current
    val listen = rememberSpeech { heard -> onDraft(listOf(draft.trimEnd(), heard).filter(String::isNotEmpty).joinToString(" ")) }
    LaunchedEffect(start) {
        if (start == null) return@LaunchedEffect
        onStarted()
        if (start == Quick.SPEAK && listen != null) listen() else typing.requestFocus()
    }
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var explaining by remember { mutableStateOf(false) }
    var choosingProject by remember { mutableStateOf(false) }
    var choosingEngine by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MOST_IMAGES)) { uris ->
        scope.launch {
            var failed = 0
            for (uri in uris.take(MOST_IMAGES - images.size)) try {
                images += readImage(context, uri)
            } catch (_: IOException) {
                failed++ // Broken, of a kind this Android does not know, or still in the cloud without a network.
            } catch (_: SecurityException) {
                failed++
            }
            if (failed > 0) Toast.makeText(context, say("conversation.images_failed", "count" to failed), Toast.LENGTH_LONG).show()
        }
    }
    val hidesKeyboard by (context.applicationContext as App).settings.hideKeyboard.collectAsState()
    val focus = LocalFocusManager.current
    fun pickImage() = photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    if (draft.startsWith("/") && ' ' !in draft && '\n' !in draft) Commands(if (appCommands) withAppCommands(transcript.commands) else transcript.commands, draft.drop(1)) { onDraft("/$it ") }
    Column(Modifier.padding(start = space12, end = space12, top = space4, bottom = space12)) {
        // A session that has not begun holds only omp's own instructions.
        if (projects != null) ProjectChip(projects) { choosingProject = true }
        else Gauge(transcript.usage, transcript.compaction, transcript.compactions, light) { explaining = true }
        Column(Modifier.fillMaxWidth().background(colors.raised, RoundedCornerShape(24.dp))) {
            Attachments(images) { images -= it }
            BasicTextField(
                draft, onDraft, Modifier.fillMaxWidth().focusRequester(typing),
                textStyle = Type.body.copy(color = colors.ink), cursorBrush = SolidColor(colors.ink), maxLines = 6,
                decorationBox = { field ->
                    // Inside the field, so that a tap beside the text counts too.
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = space16, end = space16, top = space16, bottom = space8)) {
                        if (draft.isEmpty()) Text(hint, style = Type.body, color = colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        field()
                    }
                },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OmpIconButton(Icons.Outlined.Add, t(if (engines == null) "conversation.attach" else "composer.add"), { if (engines == null) pickImage() else adding = true })
                val model = transcript.options.firstOrNull { it.category == "model" }
                val thinking = transcript.options.firstOrNull { it.category == "thought_level" }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f, fill = false).pressable({ choosing = true }, enabled = transcript.options.isNotEmpty(), shape = RoundedCornerShape(8.dp), role = Role.Button).heightIn(min = 48.dp),
                        Arrangement.spacedBy(space4), Alignment.CenterVertically,
                    ) {
                        if (model != null) Text(shortModel(model.currentName), Modifier.weight(1f, fill = false), style = Type.captionStrong, color = colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (transcript.options.isNotEmpty()) Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp), tint = colors.ink3)
                    }
                    if (thinking != null) EffortButton(thinking.current, thinking.choices.map { it.value }, { onOption(thinking, it) }) { choosing = true }
                }
                transcript.usage?.cost?.takeIf { it > 0 }?.let {
                    Box(
                        Modifier.pressable({ explaining = true }, shape = RoundedCornerShape(8.dp), role = Role.Button).heightIn(min = 48.dp).widthIn(min = 48.dp).padding(horizontal = space4),
                        Alignment.Center,
                    ) { Text(Format.cost(it), style = Type.captionNumber, color = colors.ink2, softWrap = false) }
                }
                val ready = draft.isNotBlank() || images.isNotEmpty()
                if (!ready && !running && listen != null) OmpIconButton(Icons.Outlined.Mic, t("composer.speak"), listen)
                val stops = running && !ready
                CompositionLocalProvider(LocalTap provides if (stops) Tap.Stop else Tap.Send) {
                    if (stops) OmpIconButton(Icons.Filled.Stop, t("common.stop"), onStop, solid = true)
                    else OmpIconButton(Icons.Outlined.ArrowUpward, t("common.send"), {
                        // The draft is cleared first: a refused message puts itself back.
                        val sent = images.toList()
                        onDraft("")
                        images.clear()
                        if (hidesKeyboard) focus.clearFocus()
                        onSend(draft.trim(), sent)
                    }, solid = ready, enabled = ready)
                }
            }
        }
    }
    transcript.usage?.takeIf { explaining }?.let { usage ->
        val compact = "compact".takeIf { name -> !running && transcript.commands.any { it.name == name } }
        val provider = transcript.options.firstOrNull { it.category == "model" }?.current?.substringBefore('/')
        UsageSheet(usage, transcript.compaction, transcript.compactions, compact?.let { { onSend("/$it", emptyList()) } }, limits, provider, onUsage) { explaining = false }
    }
    if (adding && engines != null) PickSheet(t("composer.add"), { adding = false }) {
        item { Choose(t("composer.engine"), engines.current, null, false) { adding = false; choosingEngine = true } }
        item { Choose(t("conversation.attach"), null, null, false) { adding = false; pickImage() } }
    }
    if (choosingProject && projects != null) ProjectSheet(projects) { choosingProject = false }
    if (choosingEngine && engines != null) PickSheet(t("composer.engine"), { choosingEngine = false }) {
        items(ENGINES) { (id, name) -> Choose(name, null, null, id == engines.current) { engines.choose(id); choosingEngine = false } }
    }
    if (choosing) OptionSheet(transcript.options, catalog, begun = transcript.entries.any { it is Entry.Agent }, { choosing = false }, onOption)
}

/** Asks the phone's own speech recogniser, which needs no permission of this app. Null when there is none. What was heard is only a draft. */
@Composable
private fun rememberSpeech(onHeard: (String) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val locale = LocalLanguage.current.locale
    val heard by rememberUpdatedState(onHeard)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()?.ifEmpty { null }?.let { heard(it) }
    }
    val intent = remember(locale) {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
    }
    val present = remember(intent) { intent.resolveActivity(context.packageManager) != null }
    return if (present) ({ launcher.launch(intent) }) else null
}

/** omp's own words in every language: people know these from the models themselves. */
internal fun effort(id: String, name: String): String = id.ifBlank { name }

private const val RUN_MS = 1_800L

/** The colour of what is filled, null while there is nothing to mind. */
@Composable
private fun Usage.alarm(): Color? = when (fill) {
    Fill.Fine -> null
    Fill.Much -> colors.fire
    Fill.Full -> colors.red
}

/**
 * Along the line of the fill and as thick as it: bright over what is filled, as omp does in Tern, and much fainter past
 * [filled], as a new conversation has next to nothing filled.
 */
private fun DrawScope.light(color: Color, run: FloatState?, filled: Float, y: Float) {
    if (run == null) {
        // Standing still, it only colours a line that has no fill of its own.
        if (filled == 0f) drawLine(color.copy(alpha = .5f), Offset(0f, y), Offset(size.width, y), 2.dp.toPx(), StrokeCap.Round)
        return
    }
    val long = size.width * .4f
    val end = (size.width + long) * run.floatValue
    fun part(color: Color, from: Float, to: Float) {
        val start = maxOf(from, end - long)
        val stop = minOf(to, end)
        if (start >= stop) return
        // Brightest near its head, with a long tail.
        val brush = Brush.horizontalGradient(0f to color.copy(alpha = 0f), .8f to color, 1f to color.copy(alpha = 0f), startX = end - long, endX = end)
        drawLine(brush, Offset(start, y), Offset(stop, y), 2.dp.toPx())
    }
    part(color.copy(alpha = .75f), 0f, filled)
    part(color.copy(alpha = .3f), filled, size.width)
}

/**
 * The conversation's fill, drawn on the composer's upper edge as omp does. The two marks are where omp starts to
 * prepare a summary and where it replaces the older part with it. A tap explains them.
 */
@Composable
private fun Gauge(usage: Usage?, compaction: Compaction?, compactions: Int, light: PlanetState?, onOpen: () -> Unit) {
    // Stands still while something waits for the user.
    val run = if (light == PlanetState.Run) rememberTurn(RUN_MS) else null
    val shine = if (light == PlanetState.Wait) colors.ompfill else colors.ink
    val percent = usage?.let { Format.percent(it.used, it.size) } ?: return Spacer(
        // The first answer has no fill to show yet.
        Modifier.fillMaxWidth().padding(horizontal = space24).height(space4).drawBehind { if (light != null) light(shine, run, 0f, size.height - 1.dp.toPx()) },
    )
    // omp makes room by itself, so a high fill is a problem only when it does not.
    val full = compaction == null && percent >= 90
    // Held back a little, so that the light stands out and the line does not change as work begins.
    val alarm = usage.alarm()
    val ink = if (light == PlanetState.Wait) shine else alarm ?: colors.ink.copy(alpha = .6f)
    val said = if (light == PlanetState.Wait) colors.omp else alarm ?: colors.ink2
    val track = colors.line
    val mark = colors.ink3
    val size = Format.tokens(usage.size)
    val label = t("conversation.usage", "percent" to percent, "size" to size)
    val icon = rememberVectorPainter(Icons.Outlined.Compress)
    val at = compaction?.let { it.at.toFloat() / usage.size }?.takeIf { it in 0f..1f }
    val prepares = compaction?.let { it.prepares.toFloat() / usage.size }
    if (full) Text(t("conversation.context_full"), Modifier.padding(horizontal = space8, vertical = space4), style = Type.caption, color = colors.red)
    Box(
        Modifier.fillMaxWidth().padding(horizontal = space24).pressable(onOpen, shape = RoundedCornerShape(8.dp), role = Role.Button)
            .clearAndSetSemantics { contentDescription = label; onClick { onOpen(); true } }.drawBehind {
                val y = this.size.height - 1.dp.toPx()
                val width = this.size.width
                drawLine(track, Offset(0f, y), Offset(width, y), 2.dp.toPx(), StrokeCap.Round)
                if (percent > 0) drawLine(ink, Offset(0f, y), Offset(width * percent / 100, y), 2.dp.toPx(), StrokeCap.Round)
                if (light != null) light(shine, run, width * percent / 100, y)
                if (at != null) {
                    val tick = 5.dp.toPx()
                    if (prepares != null) drawLine(mark, Offset(width * prepares, y - tick), Offset(width * prepares, y), 1.5.dp.toPx())
                    drawLine(mark, Offset(width * at, y - tick), Offset(width * at, y), 1.5.dp.toPx())
                    // The fill's own number wins the place when the two meet.
                    if (abs(at * 100 - percent) > 12) translate(width * at - 6.dp.toPx(), y - tick - 13.dp.toPx()) { with(icon) { draw(Size(12.dp.toPx(), 12.dp.toPx()), colorFilter = ColorFilter.tint(mark)) } }
                }
            },
    ) {
        Text(
            "$percent%", Modifier.padding(bottom = 2.dp).layout { measurable, constraints ->
                val text = measurable.measure(constraints.copy(minWidth = 0))
                layout(constraints.maxWidth, text.height) { text.place((constraints.maxWidth * percent / 100 - text.width).coerceAtLeast(0), 0) }
            },
            style = Type.captionNumber, color = said, softWrap = false,
        )
        if (percent <= 80) Text(if (compactions > 0) "$size ×$compactions" else size, Modifier.align(Alignment.CenterEnd), style = Type.captionNumber, color = colors.ink3, softWrap = false)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UsageSheet(
    usage: Usage, compaction: Compaction?, compactions: Int, onCompact: (() -> Unit)?, limits: (suspend () -> Limits)?, provider: String?, onUsage: () -> Unit, onDismiss: () -> Unit,
) = ModalBottomSheet(
    onDismiss, sheetState = feltSheetState(skipPartiallyExpanded = false), containerColor = colors.card, scrimColor = colors.scrim, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = space16), Arrangement.spacedBy(space12)) {
        Text(t("conversation.usage_title"), Modifier.semantics { heading() }, style = Type.heading, color = colors.ink)
        val percent = Format.percent(usage.used, usage.size)
        Row(horizontalArrangement = Arrangement.spacedBy(space12)) {
            Text(t("conversation.usage_line", "used" to Format.tokens(usage.used), "size" to Format.tokens(usage.size)), Modifier.weight(1f), style = Type.body, color = colors.ink)
            if (percent != null) Text("$percent%", style = Type.body, color = colors.ink2)
        }
        if (percent != null) ShareBar(
            usage.used.toFloat() / usage.size, usage.alarm() ?: colors.ink,
            marks = listOfNotNull(compaction?.prepares, compaction?.at).map { it.toFloat() / usage.size },
        )
        Text(
            if (compaction == null) t("conversation.compaction_off")
            else t("conversation.compaction_why", "at" to Format.tokens(compaction.at), "prepares" to Format.tokens(compaction.prepares)),
            style = Type.body, color = colors.ink2,
        )
        if (compactions > 0) Text(t("conversation.compactions", "count" to compactions), style = Type.body, color = colors.ink2)
        usage.cost?.takeIf { it > 0 }?.let {
            Text(t("conversation.cost", "cost" to Format.cost(it)), style = Type.body, color = colors.ink)
            Text(t("conversation.cost_note"), style = Type.caption, color = colors.ink3)
        }
        if (limits != null) {
            HorizontalDivider(color = colors.line)
            var again by remember { mutableIntStateOf(0) }
            val left by produceState<Limits?>(null, again) {
                value = null
                value = limits()
            }
            LimitList(left, provider) { again++ }
            OmpButton(t("usage.all"), { onDismiss(); onUsage() }, kind = ButtonKind.Quiet)
        }
        if (onCompact != null) OmpButton(t("conversation.compact_now"), { onCompact(); onDismiss() }, kind = ButtonKind.Quiet)
    }
}

/** omp's list with the app's own commands, and in the app's words those its extension added. */
@Composable
private fun withAppCommands(listed: List<Command>): List<Command> {
    val names = listed.mapTo(HashSet()) { it.name }
    val own = AppCommand.entries.map { it.names.first() }.filterNot(names::contains).map { Command(it, t("command.$it"), null) }
    return listed.map { if (it.name in EXTENSION_COMMANDS) it.copy(description = t("command.${it.name}")) else it } + own
}

private val EXTENSION_COMMANDS = setOf("btw", "review", "green")

@Composable
private fun Commands(commands: List<Command>, typed: String, onPick: (String) -> Unit) {
    val language = LocalLanguage.current
    val described = remember(commands, language) { commands.map { it to language.commandText(it.description) } }
    val shown = remember(described, typed) {
        described.filter { (command, text) -> command.name.contains(typed, true) || text.contains(typed, true) || command.description.contains(typed, true) }
            .sortedBy { (command, _) -> !command.name.startsWith(typed, ignoreCase = true) }
    }
    LazyColumn(Modifier.padding(horizontal = space12).heightIn(max = 320.dp).background(colors.card, RoundedCornerShape(16.dp))) {
        if (shown.isEmpty()) item { Text(t("conversation.no_command"), Modifier.padding(space12), style = Type.caption, color = colors.ink3) }
        items(shown, key = { it.first.name }) { (command, text) ->
            Column(Modifier.fillMaxWidth().pressable({ onPick(command.name) }, shape = RoundedCornerShape(12.dp), role = Role.Button).padding(horizontal = space12, vertical = space8)) {
                Text("/" + command.name, style = Type.code, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (text.isNotBlank()) Text(text, style = Type.caption, color = colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun OptionSheet(options: List<ConfigOption>, catalog: Map<String, ModelInfo>, /** There is a conversation the provider may have cached. */ begun: Boolean, onDismiss: () -> Unit, onPick: (ConfigOption, String) -> Unit) {
    val model = options.firstOrNull { it.category == "model" }
    val thinking = options.firstOrNull { it.category == "thought_level" }
    val others = options.filter { it !== model && it !== thinking && it.choices.size > 1 }
    ModelPicker(
        t("option.model"), model?.choices.orEmpty(), catalog, model?.current, thinking?.current, thinking?.choices?.map { it.value }.orEmpty(),
        { if (model != null && it != null) onPick(model, it) }, { if (thinking != null) onPick(thinking, it) }, onDismiss,
        note = if (begun) t("models.cache_note") else null,
    ) {
        Column {
            for (option in others) {
                Text(optionName(option), Modifier.padding(start = space12, top = space16, bottom = space4), style = Type.captionStrong, color = colors.ink3)
                for (choice in option.choices) Choose(choice.name, choice.description, null, choice.value == option.current) { onPick(option, choice.value) }
            }
        }
    }
}

@Composable
private fun optionName(option: ConfigOption): String = "option.${option.category}".let { key -> t(key).takeIf { it != key } ?: option.name }

/** A list to choose from, in a sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickSheet(title: String, onDismiss: () -> Unit, rows: LazyListScope.() -> Unit) = ModalBottomSheet(
    onDismiss, sheetState = feltSheetState(skipPartiallyExpanded = false), containerColor = colors.card, scrimColor = colors.scrim, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
) {
    Text(title, Modifier.padding(horizontal = 20.dp).semantics { heading() }, style = Type.heading, color = colors.ink)
    LazyColumn(Modifier.padding(horizontal = space8, vertical = space8), content = rows)
}

internal const val SEARCH_FROM = 10

/** Keyed: without one, a row above that goes away while typing makes this a new field, and the keyboard closes. */
internal fun LazyListScope.searchRow(query: String, onQuery: (String) -> Unit) = item(key = "/search") {
    CompositionLocalProvider(LocalOnCard provides true) {
        SearchField(query, onQuery, t("conversation.search"), Modifier.padding(horizontal = space8, vertical = space8))
    }
}

internal fun List<Choice>.matching(query: String): List<Choice> {
    val typed = query.trim()
    return if (typed.isEmpty()) this else filter { it.name.contains(typed, true) || it.value.contains(typed, true) }
}

@Composable
internal fun Choose(name: String, detail: String?, value: String?, picked: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().pressable(onClick, shape = RoundedCornerShape(12.dp), role = Role.Button).heightIn(min = 48.dp).padding(horizontal = space12, vertical = space8),
    Arrangement.spacedBy(space12), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(name, style = Type.body, color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!detail.isNullOrBlank()) Text(detail, style = Type.caption, color = colors.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (value != null) Text(value, Modifier.widthIn(max = 180.dp), style = Type.caption, color = colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (picked) Icon(Icons.Outlined.Check, null, Modifier.size(22.dp), tint = colors.ink)
}

/** The request on top of everything. Neither the scrim nor a swipe closes it, so it cannot be passed over by accident. */
@Composable
private fun Approval(prompts: List<Prompt<*>>, onRedirect: () -> Unit) {
    val current = prompts.firstOrNull()
    // Kept while the sheet slides out.
    var shown by remember { mutableStateOf(current) }
    if (current != null) shown = current
    val focus = LocalFocusManager.current
    LaunchedEffect(current != null) { if (current != null) focus.clearFocus() }
    AnimatedVisibility(current != null, enter = fadeIn(tween(300)), exit = fadeOut(tween(200))) {
        Box(Modifier.fillMaxSize().background(colors.scrim).pointerInput(Unit) { detectTapGestures {} })
    }
    Box(Modifier.fillMaxSize().imePadding(), Alignment.BottomCenter) {
        AnimatedVisibility(current != null, enter = slideInVertically(tween(300, easing = ENTER)) { it }, exit = slideOutVertically(tween(200)) { it }) {
            val prompt = shown ?: return@AnimatedVisibility
            Column(
                Modifier.fillMaxWidth().heightIn(max = LocalConfiguration.current.screenHeightDp.dp * 0.9f)
                    .background(colors.card, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).pointerInput(Unit) { detectTapGestures {} }
                    .navigationBarsPadding().padding(start = space16, end = space16, top = space16, bottom = space12),
                Arrangement.spacedBy(space8),
            ) {
                key(prompt) {
                    when (prompt) {
                        is PermissionPrompt -> Permission(prompt, prompts.size, onRedirect)
                        is FormPrompt -> CompositionLocalProvider(LocalOnCard provides true) { PromptForm(prompt) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Permission(prompt: PermissionPrompt, waiting: Int, onRedirect: () -> Unit) {
    val scroll = rememberScrollState()
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(300 + APPROVE_DELAY_MS); armed = true }
    val language = LocalLanguage.current
    // A sentence says what the command does; the command itself is there for those who want it.
    val question = remember(prompt, language) { prompt.command?.let { language.question(it, prompt.folder) } }
    var open by remember { mutableStateOf(question == null) }
    // Allowing needs the end of what is said, the sentence's or else the request's, to have been on screen.
    var read by remember { mutableStateOf(false) }
    val aboutScroll = rememberScrollState()
    val telling = if (question != null) aboutScroll else scroll
    // For some commands the title says it all, and then nothing is drawn that could be scrolled.
    val saysAll = question != null && question.about.isBlank()
    if (saysAll || telling.maxValue != Int.MAX_VALUE && !telling.canScrollForward) LaunchedEffect(Unit) { read = true }
    val line = with(LocalDensity.current) { Type.code.lineHeight.toPx() }
    val haptic = LocalView.current

    fun option(kind: String) = prompt.options.firstOrNull { it.kind == kind }
    fun choose(option: PermissionPrompt.Option?) {
        if (!armed) return
        haptic.feel(if (option?.kind?.startsWith("allow") == true) Tap.Allow else Tap.Stop)
        prompt.reply(option?.id)
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            question?.title ?: t(prompt.kind.title),
            Modifier.weight(1f).padding(horizontal = space4).semantics { heading() }, style = Type.heading, color = colors.ink,
        )
        if (waiting > 1) Text(t("approval.number", "index" to 1, "count" to waiting), Modifier.padding(horizontal = space4), style = Type.captionNumber, color = colors.ink3)
    }
    Original(if (question == null) original(prompt.kind.title) else question.english?.title, Modifier.padding(horizontal = space4))
    val about = question?.about ?: if (prompt.kind == PermissionPrompt.Kind.Delete) t("approval.delete_warning") else prompt.why
    if (!about.isNullOrBlank()) Text(
        about, Modifier.heightIn(max = 200.dp).verticalScroll(aboutScroll).padding(horizontal = space4), style = Type.body, color = colors.ink2,
    )
    Original(if (question == null && prompt.kind == PermissionPrompt.Kind.Delete) original("approval.delete_warning") else question?.english?.about, Modifier.padding(horizontal = space4))
    // The agent's own words may not match what it runs, so they are marked as its own.
    if (question != null && !prompt.why.isNullOrBlank()) Text(
        t("approval.agent_says", "why" to prompt.why), Modifier.padding(horizontal = space4), style = Type.caption, color = colors.ink3, maxLines = 3, overflow = TextOverflow.Ellipsis,
    )
    if (question != null) OmpButton(t(if (open) "approval.fold" else "approval.details"), { open = !open }, kind = ButtonKind.Text)
    if (open) SelectionContainer(Modifier.weight(1f, fill = false)) { Code(prompt.detail, Modifier.heightIn(max = 320.dp).verticalScroll(scroll), wrap = true) }
    val below = if (!open || scroll.maxValue == Int.MAX_VALUE) 0 else ceil((scroll.maxValue - scroll.value) / line).toInt()
    if (below > 0) Text(t("approval.more_below", "count" to below), Modifier.padding(horizontal = space4), style = Type.caption, color = colors.omp)
    CompositionLocalProvider(LocalTap provides Tap.None) {
        // Where the app cannot tell what a command does, allowing is not what stands out.
        val unsure = question?.known == false
        val no = if (unsure) ButtonKind.Primary else ButtonKind.Quiet
        option("allow_once")?.let { DecisionButton("approval.allow_once", { choose(it) }, enabled = read, kind = if (unsure) ButtonKind.Quiet else ButtonKind.Primary) }
        val always = option("allow_always")
        if (always != null) Pair(t("approval.deny"), { choose(option("reject_once")) }, t("approval.allow_task"), { if (read) choose(always) }, startKind = no, endKind = ButtonKind.Quiet, startOriginal = original("approval.deny"), endOriginal = original("approval.allow_task"))
        else DecisionButton("approval.deny", { choose(option("reject_once")) }, kind = no)
        if (prompt.remember != null) DecisionButton("approval.allow_project", {
            if (armed) {
                haptic.feel(Tap.Allow)
                prompt.allowAlways()
            }
        }, enabled = read, kind = ButtonKind.Quiet)
        DecisionButton("approval.redirect", { choose(option("reject_once")); if (armed) onRedirect() }, kind = ButtonKind.Text)
    }
}

private const val MINE_LINES = 10
private const val MOST_IMAGES = 10
private const val BRANCHES = 3
private val ENTER = CubicBezierEasing(.2f, .8f, .2f, 1f)

/** Photos are far larger than models can use. */
private suspend fun readImage(context: Context, uri: Uri): Attachment = withContext(Dispatchers.IO) {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        val ratio = 1568f / maxOf(info.size.width, info.size.height)
        if (ratio < 1) decoder.setTargetSize((info.size.width * ratio).toInt().coerceAtLeast(1), (info.size.height * ratio).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    Attachment("image/jpeg", ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray())
}

private const val PHONE_TOOL = "mcp__phone_"

/** What a step does, in the user's words: the agent's own, else ours for this phone's tools, else the tool's title. */
internal fun Language.toolName(tool: Entry.Tool): String = tool.intent?.ifBlank { null }
    ?: tool.service?.let { service -> productName(service, tool.action) + " · " + serviceAction(service, tool) }
    // omp puts what is searched for behind the name: "mcp__phone_chat_search: mango".
    ?: PHONE_TOOLS[tool.called.removePrefix(PHONE_TOOL).substringBefore(':')]?.let { text(it) }
    ?: OMP_TOOLS[tool.called.trim()]?.let { text(it) }
    ?: text("tool.eval").takeIf { tool.title.trim() == "[py]" || tool.title.trim() == "[js]" }
    ?: tool.title.lineSequence().first().ifBlank { tool.kind }

private fun Language.serviceAction(service: String, tool: Entry.Tool): String {
    val action = tool.action ?: return text(if (tool.called.endsWith("connect")) "service.connect" else "service.about")
    return actionKey(service, action)?.let { text(it) } ?: action.removePrefix("$service-").replace('_', ' ').replace('-', ' ')
}

private val OMP_TOOLS = listOf("todo", "task", "wait").associateWith { "tool.$it" }

private val PHONE_TOOLS = listOf(
    "screen_read", "screen_shot", "screen_tap", "screen_scroll", "screen_swipe", "screen_type", "screen_key", "screen_done", "screen_send", "screen_handover", "app_list", "app_open", "url_open", "package_install", "package_search",
    "time_now", "calendar_read", "calendar_add", "schedule_create", "schedule_update", "watch_create", "schedule_list", "schedule_remove", "news_read", "news_done", "notifications_read", "task_create", "remember", "memory_update", "forget", "chat_search", "chat_erase",
    "skill_save", "skill_list", "skill_remove", "todo_add", "todo_done", "todo_list",
    "sync_status", "sync_prepare", "sync_connect", "sync_now",
    "service_tools", "service_call", "service_connect",
).associateWith { "tool.$it" }
