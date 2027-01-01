package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sh.omp.app.acp.Deed
import sh.omp.app.acp.deleteSessionFiles
import sh.omp.app.acp.deleted
import sh.omp.app.acp.Diff
import sh.omp.app.acp.Entry
import sh.omp.app.acp.Fingerprint
import sh.omp.app.acp.losesNothing
import sh.omp.app.acp.question
import sh.omp.app.acp.unchanged
import sh.omp.app.acp.written
import sh.omp.app.i18n.Languages
import java.io.File

class AskingTest {
    @get:Rule val folder = TemporaryFolder()

    private fun temporary(command: String, real: (String) -> String? = { it.trimEnd('/') }) = losesNothing(command, "/f", listOf("/f/p/tmp", "/f/h/tmp"), real)

    @Test
    fun cleaningUpTemporaryFilesIsNotAsked() {
        for (command in listOf(
            "rm -rf /f/p/tmp/clone", "rm -rf \"/f/h/tmp/clone\" 2>/dev/null", "rm -f /f/p/tmp/build*.txt", "rm -rf /f/p/tmp/clone/",
            "git clone https://a.b/c /f/p/tmp/clone && ls /f/p/tmp/clone; rm -rf /f/p/tmp/clone",
            "d=\$(mktemp -d)\ncd \"\$d\" && node test.js\nrm -rf \"\$d\"", "f=\$(mktemp /f/p/tmp/x.XXXXXX); echo hi; rm -- \"\${f}\"",
        )) assertTrue(command, temporary(command))
    }

    @Test
    fun anythingElseIsStillAsked() {
        for (command in listOf(
            "ls", "rm -rf build", "rm -rf /f/p/tmp", "rm -rf /f/p/tmp/", "rm -rf /f/p/tmp/*", "rm -rf /f/p/tmp/../usr", "rm -rf /f/p/tmpfoo", "rm -rf /f/p/tmp/clone /f/h/projects",
            "rm -rf \$d", "d=\$(mktemp -d); rm -rf \"\$d/../x\"", "d=\$(mktemp -d); d=/f/h; rm -rf \$d", "rm -rf \$d; d=\$(mktemp -d)", "d=\$(mktemp -d); read d; rm -rf \$d",
            "d=@made; rm -rf \$d", "rm -rf \$(cat list)", "rm -rf `cat list`", "rm -rf /f/p/tmp/abc && git push -f",
            "rm -rf /f/p/tmp/abc; for i in *; do rm \$i; done", "ln -s /f/h/projects /f/p/tmp/abc; rm -rf /f/p/tmp/abc/x", "cat <<E\nrm -rf /f/p/tmp/abc\nE",
            "sh -c 'rm -rf ~'; rm /f/p/tmp/abc", "rm -rf /f/p/tmp/abc/*/x", ". ./env; rm -rf /f/p/tmp/abc", "rm -rf /f/p/tmp/abc || rm -rf \"unclosed", "rm -rf /f/p/tmp/b*",
            // The shell keeps its variables between calls, so they may have changed.
            "rm -rf \"\$TMPDIR/build\"", "rm -rf ~/tmp/abc", "rm -rf '~/tmp/abc'", "rm -rf \\~/tmp/abc", "d=\$(mktemp -d); rm -rf '\$d'",
            "mv /f/h/projects/app /f/h/tmp/app; rm -rf /f/h/tmp/app", "d=\$(mktemp -d); d+=/../../h; rm -rf \"\$d\"", "d=\$(mktemp -d); d[0]=/f/h; rm -rf \"\$d\"",
            "[ -n \"\$d\" ] || d=\$(mktemp -d); rm -rf \"\$d\"", "PWD=\$(mktemp -d); cd /f/h; rm -rf \"\$PWD\"", "rm -rf \"/f/p/tmp/.\\\n./bin\"", "rm -rf /f/p/tmp/abc # " + "x".repeat(5000),
        )) assertFalse(command, temporary(command))
        // A wildcard may stand for a link, which the slash follows.
        for (command in listOf("rm -rf /f/p/tmp/abc*/", "rm -rf /f/p/tmp/clone/node*/")) assertFalse(command, temporary(command))
        // Links that lead out: inside the folder, the folder itself, and what a slash at the end follows.
        assertFalse(temporary("rm -rf /f/p/tmp/link/x") { if (it == "/f/p/tmp/link") "/f/h/projects" else it })
        assertFalse(temporary("rm -rf /f/h/tmp/app") { it.replaceFirst("/f/h/tmp", "/f/h/projects") })
        assertFalse(temporary("rm -rf /f/h/tmp/app/") { if (it == "/f/h/tmp/app/") "/f/h/projects/app" else it.trimEnd('/') })
    }

    @Test
    fun aFileTheConversationStillHasIsNotAsked() {
        fun asked(command: String) = !losesNothing(command, "/f", listOf("/f/p/tmp"), { it.trimEnd('/') }, "/f/h/app") { it == "/f/h/app/try.py" }
        for (command in listOf("rm try.py", "python try.py && rm -f try.py", "rm /f/h/app/try.py", "cd src; rm /f/h/app/try.py", "rm try.py /f/p/tmp/out.txt")) assertFalse(command, asked(command))
        for (command in listOf("rm main.py", "rm try.py main.py", "cd src && rm try.py", "rm *.py", "rm ~/try.py", "rm \$f", "rm try.py/", "mv main.py try.py; rm try.py", "rm try.py; git push -f")) assertTrue(command, asked(command))
    }

