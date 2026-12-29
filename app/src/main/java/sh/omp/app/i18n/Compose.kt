package sh.omp.app.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

val LocalLanguage = staticCompositionLocalOf<Language> { error("No language provided") }

/** The sentence for [key] in the current language. */
@Composable
fun t(key: String, vararg args: Pair<String, Any>): String = LocalLanguage.current.text(key, *args)
