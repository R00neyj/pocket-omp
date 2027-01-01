package sh.omp.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sh.omp.app.acp.Choice
import sh.omp.app.acp.ModelInfo
import sh.omp.app.acp.frontier
import sh.omp.app.acp.newestFirst
import sh.omp.app.acp.providerName
import sh.omp.app.acp.shortModel
import sh.omp.app.i18n.t
import java.util.Locale
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * Which model, and how hard it thinks: a chart of price against score, the list, and the effort slider under both.
 * Choices apply at once and the sheet stays open, so both can be set in one go.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelPicker(
    title: String, choices: List<Choice>, catalog: Map<String, ModelInfo>, model: String?, effort: String?, efforts: List<String>,
    onModel: (String?) -> Unit, onEffort: (String) -> Unit, onDismiss: () -> Unit,
    /** The name of the row that leaves the choice to omp, where that is possible. */
    automatic: String? = null, /** What a change of the effort costs. */ note: String? = null, extra: @Composable () -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    val opened = remember { model }
    val sorted = remember(choices, catalog) { newestFirst(choices, catalog, opened) }
    val providers = remember(sorted) { sorted.map { it.value.substringBefore('/', "") }.distinct().size }
    // Only the provider in use is open at first: with several connected the list is long.
    val home = remember(sorted) { sorted.map { it.value.substringBefore('/', "") }.let { all -> opened?.substringBefore('/', "")?.takeIf { it in all } ?: all.firstOrNull() } }
    var folds by remember { mutableStateOf(emptyMap<String, Boolean>()) }
    val scored = remember(choices, catalog) { choices.mapNotNull { catalog[it.value] }.filter { it.score != null && it.price != null } }
    ModalBottomSheet(
        onDismiss, sheetState = feltSheetState(),
        containerColor = colors.card, scrimColor = colors.scrim, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Text(title, Modifier.padding(horizontal = 20.dp).semantics { heading() }, style = Type.heading, color = colors.ink)
        LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = space8, vertical = space8)) {
            if (scored.size > 1 && query.isBlank()) item(key = "/chart") { FrontierChart(scored, model) }
            if (choices.size > SEARCH_FROM) searchRow(query) { query = it }
            if (automatic != null && query.isBlank()) item(key = "/auto") { Choose(automatic, null, null, model == null) { onModel(null) } }
            if (choices.isEmpty()) item { Text(t("models.connect_first"), Modifier.padding(space12), style = Type.caption, color = colors.ink3) }
            // The order does not change while choosing.
            sorted.matching(query).groupBy { it.value.substringBefore('/', "") }.forEach { (provider, models) ->
                // A search shows all it finds.
                val open = providers == 1 || query.isNotBlank() || (folds[provider] ?: (provider == home))
                if (providers > 1) item(key = "/$provider") {
                    ProviderRow(providerName(provider), models.size, open, if (query.isBlank()) ({ folds = folds + (provider to !open) }) else null)
                }
                if (open) items(models, key = { it.value }) { ModelRow(it, catalog[it.value], it.value == model) { onModel(it.value) } }
            }
            item(key = "/extra") { extra() }
        }
        if (efforts.isNotEmpty()) Column(Modifier.background(colors.card).padding(horizontal = 20.dp, vertical = space8)) { EffortSlider(effort, efforts, note, onEffort) }
    }
}

/** [onToggle] is null while nothing can be folded. */
@Composable
private fun ProviderRow(name: String, count: Int, open: Boolean, onToggle: (() -> Unit)?) {
    val state = t(if (open) "models.unfolded" else "models.folded")
    Row(
        Modifier.fillMaxWidth().then(if (onToggle != null) Modifier.pressable(onToggle, shape = RoundedCornerShape(12.dp), role = Role.Button) else Modifier)
            .semantics { heading(); if (onToggle != null) stateDescription = state }.heightIn(min = 48.dp).padding(horizontal = space12),
        Arrangement.spacedBy(space8), Alignment.CenterVertically,
    ) {
        Text(name, Modifier.weight(1f), style = Type.captionStrong, color = colors.ink3)
        Text(count.toString(), style = Type.captionNumber, color = colors.ink3)
        if (onToggle != null) Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(22.dp), tint = colors.ink3)
    }
}

