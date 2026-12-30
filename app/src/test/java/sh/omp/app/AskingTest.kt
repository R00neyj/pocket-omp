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
import sh.omp.app.acp.deletesOnlyTemporary
import java.io.File

class AskingTest {
    @get:Rule val folder = TemporaryFolder()

    private val names = mapOf("~" to "/h", "\$HOME" to "/h", "\${HOME}" to "/h", "\$TMPDIR" to "/p/tmp", "\${TMPDIR}" to "/p/tmp", "\$PREFIX" to "/p")
    private fun temporary(command: String, real: (String) -> String? = { it }) = deletesOnlyTemporary(command, listOf("/p/tmp", "/h/tmp"), names, real)

    @Test
    fun cleaningUpTemporaryFilesIsNotAsked() {
        for (command in listOf(
            "rm -rf /p/tmp/clone", "rm -rf ~/tmp/clone", "rm -rf \"\$TMPDIR/clone\" 2>/dev/null", "rm -f \$PREFIX/tmp/a.txt \${TMPDIR}/build*.txt",
            "git clone https://a.b/c /p/tmp/clone && ls /p/tmp/clone; rm -rf /p/tmp/clone",
            "d=\$(mktemp -d)\ncd \"\$d\" && node test.js\nrm -rf \"\$d\"", "f=\$(mktemp \$TMPDIR/x.XXXXXX); echo hi; rm -- \"\${f}\"",
        )) assertTrue(command, temporary(command))
    }

    @Test
    fun anythingElseIsStillAsked() {
        for (command in listOf(
            "ls", "rm -rf build", "rm -rf /p/tmp", "rm -rf /p/tmp/", "rm -rf /p/tmp/*", "rm -rf /p/tmp/../usr", "rm -rf /p/tmpfoo", "rm -rf ~/tmp/clone ~/projects",
            "rm -rf \$d", "d=\$(mktemp -d); rm -rf \"\$d/../x\"", "d=\$(mktemp -d); d=/h; rm -rf \$d", "rm -rf \$d; d=\$(mktemp -d)", "d=\$(mktemp -d); read d; rm -rf \$d",
            "d=@made; rm -rf \$d", "HOME=/h/projects; rm -rf ~/tmp/abc", "rm -rf \$(cat list)", "rm -rf `cat list`", "rm -rf /p/tmp/abc && git push -f",
            "rm -rf /p/tmp/abc; for i in *; do rm \$i; done", "ln -s ~/projects /p/tmp/abc; rm -rf /p/tmp/abc/x", "cat <<E\nrm -rf /p/tmp/abc\nE", "rm -rf '~/tmp/abc'", "rm -rf \\~/tmp/abc", "rm -rf /p/tmp/b*", "d=\$(mktemp -d); rm -rf '\$d'",
            "sh -c 'rm -rf ~'; rm /p/tmp/abc", "rm -rf /p/tmp/abc/*/x", ". ./env; rm -rf /p/tmp/abc", "rm -rf /p/tmp/abc || rm -rf \"unclosed",
        )) assertFalse(command, temporary(command))
        // A link inside the folder that leads out of it.
        assertFalse(temporary("rm -rf /p/tmp/link/x") { if (it == "/p/tmp/link") "/h/projects" else it })
    }

    @Test
    fun theSentenceNamesWhatIsDeleted() {
        assertEquals(listOf("build", "my dir", "*.log"), deleted("rm -rf build 'my dir' && ls\nrm *.log"))
        assertEquals(listOf("-x"), deleted("rm -f -- -x"))
        for (unclear in listOf("rm -rf \$DIR", "find . -name x -delete", "for i in *; do rm \$i; done", "sh -c 'rm x'")) assertNull(unclear, deleted(unclear))
    }

    @Test
    fun commandsAreRecognisedByWhatTheyDo() {
        fun deeds(command: String) = Deed.entries.filter { it.regex.containsMatchIn(command) }
        for ((command, deed) in listOf(
            "git push --force" to Deed.ForcePush, "git -C a push origin main -f" to Deed.ForcePush, "git push origin --delete x" to Deed.RemoteBranch,
            "npm run deploy -- --prod" to Deed.Deploy, "npm publish" to Deed.Publish, "gh release create v1" to Deed.Release, "gh repo delete a/b" to Deed.Repository,
            "gh api -X DELETE repos/a" to Deed.GitHubDelete, "gh pr merge 3" to Deed.Merge, "git reset --hard" to Deed.Changes, "git checkout -- a" to Deed.Changes,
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
