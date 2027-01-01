package sh.omp.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.omp.app.acp.FormPrompt
import sh.omp.app.acp.array
import sh.omp.app.acp.obj
import sh.omp.app.acp.objects
import sh.omp.app.acp.string
import sh.omp.app.i18n.original
import sh.omp.app.i18n.t

@Composable
fun PromptForm(prompt: FormPrompt) {
    val fields = remember(prompt) { prompt.schema.obj("properties").orEmpty().mapValues { it.value as JsonObject } }
    val required = remember(prompt) { prompt.schema.array("required").map { (it as JsonPrimitive).content } }
    val answers = remember(prompt) {
        mutableStateMapOf<String, JsonElement>().apply { fields.forEach { (name, field) -> field["default"]?.let { put(name, it) } } }
    }
    Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(space8)) {
        Markdown(prompt.message)
        fields.forEach { (name, field) -> Question(field, answers[name]) { if (it == null) answers -= name else answers[name] = it } }
    }
    Row(Modifier.padding(top = space8), Arrangement.spacedBy(space8)) {
        OmpButton(t("approval.cancel"), { prompt.cancel() }, Modifier.weight(1f), ButtonKind.Quiet, original = original("approval.cancel"))
        OmpButton(t("common.send"), { prompt.reply(JsonObject(answers.toMap())) }, Modifier.weight(1f), enabled = required.all(answers::containsKey))
    }
}

@Composable
private fun ColumnScope.Question(field: JsonObject, value: JsonElement?, onChange: (JsonElement?) -> Unit) {
    val type = field.string("type")
    val source = if (type == "array") field.obj("items") ?: field else field
    val choices = (source.objects("oneOf") + source.objects("anyOf"))
        .map { Triple(it.string("const").orEmpty(), it.string("title").orEmpty(), it.string("description")) }
        .ifEmpty { source.array("enum").map { Triple((it as JsonPrimitive).content, it.content, null) } }
    field.string("title")?.let { Text(it, style = Type.bodyStrong) }
    field.string("description")?.let { Muted(it) }
    when {
        type == "array" -> {
            val picked = (value as? JsonArray)?.map { (it as JsonPrimitive).content }.orEmpty()
            choices.forEach { (id, title, detail) ->
                val toggle = { onChange(JsonArray((if (id in picked) picked - id else picked + id).map(::JsonPrimitive))) }
                MarkRow(Mark.Check, title, detail, id in picked, { toggle() })
            }
        }
        choices.isNotEmpty() -> choices.forEach { (id, title, detail) ->
            MarkRow(Mark.Radio, title, detail, (value as? JsonPrimitive)?.content == id, { onChange(JsonPrimitive(id)) })
        }
        type == "boolean" -> listOf(true to "approval.yes", false to "approval.no").forEach { (answer, key) ->
            MarkRow(Mark.Radio, t(key), original(key), value == JsonPrimitive(answer), { onChange(JsonPrimitive(answer)) })
        }
        else -> {
            val numeric = type == "number" || type == "integer"
            var text by remember { mutableStateOf((value as? JsonPrimitive)?.content.orEmpty()) }
            Field(
                text, {
                    text = it
                    onChange(if (it.isEmpty()) null else if (numeric) it.toDoubleOrNull()?.let(::JsonPrimitive) else JsonPrimitive(it))
                }, t("approval.answer"), kind = if (numeric) FieldKind.Number else FieldKind.Lines,
                error = if (numeric && text.isNotEmpty() && text.toDoubleOrNull() == null) t("approval.not_number") else null,
            )
        }
    }
}
