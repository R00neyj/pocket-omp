package sh.omp.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.omp.app.acp.AgentController
import sh.omp.app.acp.AgentStatus
import sh.omp.app.acp.Attachment
import sh.omp.app.acp.ConfigOption
import sh.omp.app.acp.Diff
import sh.omp.app.acp.Entry
import sh.omp.app.acp.FormPrompt
import sh.omp.app.acp.PermissionPrompt
import sh.omp.app.acp.array
import sh.omp.app.acp.obj
import sh.omp.app.acp.objects
import sh.omp.app.acp.string
import java.io.ByteArrayOutputStream

/** One row of the conversation: a message, or a run of thinking and tool calls folded together. */
private class Row(val start: Int, val entries: List<Entry>)

private fun rows(entries: List<Entry>): List<Row> {
    val rows = ArrayList<Row>()
    var i = 0
    while (i < entries.size) {
        val start = i++
        if (entries[start].isStep) while (i < entries.size && entries[i].isStep) i++
        rows += Row(start, entries.subList(start, i).toList())
    }
    return rows
}

private val Entry.isStep get() = this is Entry.Tool || this is Entry.Thought

@Composable
fun Chat(agent: AgentController, draft: String, onDraft: (String) -> Unit, openEnvironment: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (val status = agent.status) {
                is AgentStatus.Failed -> Column(
                    Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Heading("omp를 실행하지 못했습니다")
                    SelectionContainer { Text(status.message, style = Mono, color = Palette.muted) }
                    Button({ agent.restart() }) { Text("다시 시작") }
                }
                AgentStatus.Stopped -> Button({ agent.start() }, Modifier.align(Alignment.Center)) { Text("omp 시작") }
                AgentStatus.Starting -> Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Muted("omp 시작 중", Modifier.padding(start = 10.dp))
                }
                AgentStatus.Ready -> Conversation(agent, openEnvironment)
            }
        }
        if (agent.status == AgentStatus.Ready) {
            agent.prompts.firstOrNull()?.let { prompt ->
                Box(Modifier.padding(horizontal = 12.dp)) {
                    when (prompt) {
                        is PermissionPrompt -> Permission(prompt)
                        is FormPrompt -> Form(prompt)
                    }
                }
            }
            Composer(agent, draft, onDraft)
        }
    }
}

@Composable
private fun Conversation(agent: AgentController, openEnvironment: () -> Unit) {
    val transcript = agent.transcript
    val rows by remember { derivedStateOf { rows(transcript.entries).asReversed() } }
    val list = rememberLazyListState()
    LaunchedEffect(rows.firstOrNull()?.start) { if (list.firstVisibleItemIndex <= 1) list.scrollToItem(0) }
    if (rows.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("π", fontSize = 44.sp, color = Palette.accent)
            Muted("무엇을 만들까요?")
            if (transcript.options.firstOrNull { it.id == "model" }?.choices.isNullOrEmpty()) {
                TextButton(openEnvironment) { Text("사용할 모델이 없습니다. 로그인해 주세요.") }
            }
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 14.dp), list, reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
    ) {
        item { if (transcript.plan.any { it.status != "completed" }) Plan(agent) }
        items(rows, key = { it.start }) { row ->
            when (val entry = row.entries.first()) {
                is Entry.User -> UserMessage(entry)
                is Entry.Agent -> SelectionContainer { Markdown(entry.text) }
                is Entry.Notice -> Text(entry.text, color = if (entry.error) Palette.bad else Palette.muted, fontSize = 13.sp)
                else -> Steps(row.entries)
            }
        }
    }
}

@Composable
private fun UserMessage(entry: Entry.User) = Box(Modifier.fillMaxWidth().padding(top = 8.dp), Alignment.CenterEnd) {
    Surface(Modifier.padding(start = 40.dp), color = Palette.raised, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            if (entry.text.isNotEmpty()) SelectionContainer { Text(entry.text, fontSize = 15.sp, lineHeight = 22.sp) }
            if (entry.images > 0) Muted("이미지 ${entry.images}장")
        }
    }
}

@Composable
private fun Steps(entries: List<Entry>) {
    var open by remember { mutableStateOf(false) }
    val tools = entries.filterIsInstance<Entry.Tool>()
    val current = tools.lastOrNull { it.running }
    val failed = tools.count { it.status == "failed" }
    Panel(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Dot(if (current != null) Palette.accent else if (failed > 0) Palette.bad else Palette.good)
            Text(
                current?.title?.lineSequence()?.first()
                    ?: if (tools.isEmpty()) "생각" else "도구 ${tools.size}개 실행" + if (failed > 0) ", 실패 $failed" else "",
                Modifier.weight(1f).padding(horizontal = 10.dp), style = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Muted(if (open) "접기" else "펼치기")
        }
        if (open) Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            entries.forEach { if (it is Entry.Tool) ToolCall(it) else if (it is Entry.Thought) Muted(it.text.trim()) }
        }
    }
}

@Composable
private fun Dot(color: Color) = Box(Modifier.size(8.dp).clip(CircleShape).background(color))

