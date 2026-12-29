package sh.omp.app

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import sh.omp.app.env.Progress
import sh.omp.app.ui.AiStep
import sh.omp.app.ui.Palette
import sh.omp.app.ui.ProviderList
import sh.omp.app.ui.ToolsStep

private val PROVIDERS = List(100) { if (it == 0) "averyveryverylongprovidernamewithoutanybreak".repeat(4) else "Provider $it" }

@Composable
fun SetupSample(name: String) = Surface(color = Palette.background) {
    when (name) {
        "setup-ai" -> AiStep(emptyList(), listOf("nodejs"), false, {}, {}, {}) { ProviderList(PROVIDERS) { _, _ -> } }
        "setup-installing" -> ToolsStep(listOf("node", "python"), { _, _ -> }, Progress("python-pip 내려받는 중", 0.42f), null) {}
        else -> ToolsStep(listOf("node"), { _, _ -> }, null, null) {}
    }
}
