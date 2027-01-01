package sh.omp.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sh.omp.app.acp.SessionInfo
import sh.omp.app.acp.agyCommand
import sh.omp.app.acp.agyToolKind
import sh.omp.app.acp.mergeSessions
import sh.omp.app.acp.ompCommand
import sh.omp.app.env.AgyManifest
import sh.omp.app.env.agySettings
import sh.omp.app.env.receive
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class AgyTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val sha = "ab".repeat(64)

    @Test
    fun manifestNeedsAVersionAnHttpsAddressAndASha512() {
        val good = """{"version":"1.6.5","url":"https://example.com/a.tar.gz","sha512":"${sha.uppercase()}","extra":1}"""
        assertEquals(AgyManifest("1.6.5", "https://example.com/a.tar.gz", sha), AgyManifest.parse(good))
        for (bad in listOf(
            "<html>", "[]", """{"version":"1","url":"https://e/a"}""",
            """{"version":"1","url":"http://e/a","sha512":"$sha"}""", """{"version":"1","url":"https://e/a","sha512":"abc"}""",
        )) assertNull(bad, AgyManifest.parse(bad))
    }

    @Test
    fun aDownloadWithTheWrongChecksumIsNotKept() {
        val bytes = "binary".toByteArray()
        val target = File(folder.root, "agy.tar.gz")
        assertThrows(IOException::class.java) { receive(bytes.inputStream(), target, sha) }
        assertFalse(target.exists())
        receive(bytes.inputStream(), target, MessageDigest.getInstance("SHA-512").digest(bytes).joinToString("") { "%02x".format(it) })
        assertEquals("binary", target.readText())
    }

    private fun session(id: String, at: String) = SessionInfo(id, "/p", id, at)

    @Test
    fun sessionsOfBothEnginesAreListedNewestFirst() {
        val omp = listOf(session("a", "2026-12-30T10:00:00.500Z"), session("b", "2026-12-28T10:00:00Z"))
        // The same clock in another zone: 09:00Z of the 30th.
        val agy = listOf(session("c", "2026-12-30T18:00:00+09:00"), session("d", "2026-12-29T00:00:00Z"))
        val merged = mergeSessions(listOf("omp" to omp, "agy" to agy))
        assertEquals(listOf("omp a", "agy c", "agy d", "omp b"), merged.map { "${it.first} ${it.second.id}" })
    }

    @Test
    fun ompAloneKeepsItsOwnOrder() {
        val omp = listOf(session("b", "2026-12-28T10:00:00Z"), session("a", "2026-12-30T10:00:00Z"))
        assertEquals(listOf("b", "a"), mergeSessions(listOf("omp" to omp, "agy" to emptyList())).map { it.second.id })
    }

    @Test
    fun onlyAllowingEverythingAddsTheSkipFlags() {
        assertEquals(
            listOf("/omp", "acp", "--approval-mode", "write", "--config", "/p.yml", "--trusted-extension", "/m.ts"),
            ompCommand("/omp", Settings.Approval.Auto, "/p.yml", "/m.ts"),
        )
        assertEquals("yolo", ompCommand("/omp", Settings.Approval.All, "/p.yml", "/m.ts")[3])
        assertEquals(listOf("/agy", "acp"), agyCommand("/agy", Settings.Approval.Auto))
        assertEquals(listOf("/agy", "acp"), agyCommand("/agy", Settings.Approval.Ask))
        assertEquals(listOf("/agy", "acp", "--dangerously-skip-permissions"), agyCommand("/agy", Settings.Approval.All))
    }

    private fun rules(approval: Settings.Approval, list: String) =
        Json.parseToJsonElement(agySettings(approval)).jsonObject.getValue("permissions").jsonObject[list]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()

    @Test
    fun agyAsksAboutWhatCannotBeUndoneAndAboutEveryCommandWhenToldTo() {
        val auto = rules(Settings.Approval.Auto, "ask")
        assertTrue("command(rm)" in auto && "command(omp collab)" in auto && "command(git push)" !in auto && "command(*)" !in auto && auto.none { it.startsWith("mcp") })
        val patterns = auto.filter { it.startsWith("command(regex:") }.map { Regex(it.removePrefix("command(regex:").removeSuffix(")")) }
        for (command in listOf("git push --force", "git push origin main -f", "gh api repos/a/b -X DELETE")) assertTrue(command, patterns.any { it.matches(command) })
        for (command in listOf("git push origin my-fix", "gh api user")) assertTrue(command, patterns.none { it.matches(command) })
        assertTrue("command(*)" in rules(Settings.Approval.Auto, "allow"))
        val ask = rules(Settings.Approval.Ask, "ask")
        assertTrue("command(*)" in ask && rules(Settings.Approval.Ask, "allow").none { it.startsWith("command") || it.startsWith("read_url") })
        assertTrue("mcp(phone/url_open)" in ask && "mcp(phone/package_install)" in ask && "mcp(phone/calendar_add)" in ask && "mcp(phone/service_call)" in ask)
    }

    @Test
    fun agySeesTheScreenOnlyWhenEveryCommandAsks() {
        assertNull(agyToolKind(Settings.Approval.Ask))
        for (approval in listOf(Settings.Approval.Auto, Settings.Approval.All)) assertEquals("noscreen", agyToolKind(approval))
    }
}
