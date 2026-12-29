package sh.omp.app

import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.omp.app.acp.Choice
import sh.omp.app.env.OmpSetting
import sh.omp.app.ui.AboutPage
import sh.omp.app.ui.AdvancedPage
import sh.omp.app.ui.AdvancedView
import sh.omp.app.ui.ModelPage
import sh.omp.app.ui.ModelView
import sh.omp.app.ui.SettingsList
import sh.omp.app.ui.SettingsValues
import sh.omp.app.ui.WriteError

private val LONG = "averyveryverylongmodelnamewithoutanybreak".repeat(4)

private val choices = List(100) { Choice("provider/model-$it", if (it == 0) LONG else "Model $it", null) }

private fun record(vararg entries: kotlin.Pair<String, String>) = JsonObject(entries.associate { it.first to JsonPrimitive(it.second) })

private fun setting(key: String, type: String, value: JsonPrimitive?, group: String, description: String = "What this setting does.", choices: List<String> = emptyList()) =
    OmpSetting(key, type, description, value, choices, group)

private val advanced = listOf(
    setting("appearance.$LONG.$LONG", "string", JsonPrimitive(LONG), "appearance", "A very long description of this setting. ".repeat(8)),
    setting("composer.tokenRate", "boolean", JsonPrimitive(true), "appearance"),
    setting("tools.commands", "boolean", JsonPrimitive(true), "appearance"),
    setting("tui.hyperlinks", "enum", null, "appearance", choices = listOf("off", "auto", "always")),
    setting("searxng.token", "string", null, "appearance").copy(hidden = true),
    setting("compaction.thresholdTokens", "number", JsonPrimitive(-1), "appearance", ""),
) + List(1000) { setting("internal.item$it", "boolean", null, "internal") }

@Composable
fun SettingsSample(name: String) {
    if (name == "settings-advanced") AdvancedPage(
        AdvancedView(
            advanced, null, setOf("composer.tokenRate"),
            mapOf("tui.hyperlinks" to WriteError("Invalid value: $LONG", null)),
            retry = {}, write = { _, _, _ -> },
        ),
    ) {}
    else if (name == "settings-about") AboutPage("0.1.0", "19.8.16", {})
    else if (name == "settings-models") ModelPage(
        ModelView(
            choices,
            record("default" to "provider/model-0:xhigh", "smol" to "provider/model-1", "slow" to "openrouter/$LONG:free:high"),
            record("task" to "provider/model-2:low", "scout" to "@smol"),
            failed = false, retry = {}, choose = { _, _ -> },
        ),
    ) {}
    else SettingsList(
        SettingsValues(LONG, "$LONG · high", "자동", "접근성을 켜야 해요", "omp 19.8.16", "0.1.0"),
        rememberScrollState(), {}, {}, {}, {}, {}, {}, {}, {},
    )
}
