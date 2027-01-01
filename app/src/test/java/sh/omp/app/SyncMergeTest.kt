package sh.omp.app

import java.time.Instant
import java.time.LocalDate
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.companion.Memory
import sh.omp.app.companion.Todo
import sh.omp.app.sync.Emptied
import sh.omp.app.sync.Item
import sh.omp.app.sync.Kind
import sh.omp.app.sync.MARKER_CONTENT
import sh.omp.app.sync.Merge
import sh.omp.app.sync.Refusal
import sh.omp.app.sync.hash
import sh.omp.app.sync.parse
import sh.omp.app.sync.serialize

private val NOW = Instant.parse("2026-12-31T12:00:00Z")
private val AT = Instant.parse("2026-12-30T10:00:00Z")

class SyncMergeTest {
    private fun note(id: String, text: String = id, at: Instant = AT) = "memories/$id.json" to Item.Note(Memory(id, text, at))

    private fun task(id: String, text: String = id, created: Instant = AT, done: Instant? = null) =
        "todos/$id.json" to Item.Task(Todo(id, text, null, created, done))

    private fun skill(name: String, text: String) = "skills/$name/SKILL.md" to Item.Written("when", text)

    private fun items(vararg items: Pair<String, Item>): Map<String, Item> = mapOf(*items)

    private fun merge(
        base: Map<String, Item>?, mine: Map<String, Item>, theirs: Map<String, Item>,
        frozen: Set<String> = emptySet(), refused: Map<String, Refusal> = emptyMap(), lost: Set<Kind> = emptySet(), crowdedOut: Set<String>? = null,
    ) = Merge(base, mine, theirs, frozen, refused, NOW, lost, crowdedOut)

    @Test
    fun theSideThatChangedAloneIsTaken() {
        val old = items(note("aaaa"), note("bbbb"), note("cccc"), note("dddd"), note("eeee"))
        val mine = old + note("aaaa", "mine") - "memories/bbbb.json" + note("ffff")
        val theirs = old + note("cccc", "theirs") - "memories/dddd.json" + note("gggg")
        val merged = merge(old, mine, theirs).merge()
        val expected = items(note("aaaa", "mine"), note("cccc", "theirs"), note("eeee"), note("ffff"), note("gggg"))
        assertEquals(expected, merged.local)
        assertEquals(expected, merged.remote)
        assertEquals(expected, merged.base)
    }

    @Test
    fun bothChangedTheNewerThenTheLaterTextWinsFromEitherSide() {
        val later = AT.plusSeconds(1)
        val old = items(note("aaaa"), note("bbbb"))
        for ((a, b) in listOf(note("aaaa", "z", AT) to note("aaaa", "a", later), note("aaaa", "a", later) to note("aaaa", "b", later))) {
            val one = merge(old, old + a, old + b).merge()
            val other = merge(old, old + b, old + a).merge()
            assertEquals(b.second, one.local[b.first])
            assertEquals(one.local, other.local)
        }
    }

    @Test
    fun aDoneTodoWinsOverAnOpenOneAndAChangeOverADeletion() {
        val old = items(task("aaaa"), task("bbbb"))
        val done = task("aaaa", done = NOW)
        val edited = task("aaaa", "edited", created = NOW)
        assertEquals(done.second, merge(old, old + done, old + edited).merge().local[done.first])
        assertEquals(done.second, merge(old, old + edited, old + done).merge().local[done.first])
        assertEquals(edited.second, merge(old, old - edited.first, old + edited).merge().remote[edited.first])
        assertEquals(edited.second, merge(old, old + edited, old - edited.first).merge().local[edited.first])
        assertEquals(setOf("todos/bbbb.json"), merge(old, old - edited.first, old - edited.first).merge().base.keys)
    }

    @Test
    fun withoutABaseNothingIsDeleted() {
        val mine = items(note("aaaa"), skill("own", "text"))
        val theirs = items(note("bbbb"))
        val merged = merge(null, mine, theirs).merge()
        assertEquals(mine + theirs, merged.local + skill("own", "text"))
        assertEquals(mine + theirs, merged.remote)
        // Reinstalled: this side is empty.
        val fresh = merge(null, emptyMap(), mine + theirs)
        assertTrue(fresh.emptied().isEmpty())
        val back = fresh.merge()
        assertEquals(theirs + note("aaaa"), back.local)
        assertEquals(mine + theirs, back.remote)
        // A skill from elsewhere waits for the user.
        assertEquals("skills/own/SKILL.md", back.waiting.single().path)
        // An empty repository takes what is here.
        assertEquals(mine, merge(null, mine, emptyMap()).merge().remote)
    }

