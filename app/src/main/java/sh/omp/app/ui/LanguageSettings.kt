package sh.omp.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.omp.app.Settings
import sh.omp.app.i18n.Appearance
import sh.omp.app.i18n.Brightness
import sh.omp.app.i18n.Language
import sh.omp.app.i18n.MAX_PACK_BYTES
import sh.omp.app.i18n.PackException
import sh.omp.app.i18n.t
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** A file the user picked, checked but not yet stored. */
class PickedPack(val language: Language, val bytes: ByteArray)

class LanguageView(
    val languages: List<Language>,
    /** The chosen id; null follows the phone. */
    val chosen: String?,
    val brightness: Brightness,
    val picked: PickedPack?,
    /** The i18n key of why the last file was refused. */
    val error: String?,
    val choose: (String?) -> Unit,
    val setBrightness: (Brightness) -> Unit,
    val pick: () -> Unit,
    val confirm: () -> Unit,
    val cancel: () -> Unit,
    val remove: (String) -> Unit,
    val hidesKeyboard: Boolean = false,
    val setHidesKeyboard: (Boolean) -> Unit = {},
)

@Composable
fun LanguageSettings(appearance: Appearance, settings: Settings, onBack: () -> Unit) {
    val hides by settings.hideKeyboard.collectAsState()
    val current by appearance.current.collectAsState()
    val chosen by appearance.language.collectAsState()
    val brightness by appearance.brightness.collectAsState()
    // A new current language follows every added or removed pack.
    val languages = remember(current) { appearance.languages.all }
    var picked by remember { mutableStateOf<PickedPack?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readUpTo(MAX_PACK_BYTES + 1) }
                        ?: throw IOException()
                }
                picked = PickedPack(appearance.languages.read(bytes), bytes)
            } catch (e: PackException) {
                error = e.problem.key
            } catch (_: IOException) {
                error = "language.read_failed"
            } catch (_: SecurityException) {
                error = "language.read_failed"
            }
        }
    }
    LanguagePage(
        LanguageView(
            languages, chosen, brightness, picked, error,
            choose = appearance::setLanguage,
            setBrightness = appearance::setBrightness,
            pick = {
                error = null
                // Many file providers do not know the type of a .json file.
                picker.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
            },
            confirm = {
                picked?.let {
                    try {
                        appearance.add(it.bytes)
                    } catch (_: IOException) {
                        error = "language.read_failed"
                    }
                }
                picked = null
            },
            cancel = { picked = null },
            remove = { id ->
                val name = languages.firstOrNull { it.id == id }?.name.orEmpty()
                val undo = appearance.remove(id)
                // Read after the removal: the message is in the language shown now.
                val shown = appearance.current.value
                deleted(shown, shown.text("language.removed", "name" to name), undo)
            },
            hidesKeyboard = hides, setHidesKeyboard = settings::setHideKeyboard,
        ),
        onBack,
    )
}

/** Stops at [limit], so that a huge file is refused without being loaded. */
private fun InputStream.readUpTo(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (out.size() < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

@Composable
fun LanguagePage(view: LanguageView, onBack: () -> Unit) = SettingsPage(t("settings.appearance"), onBack) {
    Heading(t("language.title"), Modifier.padding(horizontal = space4))
    Card(Modifier.fillMaxWidth()) {
        MarkRow(Mark.Radio, t("language.system"), null, view.chosen == null, { if (it) view.choose(null) })
        view.languages.forEach { language ->
            val detail = if (language.builtIn) null else listOfNotNull(
                language.version.ifBlank { null },
                language.author.ifBlank { null },
                language.untranslated.takeIf { it > 0 }?.let { t("language.untranslated", "count" to it) },
            ).joinToString(" · ").ifEmpty { null }
            MarkRow(Mark.Radio, language.name, detail, view.chosen == language.id, { if (it) view.choose(language.id) })
            if (!language.builtIn) {
                OmpButton(t("language.remove", "name" to language.name), { view.remove(language.id) }, kind = ButtonKind.Text)
            }
        }
    }
    OmpButton(t("language.add"), view.pick, kind = ButtonKind.Quiet, icon = Icons.Outlined.Add)
    view.error?.let { Text(t(it), Modifier.padding(horizontal = space4), style = Type.caption, color = colors.red) }
    Heading(t("keyboard.title"), Modifier.padding(horizontal = space4))
    Card(Modifier.fillMaxWidth()) { MarkRow(Mark.Switch, t("keyboard.hide"), t("keyboard.hide_detail"), view.hidesKeyboard, view.setHidesKeyboard) }
    Heading(t("brightness.title"), Modifier.padding(horizontal = space4))
    Card(Modifier.fillMaxWidth()) {
        Brightness.entries.forEach {
            val name = when (it) {
                Brightness.System -> "brightness.system"
                Brightness.Light -> "brightness.light"
                Brightness.Dark -> "brightness.dark"
            }
            MarkRow(Mark.Radio, t(name), null, it == view.brightness, { on -> if (on) view.setBrightness(it) })
        }
    }
    view.picked?.let { Confirm(view, it.language) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Confirm(view: LanguageView, pack: Language) = ModalBottomSheet(
    view.cancel, sheetState = feltSheetState(),
    containerColor = colors.card, scrimColor = colors.scrim, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = space16, end = space16, bottom = space12),
        Arrangement.spacedBy(space12),
    ) {
        Text(t("language.confirm_title"), Modifier.semantics { heading() }, style = Type.heading, color = colors.ink)
        Column {
            Text(pack.name, style = Type.body, color = colors.ink, maxLines = 3)
            val by = listOf(pack.author, pack.version).filter { it.isNotBlank() }.joinToString(" · ")
            if (by.isNotEmpty()) Text(by, style = Type.caption, color = colors.ink3, maxLines = 3)
        }
        val notes = listOfNotNull(
            t("language.counts", "count" to pack.sentences, "omp" to pack.ompTexts),
            pack.untranslated.takeIf { it > 0 }?.let { t("language.untranslated", "count" to it) },
            pack.rejected.size.takeIf { it > 0 }?.let { t("language.rejected", "count" to it) },
            t("language.replaces").takeIf { view.languages.any { it.id == pack.id } },
            t("language.protected"),
        )
        notes.forEach { Text(it, style = Type.caption, color = colors.ink2) }
        OmpButton(t("language.confirm"), view.confirm)
        OmpButton(t("language.cancel"), view.cancel, kind = ButtonKind.Text)
    }
}