@Composable
private fun ModelRow(choice: Choice, info: ModelInfo?, picked: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().pressable(onClick, shape = RoundedCornerShape(12.dp), role = Role.Button).heightIn(min = 48.dp).padding(horizontal = space12, vertical = space8),
    Arrangement.spacedBy(space12), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(shortModel(choice.name), style = Type.body, color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val price = if (info?.input != null && info.output != null) t("models.price", "input" to money(info.input), "output" to money(info.output)) else null
        val window = info?.window?.let { Format.tokens(it) }
        Text(listOfNotNull(window, price).joinToString(" · "), style = Type.caption, color = colors.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    info?.score?.let { score ->
        val label = t("models.score", "score" to score.toInt())
        Text(score.toInt().toString(), Modifier.clearAndSetSemantics { contentDescription = label }, style = Type.captionNumber, color = colors.ink2)
    }
    if (picked) Icon(Icons.Outlined.Check, null, Modifier.size(22.dp), tint = colors.ink)
}

private fun money(dollars: Double): String = "$" + if (dollars == floor(dollars)) dollars.toInt() else String.format(Locale.US, "%.2f", dollars).trimEnd('0')

private fun family(name: String) = when {
    name.startsWith("Claude") -> "Claude"
    name.startsWith("GPT") -> "GPT"
    name.startsWith("Gemini") -> "Gemini"
    else -> null
}

/** Score against price on a log scale. The line joins the models that nothing cheaper beats. A tap names the nearest point. */
@Composable
private fun FrontierChart(models: List<ModelInfo>, current: String?) {
    var touched by remember(models) { mutableStateOf<ModelInfo?>(null) }
    val named = touched ?: models.firstOrNull { it.id == current } ?: frontier(models).last()
    val palette = colors
    val view = LocalView.current
    val tints = mapOf<String?, Color>("Claude" to palette.add, "GPT" to palette.omp, "Gemini" to palette.run, null to palette.ink3)
    val measurer = rememberTextMeasurer()
    val small = Type.captionNumber.copy(color = palette.ink3)
    val strong = Type.captionStrong.copy(color = palette.ink)
    val line = remember(models) { frontier(models) }
    val lowX = models.minOf { log10(it.price!!) } - .15
    val highX = (models.maxOf { log10(it.price!!) } + .15).coerceAtLeast(lowX + .6)
    val lowY = floor(models.minOf { it.score!! } / 10) * 10
    val highY = (floor(models.maxOf { it.score!! } / 10) + 1) * 10
    val described = t("models.chart", "count" to models.size, "best" to shortModel(line.last().name))
    Column(Modifier.fillMaxWidth().padding(horizontal = space12, vertical = space4), Arrangement.spacedBy(space4)) {
        Text(t("models.chart_title"), style = Type.captionStrong, color = palette.ink3)
        Canvas(
            Modifier.fillMaxWidth().height(180.dp).clearAndSetSemantics { contentDescription = described }.pointerInput(models) {
                detectTapGestures { tap ->
                    view.feel(Tap.Press)
                    touched = models.minByOrNull {
                        val dx = place(log10(it.price!!), lowX, highX, LEFT.toPx(), size.width - 8.dp.toPx()) - tap.x
                        val dy = place(it.score!!, lowY, highY, size.height - BOTTOM.toPx(), 8.dp.toPx()) - tap.y
                        dx * dx + dy * dy
                    }
                }
            },
        ) {
            val left = LEFT.toPx()
            val right = size.width - 8.dp.toPx()
            val top = 8.dp.toPx()
            val bottom = size.height - BOTTOM.toPx()
            fun spot(m: ModelInfo) = Offset(place(log10(m.price!!), lowX, highX, left, right), place(m.score!!, lowY, highY, bottom, top))
            val dashes = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            var y = lowY
            while (y <= highY) {
                val at = place(y, lowY, highY, bottom, top)
                drawLine(palette.line, Offset(left, at), Offset(right, at), 1.dp.toPx(), pathEffect = if (y > lowY) dashes else null)
                val text = measurer.measure(y.toInt().toString(), small)
                if (y < highY) drawText(text, topLeft = Offset(0f, at - text.size.height / 2f))
                y += 10
            }
            for (power in -2..3) {
                val at = place(power.toDouble(), lowX, highX, left, right)
                if (at < left || at > right) continue
                drawLine(palette.line, Offset(at, top), Offset(at, bottom), 1.dp.toPx(), pathEffect = dashes)
                val text = measurer.measure(money(10.0.pow(power)), small)
                drawText(text, topLeft = Offset((at - text.size.width / 2f).coerceIn(left, right - text.size.width), bottom + 4.dp.toPx()))
            }
            line.zipWithNext { a, b -> drawLine(palette.ink3, spot(a), spot(b), 1.5.dp.toPx()) }
            for (model in models) {
                val tint = tints[family(model.name)] ?: palette.ink3
                drawCircle(tint.copy(alpha = if (model in line) 1f else .4f), if (model in line) 5.dp.toPx() else 4.dp.toPx(), spot(model))
            }
            val at = spot(named)
            drawCircle(palette.ink, 8.dp.toPx(), at, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            val text = measurer.measure("${shortModel(named.name)} ${named.score!!.toInt()}", strong, overflow = TextOverflow.Ellipsis, maxLines = 1)
            val x = (at.x - text.size.width / 2f).coerceIn(left, (right - text.size.width).coerceAtLeast(left))
            val above = at.y - 12.dp.toPx() - text.size.height
            val y0 = if (above >= 0) above else at.y + 12.dp.toPx()
            drawRoundRect(palette.card.copy(alpha = .85f), Offset(x - 4.dp.toPx(), y0), Size(text.size.width + 8.dp.toPx(), text.size.height.toFloat()), CornerRadius(4.dp.toPx()))
            drawText(text, topLeft = Offset(x, y0))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(space12), Alignment.CenterVertically) {
            models.mapNotNull { family(it.name) }.distinct().forEach { name ->
                Row(horizontalArrangement = Arrangement.spacedBy(space4), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(tints.getValue(name), CircleShape))
                    Text(name, style = Type.caption, color = palette.ink3)
                }
            }
            Text(t("models.per_million"), Modifier.weight(1f), style = Type.caption, color = palette.ink3, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}

private val LEFT = 28.dp
private val BOTTOM = 24.dp

private fun place(value: Double, low: Double, high: Double, from: Float, to: Float): Float = (from + (value - low) / (high - low) * (to - from)).toFloat()
