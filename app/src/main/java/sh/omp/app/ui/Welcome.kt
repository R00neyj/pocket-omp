package sh.omp.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import sh.omp.app.i18n.t

private val THANKS = listOf(
    "omp.sh" to "https://omp.sh",
    "omp-termux" to "https://github.com/jamesandrs/omp-termux",
    "termux.dev" to "https://termux.dev",
)

/** What agreeing lets omp do. When one of these grows, raise the notice's version in Settings. */
private val CAN = listOf("notice.can.commands", "notice.can.read", "notice.can.screen", "notice.can.search", "notice.can.ask")

private val KNOW = listOf("notice.sent", "notice.wrong", "notice.terms", "notice.warranty")

/** The first start, before setup and the hub. docs/design/screens/setup.md has the rules. */
@Composable
fun WelcomeScreen(onAgree: () -> Unit, onClose: () -> Unit) = Surface(color = Palette.background) {
    SetupPage(
        PlanetState.Idle,
        t("notice.title"),
        t("notice.unofficial"),
        footer = {
            OmpButton(t("notice.agree"), onAgree)
            OmpButton(t("notice.close"), onClose, kind = ButtonKind.Text)
        },
    ) {
        Points("notice.can_title", CAN)
        Thanks()
    }
}

/** The same notice, to read again. */
@Composable
fun NoticePage(onBack: () -> Unit) = SettingsPage(t("notice.title"), onBack) {
    Text(t("notice.unofficial"), style = Type.body, color = colors.ink2)
    Points("notice.can_title", CAN)
    Thanks()
}

@Composable
private fun Points(title: String, points: List<String>) = Card(Modifier.fillMaxWidth()) {
    Heading(t(title))
    points.forEach { Text("• " + t(it), style = Type.body, color = colors.ink2) }
}

/** Whose work this stands on, and what else to know. */
@Composable
private fun Thanks() {
    val uri = LocalUriHandler.current
    Card(Modifier.fillMaxWidth()) {
        Heading(t("notice.thanks_title"))
        Text(t("notice.thanks"), style = Type.body, color = colors.ink2)
        THANKS.forEach { (name, url) -> OmpButton("$name ↗", { uri.openUri(url) }, kind = ButtonKind.Text) }
    }
    Points("notice.know_title", KNOW)
}
