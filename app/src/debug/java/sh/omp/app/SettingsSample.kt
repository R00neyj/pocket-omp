package sh.omp.app

import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.omp.app.acp.Choice
import sh.omp.app.ui.ModelPage
import sh.omp.app.ui.ModelView
import sh.omp.app.ui.SettingsList
import sh.omp.app.ui.SettingsValues

private val LONG = "averyveryverylongmodelnamewithoutanybreak".repeat(4)

private val choices = List(100) { Choice("provider/model-$it", if (it == 0) LONG else "Model $it", null) }

private fun record(vararg entries: kotlin.Pair<String, String>) = JsonObject(entries.associate { it.first to JsonPrimitive(it.second) })

@Composable
fun SettingsSample(name: String) {
    if (name == "settings-models") ModelPage(
        ModelView(
            choices,
            record("default" to "provider/model-0:xhigh", "smol" to "provider/model-1", "slow" to "openrouter/$LONG:free:high"),
            record("task" to "provider/model-2:low", "scout" to "@smol"),
            failed = false, retry = {}, choose = { _, _ -> },
        ),
    ) {}
    else SettingsList(
        SettingsValues(LONG, "$LONG · high", "자동", "접근성을 켜야 해요", "omp 19.8.16"),
        rememberScrollState(), {}, {}, {}, {}, {}, {},
    )
}
