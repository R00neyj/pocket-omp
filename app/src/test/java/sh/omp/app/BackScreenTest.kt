package sh.omp.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.screen.BackScreen.View
import sh.omp.app.screen.BlockedApps
import sh.omp.app.update.HELPER_FILE
import sh.omp.app.update.parseRelease

class BackScreenTest {
    private fun element(label: String, flags: String = "", inside: Int = -1, area: Int = 10, kind: String = "TextView") =
        """{"class":"$kind","label":"$label","depth":1,"x":5,"y":6,"area":$area,"in":$inside,"flags":[${flags.split(" ").filter { it.isNotEmpty() }.joinToString { "\"$it\"" }}]}"""

    private fun view(vararg elements: String) =
        View.of(Json.parseToJsonElement("""{"app":"a.b","elements":[${elements.joinToString()}]}""") as JsonObject)

    @Test
    fun listsElementsAsTheRealScreenDoes() {
        assertEquals("app: a.b\n  [0] TextView \"Send\" @5,6 clickable\n  [1] TextView @5,6 editable password\n", view(element("Send", "clickable"), element("", "editable password")).describe())
    }

    @Test
    fun hidesSecretsAndControlCharactersBeforeTheAgentSeesThem() {
        val key = "sk-ant-api03-" + "a1B2".repeat(20)
        val text = view(element("key $key"), element("a\\u202eb\\nc")).describe()
        assertFalse(key in text)
        assertTrue("\"a b c\"" in text)
    }

    @Test
    fun scrollsTheInnerOfTwoEqualListsAndNoPager() {
        val shown = view(
            element("", "scrollable", area = 90, kind = "ViewPager"), element("", "scrollable", area = 50), element("", "scrollable", inside = 1, area = 50),
            element("row", inside = 2), element("box", "unchecked", inside = 2), element("outside"),
        )
        assertEquals(2, shown.largestList())
        assertEquals(listOf("row", "box [unchecked]"), shown.linesIn(2))
        // The outer list holds what the inner one holds.
        assertEquals(listOf("row", "box [unchecked]"), shown.linesIn(1))
        assertEquals(2, shown.listOf(3))
        assertNull(shown.listOf(5))
    }

    @Test
    fun neverTouchesTheHelperThatAsksTheUser() {
        assertFalse(BlockedApps.mayTouch("sh.omp.helper"))
        assertFalse(BlockedApps.mayTouch("sh.omp.helper.dev"))
    }

    @Test
    fun findsTheHelperBesideTheAppInARelease() {
        fun asset(name: String) = """{"name":"$name","browser_download_url":"https://x/$name","size":1,"digest":"sha256:${"a".repeat(64)}"}"""
        val json = """{"tag_name":"v1.2.3","assets":[${asset("pocket-omp-1.2.3.apk")},${asset("pocket-omp-helper-1.2.3.apk")}]}"""
        assertEquals("https://x/pocket-omp-helper-1.2.3.apk", parseRelease(json, HELPER_FILE)?.apkUrl)
        assertEquals("https://x/pocket-omp-1.2.3.apk", parseRelease(json)?.apkUrl)
    }
}
