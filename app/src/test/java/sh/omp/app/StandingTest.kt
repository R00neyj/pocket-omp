package sh.omp.app

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.acp.Standing
import sh.omp.app.acp.standing
import sh.omp.app.companion.News
import sh.omp.app.companion.Proposal
import sh.omp.app.companion.told

class StandingTest {
    private val project = "/data/projects/app"
    private fun rule(command: String, vararg more: kotlin.Pair<String, String>) =
        standing(project, JsonObject((mapOf("command" to command) + more).mapValues { JsonPrimitive(it.value) }))

    @Test
    fun ordinaryDeletionInTheProjectCanBeAllowedForGood() {
        assertEquals(Standing(project, "rm -rf build"), rule("rm -rf build", "cwd" to project, "i" to "Cleaning"))
        for (command in listOf("rm -rf $project/build", "git clean -fd src/gen", "rm -rf dist && npm run build", "rm *.log")) assertNotNull(command, rule(command))
    }

    @Test
    fun whatReachesFurtherAlwaysAsks() {
        for (command in listOf(
            "git push --force", "npm publish", "npm run deploy", "gh repo delete a/b", "rm x && git push -f",
            "rm -rf ~", "rm -rf /sdcard/DCIM", "rm -rf ../other", "rm -rf \"/data\"", "rm -rf $project/../x",
            "rm -rf \$DIR", "rm `cat list`", "rm a\nrm b", "rm -rf .", "rm -rf *", "rm -rf ./*", "",
            "rm -rf $project/", "rm -rf \"$project/\"", "rm -rf $project//", "rm -rf $project/*", "rm -rf $project/;ls", "rm -rf ././", "omp collab link",
        )) assertNull(command, rule(command))
        assertNull(rule("rm -rf build", "cwd" to "/data/projects/other"))
        assertNull(rule("rm -rf build", "env" to "{}"))
    }

    @Test
    fun earlierNewsSaysWhatIsDoneAndLeavesOutTheOld() {
        val now = Instant.parse("2026-12-30T00:00:00Z")
        fun news(id: String, days: Long, handled: Boolean = false, proposals: List<Proposal> = emptyList()) =
            News(id, now - Duration.ofDays(days), "title $id", "body", proposals, null, null, handled)
        val lines = told(listOf(news("a", 1, handled = true), news("b", 2, proposals = listOf(Proposal("p", "q", true))), news("c", 8)), now, ZoneId.of("UTC"))
        assertEquals(2, lines.size)
        assertTrue("[handed to omp] title b" in lines[0])
        assertTrue("[done] title a" in lines[1])
    }
}
