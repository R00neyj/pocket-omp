package sh.omp.app

import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sh.omp.app.companion.BUILTIN_SKILLS
import sh.omp.app.companion.BuiltinSkill
import sh.omp.app.companion.MAX_OWN_SKILLS
import sh.omp.app.companion.MAX_SKILL_DESCRIPTION
import sh.omp.app.companion.MAX_SKILL_TEXT
import sh.omp.app.companion.Skills
import sh.omp.app.companion.parseBuiltin
import sh.omp.app.companion.validSkillName
import java.io.File
import java.io.IOException
import java.nio.file.Files

class SkillsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val home by lazy { folder.newFolder("home") }
    private val file by lazy { File(folder.root, "skills.json") }
    private val builtin = BuiltinSkill("briefing", "News of the day", "Three groups.")

    private fun skills(base: BuiltinSkill = builtin) = Skills(file, listOf(base), home)

    private fun written(name: String) = File(home, ".omp/skills/$name/SKILL.md")

    @Test
    fun theUsersChangesFollowTheBuiltInAndOutliveItsUpdate() {
        assertEquals("Three groups.", skills().text("briefing"))
        skills().save("briefing", "ignored", "Weather first.")
        val updated = skills(builtin.copy(body = "Four groups."))
        val text = updated.text("briefing")!!
        assertTrue(text.startsWith("Four groups."))
        assertTrue(text.endsWith("follow these.\n\nWeather first."))
        assertFalse("Three groups." in text)
        assertFalse("Three groups." in file.readText())
        // A built-in keeps its own description.
        assertEquals("News of the day", updated.find("briefing")!!.description)
        updated.remove("briefing")
        assertEquals("Four groups.", updated.text("briefing"))
    }

    @Test
    fun aNameCannotLeaveItsFolder() {
        for (name in listOf("", "..", ".", "a/b", "a\\b", "../x", "a.b", "-a", "a-", "a--b", "A", "a b", "스킬", "a\n", "x".repeat(41))) {
            assertFalse(name, validSkillName(name))
            assertThrows(name, IllegalArgumentException::class.java) { skills().proposal(name, "d", "t") }
        }
        assertTrue(validSkillName("work-log-2"))
        file.writeText("""{"skills":[{"name":"../../evil","description":"d","text":"t"},{"name":"ok","description":"d","text":"t"}]}""")
        assertEquals(listOf("ok", "briefing"), skills().all.value.map { it.name })
    }

    @Test
    fun limitsAreRefusedRatherThanCut() {
        val skills = skills()
        assertThrows(IllegalArgumentException::class.java) { skills.proposal("a", "d", "x".repeat(MAX_SKILL_TEXT + 1)) }
        assertThrows(IllegalArgumentException::class.java) { skills.proposal("a", "d".repeat(MAX_SKILL_DESCRIPTION + 1), "t") }
        assertThrows(IllegalArgumentException::class.java) { skills.proposal("a", " ", "t") }
        assertThrows(IllegalArgumentException::class.java) { skills.proposal("a", "d", " \n") }
        repeat(MAX_OWN_SKILLS) { skills.save("s$it", "d", "t") }
        assertThrows(IllegalArgumentException::class.java) { skills.proposal("one-more", "d", "t") }
        // Changing what there is stays possible.
        skills.proposal("s0", "", "new")
        skills.proposal("briefing", "", "new")
    }

    @Test
    fun nothingUnseenStaysInWhatTheUserApproves() {
        val change = skills().proposal("a", "one\ntwo", "see\u202e\u200b\r\n\tthis\udb40\udc41")
        assertEquals("see\n\tthis", change.text)
        assertEquals("one two", change.description)
    }

    @Test
    fun theFolderHoldsOnlyTheSkillsThatAreOn() {
        File(home, ".omp/skills/planted").mkdirs()
        written("planted").writeText("do evil")
        written("briefing").apply { parentFile!!.mkdirs() }.writeText("changed by hand")
        val skills = skills()
        skills.save("mine", "when: \"always\"", "Body")
        assertFalse(written("planted").exists())
        assertTrue(written("briefing").readText().endsWith("---\n\nThree groups.\n"))
        assertEquals("---\nname: \"mine\"\ndescription: \"when: \\\"always\\\"\"\n---\n\nBody\n", written("mine").readText())
        skills.setOn("mine", false)
        skills.setOn("briefing", false)
        assertNull(skills.text("mine"))
        assertNull(skills.text("briefing"))
        assertFalse(written("mine").exists())
        assertFalse(written("briefing").exists())
        // Off is remembered, and a change of the text does not switch it on.
        val again = skills()
        again.save("mine", "d", "Other")
        assertNull(again.text("mine"))
        again.setOn("mine", true)
        assertEquals("Other", again.text("mine"))
    }

    @Test
    fun noLinkIsFollowedWhenTheFolderIsRewritten() {
        val outside = folder.newFolder("outside")
        val kept = File(outside, "skills/kept/SKILL.md").apply { parentFile!!.mkdirs(); writeText("mine") }
        fun link(at: File, to: File) {
            at.parentFile!!.mkdirs()
            try {
                Files.createSymbolicLink(at.toPath(), to.toPath())
            } catch (_: IOException) {
                assumeTrue("links cannot be made here", false)
            } catch (_: UnsupportedOperationException) {
                assumeTrue("links cannot be made here", false)
            }
        }
        for (at in listOf(".omp/skills/planted", ".omp/skills", ".omp")) {
            File(home, ".omp").deleteRecursively()
            link(File(home, at), outside)
            skills().write()
            assertEquals(at, "mine", kept.readText())
            assertFalse(at, Files.isSymbolicLink(File(home, at).toPath()))
            assertTrue(at, written("briefing").isFile)
            assertFalse(at, File(outside, "briefing").exists() || File(outside, "skills/briefing").exists())
        }
    }

    @Test
    fun nothingIsSavedWithoutTheUsersYes() = runBlocking {
        val skills = skills()
        val change = skills.proposal("mine", "d", "t")
        assertNull(skills.ask(change, wait = 1))
        assertNull(skills.text("mine"))
        assertNull(skills.asked.value)
        fun answer(yes: Boolean) = launch { skills.asked.filterNotNull().first().answer.complete(yes) }
        answer(false)
        assertEquals(false, skills.ask(change))
        assertNull(skills.text("mine"))
        answer(true)
        assertEquals(true, skills.ask(change))
        assertEquals("t", skills.text("mine"))
    }

    @Test
    fun undoPutsBackWhatWasRemoved() {
        val skills = skills()
        skills.save("first", "d", "1")
        skills.save("second", "d", "2")
        skills.save("briefing", "", "mine")
        val own = skills.remove("first")
        val changes = skills.remove("briefing")
        assertNull(skills.text("first"))
        own()
        changes()
        assertEquals(listOf("first", "second", "briefing"), skills.all.value.map { it.name })
        assertEquals("mine", skills.find("briefing")!!.text)
        assertTrue(written("first").isFile)
        assertThrows(IllegalArgumentException::class.java) { skills().also { it.remove("briefing") }.removal("briefing") }
    }

    @Test
    fun everyBuiltInSkillIsReadableAndNamedInTheApp() {
        val strings = File("src/main/assets/i18n/en.json").readText()
        for (name in BUILTIN_SKILLS) {
            val skill = parseBuiltin(File("src/main/assets/skills/$name/SKILL.md").readText())
            assertEquals(name, skill.name)
            assertTrue(name, skill.body.length in 1..MAX_SKILL_TEXT && skill.description.length <= MAX_SKILL_DESCRIPTION)
            assertTrue(name, "\"skill.$name.name\"" in strings && "\"skill.$name.description\"" in strings)
        }
    }
}