    @Test
    fun aSideSuddenlyEmptyStopsAndAsks() {
        val old = items(note("aaaa"), note("bbbb"), task("cccc"))
        val here = merge(old, items(task("cccc")), old, lost = setOf(Kind.Memories))
        assertEquals(listOf(Emptied(Kind.Memories, here = true)), here.emptied())
        assertEquals(old, here.merge(setOf(Kind.Memories)).local)
        assertEquals(setOf("todos/cccc.json"), here.merge().remote.keys)
        // The user's own deletion, even of the last item, is not asked about.
        assertTrue(merge(old, emptyMap(), old).emptied().isEmpty())
        val there = merge(old, old, emptyMap())
        assertEquals(listOf(Emptied(Kind.Memories, here = false), Emptied(Kind.Todos, here = false)), there.emptied())
        assertEquals(old, there.merge(setOf(Kind.Memories, Kind.Todos)).remote)
        // Notes and to-dos count together.
        assertTrue(merge(old, old, items(task("cccc"))).emptied().isEmpty())
    }

    @Test
    fun theBytesAreThoseThePcSideWrites() {
        // Printed by memoryBytes, todoBytes, skillBytes and FORMAT_BYTES of pc/format.ts.
        fun pc(base64: String) = String(Base64.getDecoder().decode(base64), Charsets.UTF_8)
        val text = "a/b \"q\" \\ 한글 😀 \u0001\b\u000c\n\r\t\u001f\u007f\u2028 \ud800"
        assertEquals(pc("ewogICJmb3JtYXQiOiAxCn0K"), MARKER_CONTENT)
        assertEquals(
            pc("ewogICJpZCI6ICJhYmNkIiwKICAidGV4dCI6ICJhL2IgXCJxXCIgXFwg7ZWc6riAIPCfmIAgXHUwMDAxXGJcZlxuXHJcdFx1MDAxZn/igKggXHVkODAwIiwKICAiYXQiOiAiMjAyNi0xMi0zMFQxMDowMDowMFoiCn0K"),
            serialize("memories/abcd.json", Item.Note(Memory("abcd", text, AT))),
        )
        assertEquals(
            pc("ewogICJpZCI6ICJhYmNkIiwKICAidGV4dCI6ICJ0IiwKICAiZHVlIjogbnVsbCwKICAiY3JlYXRlZCI6ICIyMDI2LTEyLTMwVDEwOjAwOjAwWiIsCiAgImRvbmUiOiAiMjAyNi0xMi0zMVQwMDowMDowMFoiCn0K"),
            serialize("todos/abcd.json", Item.Task(Todo("abcd", "t", null, AT, Instant.parse("2026-12-31T00:00:00Z")))),
        )
        val skill = pc("LS0tCm5hbWU6ICJvd24iCmRlc2NyaXB0aW9uOiAic2F5IFwiYS9iXCIg7ZWcIgotLS0KCkJvZHkuCg==")
        assertEquals(skill, serialize("skills/own/SKILL.md", Item.Written("say \"a/b\" 한", "Body.")))
        assertEquals(Item.Written("say \"a/b\" 한", "Body."), parse("skills/own/SKILL.md", skill))
        // The PC writes times with milliseconds and drops other keys.
        val written = "{\"id\": \"abcd\", \"text\": \"abcd\", \"at\": \"2026-12-30T10:00:00.000Z\", \"more\": 1}"
        assertEquals(note("abcd").second, parse("memories/abcd.json", written))
    }

    @Test
    fun whatTheLimitOrAgeDroppedIsNotDeletedFromTheRepository() {
        val old = note("old1", at = AT.minusSeconds(100))
        val full = items(*Array(200) { note("n%04d".format(it), at = AT.plusSeconds(it.toLong())) })
        val aged = task("gone", done = NOW.minusSeconds(8 * 86_400))
        val base = full + old + aged
        val merged = merge(base, full, base).merge()
        assertEquals(base.keys, merged.remote.keys)
        assertEquals(base.keys, merged.base.keys)
        // With room left it is the user's deletion.
        val fewer = full - "memories/n0000.json"
        assertNull(merge(full, fewer, full).merge().remote["memories/n0000.json"])
        // Once it is known what had to make room, neither room left nor age says otherwise.
        val known = merge(full + old, fewer, full + old, crowdedOut = setOf(old.first)).merge()
        assertEquals((fewer + old).keys, known.remote.keys)
        assertNull(merge(full + old, full, full + old, crowdedOut = emptySet()).merge().remote[old.first])
    }