@Composable
private fun ToolCall(tool: Entry.Tool) {
    var open by remember(tool.id) { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Dot(when (tool.status) {
                "completed" -> Palette.good
                "failed" -> Palette.bad
                "cancelled" -> Palette.muted
                else -> Palette.accent
            })
            Text(tool.title, Modifier.padding(start = 10.dp), style = Mono, maxLines = if (open) 20 else 2, overflow = TextOverflow.Ellipsis)
        }
        if (open) SelectionContainer {
            Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tool.diffs.forEach { DiffView(it) }
                if (tool.output.isNotEmpty()) Code(tool.output, Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()))
                else if (tool.diffs.isEmpty()) Muted("출력이 없습니다.")
            }
        }
    }
}

@Composable
private fun DiffView(diff: Diff) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.raised).padding(10.dp)) {
    Text(diff.path, style = Mono, color = Palette.muted)
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        remember(diff) { changedLines(diff.old.orEmpty(), diff.new) }.forEach { (sign, line) ->
            Text("$sign $line", style = Mono, softWrap = false, color = if (sign == '+') Palette.good else Palette.bad)
        }
    }
}

/** The differing middle of two texts, after their common first and last lines. */
internal fun changedLines(old: String, new: String): List<Pair<Char, String>> {
    val before = if (old.isEmpty()) emptyList() else old.lines()
    val after = if (new.isEmpty()) emptyList() else new.lines()
    val shorter = minOf(before.size, after.size)
    var head = 0
    while (head < shorter && before[head] == after[head]) head++
    var tail = 0
    while (tail < shorter - head && before[before.size - 1 - tail] == after[after.size - 1 - tail]) tail++
    return (before.subList(head, before.size - tail).map { '-' to it } + after.subList(head, after.size - tail).map { '+' to it }).take(200)
}

@Composable
private fun Plan(agent: AgentController) = Panel(Modifier.fillMaxWidth()) {
    val steps = agent.transcript.plan
    Heading("할 일 ${steps.count { it.status == "completed" }}/${steps.size}")
    steps.forEach { step ->
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(when (step.status) {
                "completed" -> Palette.good
                "in_progress" -> Palette.accent
                else -> Palette.line
            })
            Text(step.text, Modifier.padding(start = 10.dp), fontSize = 13.sp, color = if (step.status == "completed") Palette.muted else Palette.text)
        }
    }
}

private val DECISIONS = mapOf(
    "allow_once" to "한 번 허용", "allow_always" to "이 대화에서 항상 허용",
    "reject_once" to "거부", "reject_always" to "이 대화에서 항상 거부",
)

@Composable
private fun Permission(prompt: PermissionPrompt) = Panel(Modifier.fillMaxWidth(), Palette.accent) {
    Heading("실행 승인")
    // The whole command: what is cut off cannot be judged.
    Code(prompt.title.ifEmpty { prompt.detail }, Modifier.padding(vertical = 8.dp).heightIn(max = 220.dp).verticalScroll(rememberScrollState()))
    prompt.options.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            pair.forEach { option ->
                val label = DECISIONS[option.kind] ?: option.name
                if (option.kind == "allow_once") Button({ prompt.reply(option.id) }, Modifier.weight(1f)) { Text(label, fontSize = 13.sp) }
                else OutlinedButton({ prompt.reply(option.id) }, Modifier.weight(1f)) { Text(label, fontSize = 13.sp) }
            }
        }
    }
}

@Composable
private fun Form(prompt: FormPrompt) {
    val fields = remember(prompt) { prompt.schema.obj("properties").orEmpty().mapValues { it.value as JsonObject } }
    val required = remember(prompt) { prompt.schema.array("required").map { (it as JsonPrimitive).content } }
    val answers = remember(prompt) {
        mutableStateMapOf<String, JsonElement>().apply { fields.forEach { (name, field) -> field["default"]?.let { put(name, it) } } }
    }
    Panel(Modifier.fillMaxWidth(), Palette.accent) {
        Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Markdown(prompt.message)
            fields.forEach { (name, field) -> Field(field, answers[name]) { if (it == null) answers -= name else answers[name] = it } }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.End) {
            TextButton({ prompt.cancel() }) { Text("취소") }
            Button({ prompt.reply(JsonObject(answers.toMap())) }, enabled = required.all(answers::containsKey)) { Text("보내기") }
        }
    }
}

