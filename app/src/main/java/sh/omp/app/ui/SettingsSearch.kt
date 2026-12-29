package sh.omp.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import sh.omp.app.env.OmpSetting
import sh.omp.app.i18n.Language
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.i18n.t

/** One line of the search results: [page] is opened, with [query] in its own search field if it has one. */
internal class SearchResult(
    val id: String,
    val name: String,
    val caption: String,
    val page: Sub,
    val query: String,
    /** What a typed query is matched against, folded. */
    val text: String,
)

/** Case and spaces do not count. */
private fun fold(text: String) = text.filterNot(Char::isWhitespace).lowercase()

/** A line per part, so that a match cannot run from one into the next: a folded query has no line break. */
private fun searchable(vararg parts: String?) = parts.filterNotNull().joinToString("\n", transform = ::fold)

/** The rows of [SETTINGS_INDEX], matched in the shown language and in English. */
internal fun appResults(language: Language, assistant: String): List<SearchResult> {
    val name = "name" to assistant
    return SETTINGS_INDEX.flatMap { page ->
        val title = language.text(page.rows.first(), name)
        page.rows.mapIndexed { i, key ->
            val row = language.text(key, name)
            SearchResult(
                key, row, if (i == 0) language.text(page.under) else title, page.page, "",
                searchable(row, language.englishText(key, name)),
            )
        }
    }
}

/** omp's settings by key, label and description, translated and not. */
internal fun advancedResults(language: Language, settings: List<OmpSetting>): List<SearchResult> {
    val caption = language.text("settings.advanced")
    return settings.map {
        val translated = language.setting(it.key)
        SearchResult(
            // No title key has a colon.
            "omp:" + it.key, translated?.label ?: it.key, caption, Sub.Advanced, it.key,
            searchable(it.key, translated?.label, translated?.description, it.description),
        )
    }
}

/** The results in the order of the lists given: the app's own before omp's. */
internal fun search(query: String, app: List<SearchResult>, advanced: List<SearchResult>): List<SearchResult> {
    val typed = fold(query)
    return app.filter { typed in it.text } + advanced.filter { typed in it.text }
}

/** [advanced] holds omp's settings once they are read; until then a line says where they are. */
@Composable
internal fun SearchResults(query: String, assistant: String, advanced: AdvancedView, onOpen: (SearchResult) -> Unit) {
    val language = LocalLanguage.current
    val app = remember(language, assistant) { appResults(language, assistant) }
    val settings = advanced.settings
    val omp = remember(language, settings) { settings?.let { advancedResults(language, it) }.orEmpty() }
    val found = remember(query, app, omp) { search(query, app, omp) }
    val status = when {
        settings != null -> null
        advanced.failure != null -> t("advanced.failed")
        else -> t("advanced.loading")
    }
    if (found.isEmpty()) Empty(status ?: t("advanced.none"))
    else key(query) {
        LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), PaddingValues(horizontal = space16, vertical = space8)) {
            items(found, key = { it.id }) { NavRow(it.name, it.caption, { onOpen(it) }) }
            if (status != null) item { Text(status, Modifier.padding(vertical = space8), style = Type.caption, color = colors.ink3) }
        }
    }
}
