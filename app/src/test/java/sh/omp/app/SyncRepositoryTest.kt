package sh.omp.app

import java.io.File
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sh.omp.app.companion.BuiltinSkill
import sh.omp.app.companion.Memories
import sh.omp.app.companion.Skills
import sh.omp.app.companion.Todos
import sh.omp.app.sync.Git
import sh.omp.app.sync.Outcome
import sh.omp.app.sync.Privacy
import sh.omp.app.sync.Problem
import sh.omp.app.sync.Stores
import sh.omp.app.sync.SyncStateFile
import sh.omp.app.sync.Syncer
import sh.omp.app.sync.privacyOf
import sh.omp.app.sync.problemOf
import sh.omp.app.sync.repositoryOf
import sh.omp.app.sync.sshCommand

/** Two devices against a bare repository in a temporary folder, with the git of this machine. */
class SyncRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var remote: File
    private var clock = Instant.parse("2026-12-31T10:00:00Z")
    private var privacy = Privacy.Private
    private val commands = ArrayList<List<String>>()
    private var beforePush: () -> Unit = {}

    private fun tick() = clock.also { clock = it.plusSeconds(1) }

    @Before
    fun repository() {
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        remote = folder.newFolder("remote.git")
        git("init", "--bare", "--quiet", "--initial-branch=main")
    }

    private fun git(vararg arguments: String, input: String = ""): String {
        val process = ProcessBuilder(listOf("git", "--git-dir=${remote.path}") + arguments).redirectErrorStream(true).start()
        process.outputStream.use { it.write(input.toByteArray()) }
        val out = process.inputStream.readBytes().decodeToString()
        assertEquals(out, 0, process.waitFor())
        return out.trim()
    }

    private fun files() = git("ls-tree", "-r", "--name-only", "main").lines()

    private fun show(path: String) = git("cat-file", "blob", "main:$path")

    /** Writes a file, with any [mode], to the remote as another device would. */
    private fun plant(path: String, content: String, mode: String = "100644") {
        val sha = git("hash-object", "-w", "--stdin", input = content)
        val index = File(folder.root, "plant-index")
        fun indexed(vararg arguments: String): String {
            val process = ProcessBuilder(listOf("git", "--git-dir=${remote.path}", "-c", "user.name=t", "-c", "user.email=t@t") + arguments)
                .redirectErrorStream(true).apply { environment()["GIT_INDEX_FILE"] = index.path }.start()
            val out = process.inputStream.readBytes().decodeToString()
            assertEquals(out, 0, process.waitFor())
            return out.trim()
        }
        val head = runCatching { git("rev-parse", "--verify", "--quiet", "main") }.getOrNull()
        if (head == null) indexed("read-tree", "--empty") else indexed("read-tree", head)
        indexed("update-index", "--add", "--cacheinfo", "$mode,$sha,$path")
        val commit = indexed(*(listOf("commit-tree", indexed("write-tree"), "-m", "plant") + if (head == null) emptyList() else listOf("-p", head)).toTypedArray())
        git("update-ref", "refs/heads/main", commit)
    }

    private inner class Device(name: String) {
        val root: File = folder.newFolder(name)
        var memories = Memories(File(root, "memories.json"), ::tick)
        var todos = Todos(File(root, "todos.json"), ::tick)
        val skills = Skills(File(root, "skills.json"), listOf(BuiltinSkill("briefing", "News", "Base.")), File(root, "home"))
        val state = SyncStateFile(File(root, "state.json"))

        val stores get() = Stores(memories, todos, skills)

        fun syncer() = Syncer(
            Git("git", File(root, "git").apply { mkdirs() }, remote.path, emptyMap(), { command, directory, _ ->
                commands += command
                if ("push" in command) beforePush.also { beforePush = {} }()
                ProcessBuilder(command).directory(directory)
            }, protocols = "file"),
            stores, state, { privacy }, ::tick,
        )

        fun sync(restore: Boolean? = null) = syncer().run(restore)
        fun answer(save: Boolean) = syncer().answer(state.load().waiting.single(), save)
        fun texts() = memories.all.value.map { it.text }.toSet()
    }

    @Test
    fun twoDevicesEditAndAgree() {
        val phone = Device("phone")
        val tablet = Device("tablet")
        val first = phone.memories.add("likes tea")
        phone.todos.add("buy milk")
        assertEquals(Outcome.Done, phone.sync())
        tablet.memories.add("lives in Seoul")
        assertEquals(Outcome.Done, tablet.sync())
        assertEquals(setOf("likes tea", "lives in Seoul"), tablet.texts())
        assertEquals(first.id, tablet.memories.all.value.first().id)

        // Each changes something while the other is away; the push of one lands between fetch and push of the other.
        tablet.memories.remove(first.id)
        tablet.todos.done(tablet.todos.open().single().id)
        phone.memories.add("has a cat")
        beforePush = { assertEquals(Outcome.Done, tablet.sync()) }
        assertEquals(Outcome.Done, phone.sync())
        assertEquals(setOf("lives in Seoul", "has a cat"), phone.texts())
        assertTrue(phone.todos.open().isEmpty())
        assertEquals(Outcome.Done, tablet.sync())
        assertEquals(phone.texts(), tablet.texts())
        // Nothing to say: no new commit.
        val head = git("rev-parse", "main")
        assertEquals(Outcome.Done, phone.sync())
        assertEquals(head, git("rev-parse", "main"))
        assertTrue(commands.filter { "push" in it }.none { push -> push.any { it == "-f" || it.startsWith("--force") || it.startsWith("+") } })
    }

    @Test
    fun whatChangesDuringARunIsSeenAsStillToBeSent() {
        val phone = Device("phone")
        val first = phone.memories.add("first")
        val quiet = phone.syncer()
        assertEquals(Outcome.Done, quiet.run())
        assertEquals(phone.stores.items(), quiet.left)

        phone.memories.add("second")
        beforePush = { phone.memories.remove(first.id) }
        val busy = phone.syncer()
        assertEquals(Outcome.Done, busy.run())
        assertEquals(setOf("second"), phone.texts())
        assertFalse(phone.stores.items() == busy.left)
        assertEquals(Outcome.Done, phone.sync())
        assertFalse(files().any { first.id in it })
    }

    @Test
    fun whatHadToMakeRoomIsNotSeenAsAChange() {
        val phone = Device("phone")
        val oldest = phone.memories.add("oldest")
        assertEquals(Outcome.Done, phone.sync())
        repeat(200) { phone.memories.add("$it") }
        assertFalse("oldest" in phone.texts())
        phone.syncer().run()
        val next = phone.syncer()
        assertEquals(Outcome.Done, next.run())
        assertEquals(phone.stores.items(), next.left)
        assertTrue(files().any { oldest.id in it })
    }

    @Test
    fun skillsWaitForThePressOnEachDevice() {
        val phone = Device("phone")
        val tablet = Device("tablet")
        phone.skills.save("trip", "Trips", "Pack light.")
        phone.skills.save("briefing", "", "Weather first.")
        assertEquals(Outcome.Done, phone.sync())
        assertEquals(setOf("omp-sync.json", "skill-changes/briefing.md", "skills/trip/SKILL.md"), files().toSet())
        assertEquals("Weather first.", show("skill-changes/briefing.md"))
        phone.skills.remove("briefing")
        assertEquals(Outcome.Done, phone.sync())

        assertEquals(Outcome.Done, tablet.sync())
        assertNull(tablet.skills.find("trip"))
        tablet.answer(save = true)
        assertEquals("Pack light.", tablet.skills.find("trip")!!.text)

        phone.skills.save("trip", "Trips", "Pack two bags.")
        phone.sync()
        tablet.sync()
        assertEquals("Pack light.", tablet.skills.find("trip")!!.text)
        tablet.answer(save = false)
        tablet.sync()
        assertTrue(tablet.state.load().waiting.isEmpty())
        assertTrue("Pack two bags." in show("skills/trip/SKILL.md"))
    }

    @Test
    fun aReinstalledDeviceGetsEverythingBack() {
        val phone = Device("phone")
        phone.memories.add("one")
        phone.memories.add("two")
        phone.sync()
        val again = Device("again")
        assertEquals(Outcome.Done, again.sync())
        assertEquals(setOf("one", "two"), again.texts())
        assertEquals(3, files().size)
    }

    @Test
    fun allGoneStopsUntilTheUserSays() {
        val phone = Device("phone")
        phone.memories.add("one")
        phone.memories.add("two")
        phone.sync()
        File(phone.root, "memories.json").delete()
        phone.memories = Memories(File(phone.root, "memories.json"), ::tick)
        assertTrue(phone.sync() is Outcome.Ask)
        assertEquals(3, files().size)
        assertEquals(Outcome.Done, phone.sync(restore = true))
        assertEquals(setOf("one", "two"), phone.texts())
    }

    @Test
    fun linksAndOddFilesAreSkippedAndKept() {
        plant("omp-sync.json", "{\"format\": 1}\n")
        plant("memories/link1.json", "/etc/passwd", "120000")
        plant("memories/broke.json", "nonsense")
        plant("memories/large.json", "x".repeat(70_000))
        plant("notes/readme.txt", "mine")
        val phone = Device("phone")
        phone.memories.add("one")
        assertEquals(Outcome.Done, phone.sync())
        assertEquals(setOf("one"), phone.texts())
        assertEquals(3, phone.state.load().skipped)
        assertTrue(files().containsAll(listOf("memories/link1.json", "memories/broke.json", "memories/large.json", "notes/readme.txt")))
        assertTrue(git("ls-tree", "main", "memories/link1.json").startsWith("120000"))
    }

    @Test
    fun aNoteWhoseFileBreaksStaysHereAndComesBack() {
        val phone = Device("phone")
        val note = phone.memories.add("one")
        phone.memories.add("two")
        phone.todos.add("milk")
        phone.sync()
        val path = "memories/${note.id}.json"
        val whole = show(path) + "\n"
        plant(path, "{ broken")
        assertEquals(Outcome.Done, phone.sync())
        assertEquals(setOf("one", "two"), phone.texts())
        assertEquals("{ broken", show(path))
        plant(path, whole)
        assertEquals(Outcome.Done, phone.sync())
        assertEquals(setOf("one", "two"), phone.texts())
        assertTrue(path in files())
    }

    @Test
    fun whatHadNoRoomOutlivesALaterDeletion() {
        val phone = Device("phone")
        val tablet = Device("tablet")
        repeat(150) { phone.memories.add("phone $it") }
        repeat(100) { tablet.memories.add("tablet $it") }
        phone.sync()
        tablet.sync()
        phone.sync()
        assertEquals(200, phone.memories.all.value.size)
        val notes = files().count { it.startsWith("memories/") }
        assertEquals(250, notes)

        // One less here is one less there, also after a restart of the app.
        phone.memories = Memories(File(phone.root, "memories.json"), ::tick)
        val gone = phone.memories.all.value.last().id
        phone.memories.remove(gone)
        assertEquals(Outcome.Done, phone.sync())
        assertEquals(notes - 1, files().count { it.startsWith("memories/") })
        assertFalse("memories/$gone.json" in files())

        // The oldest was deleted by the user, and only then another took the place.
        val oldest = phone.memories.all.value.first().id
        phone.memories.remove(oldest)
        phone.memories.add("new")
        assertEquals(Outcome.Done, phone.sync())
        assertFalse("memories/$oldest.json" in files())
        assertEquals(notes - 1, files().count { it.startsWith("memories/") })
    }

    @Test
    fun aLinkWhereAFolderBelongsStopsEverything() {
        plant("memories", "/tmp", "120000")
        val phone = Device("phone")
        phone.memories.add("one")
        assertEquals(Outcome.Unreadable, phone.sync())
        assertEquals(listOf("memories"), files())
    }

    @Test
    fun aNewerFormatChangesNothing() {
        plant("omp-sync.json", "{\"format\": 2}\n")
        val head = git("rev-parse", "main")
        val phone = Device("phone")
        phone.memories.add("one")
        assertEquals(Outcome.Newer, phone.sync())
        assertEquals(head, git("rev-parse", "main"))
        assertNull(phone.state.load().base)
    }

    @Test
    fun nothingIsSentUnlessTheRepositoryIsPrivate() {
        val phone = Device("phone")
        phone.memories.add("one")
        privacy = Privacy.Public
        assertEquals(Outcome.Public, phone.sync())
        privacy = Privacy.Private
        phone.sync()
        // Made public later: checked again before the push.
        val head = git("rev-parse", "main")
        phone.memories.add("two")
        for ((now, outcome) in listOf(Privacy.Public to Outcome.Public, Privacy.Unknown to Outcome.Unchecked)) {
            privacy = now
            assertEquals(outcome, phone.sync())
            assertEquals(head, git("rev-parse", "main"))
        }
        assertEquals(Privacy.Private, privacyOf(404))
        assertEquals(Privacy.Public, privacyOf(200))
        assertEquals(Privacy.Unknown, privacyOf(403))
        assertEquals(Privacy.Unknown, privacyOf(301))
    }

    @Test
    fun whatWasFetchedStaysAppliedWhenThePushIsRefused() {
        val phone = Device("phone")
        val tablet = Device("tablet")
        val first = phone.memories.add("one")
        phone.sync()
        tablet.sync()
        tablet.memories.add("two")
        tablet.sync()
        phone.memories.add("three")
        privacy = Privacy.Unknown
        assertEquals(Outcome.Unchecked, phone.sync())
        assertEquals(setOf("one", "two", "three"), phone.texts())
        // Deleting what was just received is a deletion, and what was never sent is still sent.
        phone.memories.remove(first.id)
        privacy = Privacy.Private
        assertEquals(Outcome.Done, phone.sync())
        tablet.sync()
        assertEquals(setOf("two", "three"), tablet.texts())
    }

    @Test
    fun whatGitsOwnConfigSaysDoesNotCount() {
        val phone = Device("phone")
        phone.memories.add("one")
        phone.sync()
        val elsewhere = folder.newFolder("elsewhere.git")
        File(phone.root, "git/repository.git/config").appendText("\n[url \"${elsewhere.invariantSeparatorsPath}\"]\n\tinsteadOf = ${remote.invariantSeparatorsPath}\n")
        phone.memories.add("two")
        assertEquals(Outcome.Done, phone.sync())
        assertEquals(3, files().size)
        assertTrue(elsewhere.list()!!.isEmpty())
    }

    @Test
    fun addressesAndSshOptions() {
        for (input in listOf("me/notes", "https://github.com/me/notes", "https://github.com/me/notes.git/", "git@github.com:me/notes.git", " github.com/me/notes ")) {
            assertEquals(input, "me/notes", repositoryOf(input))
        }
        for (input in listOf("", "notes", "me/..", "me/a b", "https://example.com/me/notes", "me/notes/settings", "-o/x", "me/notes;rm")) {
            assertNull(input, repositoryOf(input))
        }
        val ssh = sshCommand("/u/ssh", File("key"), File("hosts"))
        for (option in listOf("-F /dev/null", "IdentitiesOnly=yes", "IdentityAgent=none", "StrictHostKeyChecking=yes", "BatchMode=yes", "ConnectTimeout=")) {
            assertTrue(option, option in ssh)
        }
        assertFalse("accept-new" in ssh)
        assertEquals(Problem.Kind.ReadOnly, problemOf("git push: ERROR: The key you are authenticating with has been marked as read only.").kind)
        assertEquals(Problem.Kind.Access, problemOf("git ls-remote: git@github.com: Permission denied (publickey).").kind)
    }
}
