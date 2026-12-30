package sh.omp.app

import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.ui.Hub
import sh.omp.app.ui.HubState
import sh.omp.app.ui.OmpTheme
import sh.omp.app.ui.WelcomeScreen

/** Shows screens with the values of docs/design/foundations/data.md: `am start -n sh.omp.app/.SampleActivity -e sample long -e language en -e font 2 -e theme light -e width 360`. */
class SampleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val language = (application as App).languages.select(intent.getStringExtra("language") ?: "ko")
        val sample = intent.getStringExtra("sample") ?: "empty"
        val font = intent.getStringExtra("font")?.toFloat() ?: 1f
        val width = intent.getStringExtra("width")?.toInt()
        // For the picture in the README, which must not show the phone's own notifications.
        val show = sample.startsWith("show")
        if (show) window.insetsController?.hide(WindowInsets.Type.systemBars())
        setContent {
            val configuration = Configuration(LocalConfiguration.current)
            intent.getStringExtra("theme")?.let {
                configuration.uiMode = if (it == "light") Configuration.UI_MODE_NIGHT_NO else Configuration.UI_MODE_NIGHT_YES
            }
            CompositionLocalProvider(
                LocalLanguage provides language, LocalConfiguration provides configuration,
                LocalDensity provides Density(LocalDensity.current.density, font),
            ) {
                OmpTheme { Box(if (width != null) Modifier.width(width.dp) else Modifier) {
                    when {
                        sample == "parts" -> PartsSample()
                        sample == "notice" -> WelcomeScreen({}, {})
                        sample == "show-hub" -> ShowHub(language.locale.language == "ko")
                        sample.startsWith("task") -> TaskSample(sample)
                        sample.startsWith("settings") -> SettingsSample(sample)
                        sample.startsWith("setup") -> SetupSample(sample)
                        sample.startsWith("files") -> FilesSample(sample)
                        else -> Hub(remember { hub(sample) }, {}, {}) { SampleComposer() }
                    }
                } }
            }
        }
    }

    private val long = "환불 금액이 음수로 나오는 문제를 고치고 배포한 다음 담당자에게 알려 주는 아주 긴 작업 이름 ".repeat(4).trim()
    private val unbroken = "https://example.com/" + "averyveryverylongpathwithoutanybreak/".repeat(6)
    private val now = System.currentTimeMillis()

    private fun waiting(n: Int, title: String, command: String) = HubState.Waiting("w$n", title, command, {}, {})
    private fun running(n: Int, title: String, activity: String?, ago: Long, done: Int, total: Int) = HubState.Running("r$n", title, activity, now - ago, done, total) {}
    private fun done(n: Int, title: String, result: String?, time: String) = HubState.Done("d$n", title, result, time) {}

    private fun hub(name: String) = when (name) {
        "empty" -> HubState(emptyList(), emptyList(), emptyList())
        "one" -> HubState(emptyList(), listOf(running(1, "가", null, 0, 0, 1)), listOf(done(1, "👨‍👩‍👧", null, "방금")))
        "long" -> HubState(
            listOf(waiting(1, long, "npm run deploy -- --prod"), waiting(2, unbroken, "curl $unbroken && ".repeat(3))),
            listOf(running(1, long, long, 90_061_000, 12, 12), running(2, unbroken, unbroken, 7_500_000, 5, 340)),
            listOf(done(1, long, long, "2025년 12월 28일"), done(2, unbroken, "파일 1,234개를 바꿨어요", "오전 12:05")),
        )
        "many" -> HubState(
            List(120) { waiting(it, "확인할 작업 $it", "echo $it") }, List(100) { running(it, "작업 $it", "테스트하고 있어요", it * 61_000L, it % 6, 6) },
            List(1000) { done(it, "끝난 작업 $it", "답변을 마쳤어요", "어제") },
        )
        else -> HubState(emptyList(), emptyList(), emptyList(), "omp가 끝났습니다\n" + long + unbroken)
    }
}
