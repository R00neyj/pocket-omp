package sh.omp.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.acp.describeCall
import sh.omp.app.acp.plainInput
import sh.omp.app.env.Environment
import sh.omp.app.screen.BlockedApps

class SafetyTest {
    private fun describe(title: String, input: String) = describeCall(title, Json.parseToJsonElement(input).jsonObject)

    @Test
    fun approvalShowsTheWholeCommandNotItsShortenedTitle() {
        val command = "echo " + "a".repeat(100) + " && rm -rf ~/projects"
        val shown = describe(command.take(80), """{"i":"Greeting","command":"$command","cwd":"/work"}""")
        assertEquals("$command\ncwd: /work", shown)
    }

    @Test
    fun approvalNamesTheToolWhenThereIsNoCommand() {
        assertEquals("url_open\nurl: https://example.com/?q=1", describe("url_open", """{"url":"https://example.com/?q=1"}"""))
        assertEquals("Delete notes.txt", describeCall("Delete notes.txt", null))
    }

    @Test
    fun onlyMoneyAppsNotificationsMayBeShared() {
        for (app in listOf("viva.republica.toss", "com.wooribank.smart.npib", "com.kakaopay.app")) {
            assertTrue(app, BlockedApps.mayReadNotices(app))
            assertFalse(app, BlockedApps.mayTouch(app))
            assertTrue(app, BlockedApps.refusal(app, "sh.omp.app") != null)
        }
        val closed = listOf(
            "com.android.settings", "com.android.permissioncontroller", "com.google.android.packageinstaller",
            "com.x8bit.bitwarden", "com.samsung.android.samsungpassautofill", "com.google.android.apps.authenticator2",
            "com.google.android.apps.messaging", "com.samsung.android.messaging",
        )
        for (app in closed) assertFalse(app, BlockedApps.mayReadNotices(app) || BlockedApps.isMoney(app))
    }

    @Test
    fun sensitiveAppsAreBlockedAndOrdinaryOnesAreNot() {
        for (app in listOf("com.android.settings", "com.google.android.permissioncontroller", "viva.republica.toss", "com.samsung.android.samsungpassautofill")) {
            assertFalse(app, BlockedApps.mayTouch(app))
        }
        for (app in listOf("com.google.android.calculator", "com.brave.browser", "com.android.settings.intelligence")) assertTrue(app, BlockedApps.mayTouch(app))
    }

    @Test
    fun onlyAllowingEverythingSkipsQuestions() {
        val auto = Environment.policy(Settings.Approval.Auto)
        assertTrue("    bash: allow\n" in auto && "- match: \"rm *\"\n      approval: prompt" in auto && "mcp__phone_url_open: allow" in auto)
        for (ordinary in listOf("git push*\"", "gh api *", "ssh *")) assertFalse(ordinary, "match: \"$ordinary" in auto)
        val ask = Environment.policy(Settings.Approval.Ask)
        assertFalse("allow" in ask)
        for (policy in listOf(auto, ask, Environment.policy(Settings.Approval.All))) assertTrue("commands: false" in policy)
    }

    @Test fun agyCallsShowOnlyWhatWouldHappen() {
        fun shown(json: String) = describeCall("title", plainInput(kotlinx.serialization.json.Json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject))
        assertEquals("rm a\ncwd: /b", shown("""{"CommandLine":"rm a","Cwd":"/b","WaitMsBeforeAsync":5000}"""))
        assertEquals("title\nurl: https://a.b", shown("""{"ServerName":"phone","ToolName":"url_open","Arguments":{"url":"https://a.b"}}"""))
        assertEquals("title\nurl: https://a.b", shown("""{"ServerName":"phone","ToolName":"url_open","Arguments":"{\"url\":\"https://a.b\"}"}"""))
        assertEquals("title\nToolName: x\nArguments: broken", shown("""{"ToolName":"x","Arguments":"broken"}"""))
    }
}