    @Test
    fun skillsFromElsewhereWaitAndARefusalIsRemembered() {
        val old = items(skill("one", "old"), skill("two", "old"))
        val changed = skill("one", "theirs")
        for (theirs in listOf(old + changed, old - changed.first)) {
            val merged = merge(old, old, theirs).merge()
            assertEquals(old, merged.local)
            assertEquals(theirs, merged.remote)
            assertEquals(old, merged.base)
            assertEquals(theirs[changed.first], merged.waiting.single().theirs)
        }
        // Both changed: mine stays in use, theirs is asked about.
        val mine = skill("one", "mine")
        val both = merge(old, old + mine, old + changed).merge()
        assertEquals(mine.second, both.local[mine.first])
        assertEquals(changed.second, both.remote[mine.first])
        assertEquals(changed.second, both.waiting.single().theirs)

        val refused = mapOf(changed.first to Refusal(hash(changed.first, changed.second), hash(mine.first, mine.second)))
        val quiet = merge(old, old + mine, old + changed, refused = refused).merge()
        assertTrue(quiet.waiting.isEmpty())
        assertEquals(changed.second, quiet.remote[mine.first])
        // Changed here after seeing theirs: this one is sent.
        val edited = skill("one", "edited")
        assertEquals(edited.second, merge(old, old + edited, old + changed, refused = refused).merge().remote[mine.first])
        // Theirs changed again: asked again.
        assertEquals(1, merge(old, old + mine, old + skill("one", "other"), refused = refused).merge().waiting.size)
    }

    @Test
    fun aSecretIsHeldBackAndSentOnceItIsGone() {
        val secret = note("aaaa", "password: hunter2")
        val merged = merge(emptyMap(), items(secret, note("bbbb")), emptyMap()).merge()
        assertEquals(listOf(secret.first), merged.held)
        assertEquals(setOf("memories/bbbb.json"), merged.remote.keys)
        assertEquals(setOf("memories/bbbb.json"), merged.base.keys)
        assertEquals(secret.second, merged.local[secret.first])
        // An edit that adds a secret leaves the repository's text alone.
        val old = items(note("aaaa"))
        val edit = merge(old, items(secret), old).merge()
        assertEquals(old, edit.remote)
        assertEquals(old, edit.base)
        val skillHeld = merge(emptyMap(), items(skill("own", "token: abcd1234efgh")), emptyMap()).merge()
        assertEquals(1, skillHeld.held.size)
        assertTrue(skillHeld.remote.isEmpty())
    }

    @Test
    fun anUnreadablePathIsLeftAloneOnBothSides() {
        val old = items(note("aaaa"), note("bbbb"))
        val merged = merge(old, old + note("aaaa", "mine"), old - "memories/aaaa.json", frozen = setOf("memories/aaaa.json")).merge()
        assertEquals(setOf("memories/bbbb.json"), merged.remote.keys)
        assertEquals(old, merged.base)
    }

    @Test
    fun theFilesAreExactlyAsTheContractSays() {
        val todo = "todos/abcd.json" to Item.Task(Todo("abcd", "say \"hi\"", LocalDate.parse("2027-01-02"), AT, null))
        val written = "{\n  \"id\": \"abcd\",\n  \"text\": \"say \\\"hi\\\"\",\n  \"due\": \"2027-01-02\",\n  \"created\": \"2026-12-30T10:00:00Z\",\n  \"done\": null\n}\n"
        assertEquals(written, serialize(todo.first, todo.second))
        assertEquals(todo.second, parse(todo.first, written))
        val own = skill("own", "Body.")
        assertEquals("---\nname: \"own\"\ndescription: \"when\"\n---\n\nBody.\n", serialize(own.first, own.second))
        assertEquals(own.second, parse(own.first, serialize(own.first, own.second)))
    }

    @Test
    fun itemsOutsideTheFormatAreRefused() {
        val good = serialize("memories/abcd.json", note("abcd").second)
        assertNull(parse("memories/efgh.json", good))
        assertNull(parse("memories/abcd.json", good.replace("10:00:00Z", "10:00:00+09:00")))
        assertNull(parse("memories/abcd.json", serialize("memories/abcd.json", note("abcd", "x".repeat(501)).second)))
        assertNull(parse("skills/own/SKILL.md", serialize("skills/other/SKILL.md", skill("other", "b").second)))
        assertNull(parse("skills/own/SKILL.md", serialize("skills/own/SKILL.md", skill("own", "x".repeat(4001)).second)))
        assertNull(parse("memories/abcd.json", "not json"))
    }
}
