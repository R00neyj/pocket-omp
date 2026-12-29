package sh.omp.app

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.omp.app.ui.SETTINGS_INDEX

class SettingsSearchTest {
    /** A key without a sentence would be shown as it is in the results. */
    @Test
    fun everyIndexedTitleHasASentence() {
        val korean = Json.parseToJsonElement(File("src/main/assets/i18n/ko.json").readText()).jsonObject.getValue("strings").jsonObject
        assertEquals(emptyList<String>(), SETTINGS_INDEX.flatMap { it.rows + it.under }.filterNot { it in korean })
    }
}