@Composable
private fun ColumnScope.Field(field: JsonObject, value: JsonElement?, onChange: (JsonElement?) -> Unit) {
    val type = field.string("type")
    val source = if (type == "array") field.obj("items") ?: field else field
    val choices = (source.objects("oneOf") + source.objects("anyOf"))
        .map { Triple(it.string("const").orEmpty(), it.string("title").orEmpty(), it.string("description")) }
        .ifEmpty { source.array("enum").map { Triple((it as JsonPrimitive).content, it.content, null) } }
    field.string("title")?.let { Text(it, fontSize = 14.sp) }
    field.string("description")?.let { Muted(it) }
    when {
        type == "array" -> {
            val picked = (value as? JsonArray)?.map { (it as JsonPrimitive).content }.orEmpty()
            choices.forEach { (id, title, detail) ->
                val toggle = { onChange(JsonArray((if (id in picked) picked - id else picked + id).map(::JsonPrimitive))) }
                Option(title, detail, toggle) { Checkbox(id in picked, null) }
            }
        }
        choices.isNotEmpty() -> choices.forEach { (id, title, detail) ->
            Option(title, detail, { onChange(JsonPrimitive(id)) }) { RadioButton((value as? JsonPrimitive)?.content == id, null) }
        }
        type == "boolean" -> listOf(true to "예", false to "아니요").forEach { (answer, title) ->
            Option(title, null, { onChange(JsonPrimitive(answer)) }) { RadioButton(value == JsonPrimitive(answer), null) }
        }
        else -> {
            val numeric = type == "number" || type == "integer"
            var text by remember { mutableStateOf((value as? JsonPrimitive)?.content.orEmpty()) }
            OutlinedTextField(text, {
                text = it
                onChange(if (it.isEmpty()) null else if (numeric) it.toDoubleOrNull()?.let(::JsonPrimitive) else JsonPrimitive(it))
            }, Modifier.fillMaxWidth(), isError = numeric && text.isNotEmpty() && text.toDoubleOrNull() == null)
        }
    }
}

@Composable
private fun Option(title: String, detail: String?, onClick: () -> Unit, control: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        control()
        Column(Modifier.padding(start = 10.dp)) {
            Text(title, fontSize = 14.sp)
            if (detail != null) Muted(detail)
        }
    }

@Composable
private fun Composer(agent: AgentController, draft: String, onDraft: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var images by remember { mutableStateOf(emptyList<Attachment>()) }
    var picking by remember { mutableStateOf<String?>(null) }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { images = images + readImage(context, uri) }
    }
    val transcript = agent.transcript
    val commands = if (draft.startsWith("/") && ' ' !in draft) {
        transcript.commands.filter { it.name.startsWith(draft.drop(1), ignoreCase = true) }.take(5)
    } else emptyList()

    Column(Modifier.fillMaxWidth().padding(12.dp)) {
        commands.forEach { command ->
            Row(Modifier.fillMaxWidth().clickable { onDraft("/${command.name} ") }.padding(8.dp)) {
                Text("/${command.name}", style = Mono, color = Palette.accent)
                Text(command.description, Modifier.padding(start = 10.dp), color = Palette.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        OutlinedTextField(
            draft, onDraft, Modifier.fillMaxWidth(), maxLines = 7, shape = RoundedCornerShape(14.dp),
            placeholder = { Text(if (agent.running) "작업 중에도 추가 지시를 보낼 수 있습니다" else "omp에게 요청해 보세요", color = Palette.muted) },
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                Icon(Icons.Default.AddPhotoAlternate, "이미지 첨부", tint = Palette.muted)
            }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                if (images.isNotEmpty()) Chip("이미지 ${images.size}장 ✕") { images = emptyList() }
                transcript.options.forEach { option -> Chip(option.currentName) { picking = option.id } }
                transcript.usage?.takeIf { it.size > 0 }?.let { Text("${it.used * 100L / it.size}%", style = Mono, color = Palette.muted) }
            }
            if (agent.running) IconButton({ agent.cancel() }) { Icon(Icons.Default.Stop, "중지", tint = Palette.bad) }
            FilledIconButton({
                agent.send(draft.trim(), images)
                onDraft("")
                images = emptyList()
            }, enabled = draft.isNotBlank() || images.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Send, "보내기", Modifier.size(18.dp)) }
        }
    }
    transcript.options.firstOrNull { it.id == picking }?.let { option ->
        Picker(option, onDismiss = { picking = null }) { agent.setOption(option, it); picking = null }
    }
}

@Composable
private fun Chip(text: String, onClick: () -> Unit) = Text(
    text,
    Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.raised).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp),
    fontSize = 12.sp, maxLines = 1,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Picker(option: ConfigOption, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = option.choices.filter { query.isBlank() || it.name.contains(query, true) || it.value.contains(query, true) }
    ModalBottomSheet(onDismiss, containerColor = Palette.panel) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Heading(option.name)
            if (option.choices.size > 10) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("검색") }, singleLine = true)
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(shown, key = { it.value }) { choice ->
                    Option(choice.name, choice.description, { onPick(choice.value) }) { RadioButton(choice.value == option.current, null) }
                }
            }
        }
    }
}

/** Photos are far larger than models can use. */
private suspend fun readImage(context: Context, uri: Uri): Attachment = withContext(Dispatchers.IO) {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        val ratio = 1568f / maxOf(info.size.width, info.size.height)
        if (ratio < 1) decoder.setTargetSize((info.size.width * ratio).toInt().coerceAtLeast(1), (info.size.height * ratio).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    Attachment("image/jpeg", ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray())
}