    @Test
    fun aFileChangedSinceIsNotTheOneWritten() {
        val file = folder.newFile("try.py").apply { writeText("print(1)") }
        val calls = listOf("print(0)", "print(1)").map { Entry.Tool("a", "", "edit", "completed", diffs = listOf(Diff(file.path, null, it))) }
        assertTrue(unchanged(file.path, written(calls)))
        assertFalse(unchanged(file.path, written(calls.take(1))))
        assertFalse(unchanged(file.path, written(calls.map { it.copy(status = "failed") })))
        val whole = Entry.Tool("b", "", "edit", "completed", path = file.path, wrote = Fingerprint.of("print(1)"))
        assertTrue(unchanged(file.path, written(calls.take(1) + whole)))
        file.writeText("print(2)")
        assertFalse(unchanged(file.path, written(calls)))
        assertFalse(unchanged(folder.root.path, written(calls)))
    }

    @Test
    fun theSentenceNamesWhatIsDeleted() {
        assertEquals(listOf("build", "my dir", "*.log"), deleted("rm -rf build 'my dir' && ls\nrm *.log"))
        assertEquals(listOf("-x"), deleted("rm -f -- -x"))
        assertEquals(listOf("/p/app/*", "/x"), deleted("cd /p/app && rm -rf * /x"))
        assertEquals(listOf("/other/a"), deleted("rm a", "/other"))
        assertEquals(6, deleted("rm a b c d e projects")!!.size)
        for (unclear in listOf("rm -f a; find . -type f | xargs rm", "cd \$X; rm a", "rm -rf \$DIR", "find . -name x -delete", "for i in *; do rm \$i; done", "sh -c 'rm x'")) assertNull(unclear, deleted(unclear))
    }

    @Test
    fun aLongScriptIsAskedInAFewLines() {
        val korean = Languages({ File("src/main/assets", it).inputStream() }, File("no packs")) { pattern, _, args ->
            args.entries.fold(pattern) { text, (name, value) -> text.replace("{$name}", "$value") }
        }.select("ko")
        val padding = (1..80).joinToString("\n") { "console.log('step $it of a long script that nobody reads on a phone')" }
        val cleaning = korean.question("cat > a.js <<'E'\n$padding\nfetch('https://user@my.omp.sh/x')\nE\nnode a.js\n  rm -rf \"\$OUT\"")
        assertEquals("파일을 삭제할까요?", cleaning.title)
        assertEquals(listOf("삭제하면 되돌릴 수 없어요", "외부에도 접속해요", "명령에 적힌 주소: my.omp.sh", korean.text("approval.ask.unclear")), cleaning.about.lines())
        assertFalse(cleaning.about, "rm" in cleaning.about)
        assertFalse(cleaning.known)
        assertTrue(korean.question("rm a.txt").known && korean.question("git push -f").known)
        val connecting = korean.question("$padding\ncurl https://a.b/c")
        assertEquals("외부에 접속하는 명령을 실행할까요?", connecting.title)
        assertTrue(connecting.about, connecting.about.endsWith("a.b"))
        // A line too long to search is said to be unknown, whatever else is there.
        assertEquals("확인되지 않은 명령을 실행할까요?", korean.question("rm a\n" + "git push ".repeat(1000)).title)
    }

    @Test
    fun commandsAreRecognisedByWhatTheyDo() {
        fun deeds(command: String) = Deed.entries.filter { it.regex.containsMatchIn(command) }
        for ((command, deed) in listOf(
            "git push --force" to Deed.ForcePush, "git -C a push origin main -f" to Deed.ForcePush, "git push origin --delete x" to Deed.RemoteBranch,
            "npm run deploy -- --prod" to Deed.Deploy, "npm publish" to Deed.Publish, "gh release create v1" to Deed.Release, "gh repo delete a/b" to Deed.Repository,
            "gh api -X DELETE repos/a" to Deed.GitHubDelete, "gh pr merge 3" to Deed.Merge, "git reset --hard" to Deed.Changes, "git reset --hard HEAD~5" to Deed.Commits, "git reset HEAD~5 --hard" to Deed.Commits, "git clean -fdx" to Deed.Untracked, "git checkout -- a" to Deed.Changes,
            "git stash drop" to Deed.Changes, "git branch -D x" to Deed.Branch, "/bin/rm x" to Deed.Files, "omp collab link" to Deed.Link,
        )) assertEquals(command, listOf(deed), deeds(command))
        for (command in listOf("git push", "echo form", "npm run build", "gh pr list", "git branch -a", "git checkout main")) assertEquals(command, emptyList<Deed>(), deeds(command))
    }

    @Test
    fun aDeletedSessionLeavesTheOthers() {
        val project = folder.newFolder("--p--")
        fun session(name: String) = File(project, "$name.jsonl").apply { writeText("{}") } to File(project, name).apply { mkdirs(); File(this, "1.md").writeText("x") }
        val gone = session("2026_01a2-aaaa-bbbb")
        val kept = session("2026_01a2-aaaa-cccc")
        assertTrue(deleteSessionFiles(folder.root, "01a2-aaaa-bbbb"))
        assertFalse(gone.first.exists() || gone.second.exists())
        assertTrue(kept.first.exists() && kept.second.exists())
        for (id in listOf("01a2-aaaa-bbbb", "", "..", "2026_01a2-aaaa-cccc/..")) assertFalse(id, deleteSessionFiles(folder.root, id))
    }
}
