package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.omp.app.acp.AppCommand
import sh.omp.app.acp.Typed
import sh.omp.app.acp.asTask
import sh.omp.app.acp.classify
import sh.omp.app.acp.terminalCommand

class SlashCommandsTest {
    private val listed = listOf("model", "plan", "move", "btw", "skill:notes", "team:ship", "init")
    private fun typed(text: String) = classify(text, listed)

    @Test
    fun listedCommandsAndTheirOtherNamesRun() {
        for (text in listOf("/plan", "/models", "/model:opus", "/cd /tmp", "/skill:notes now", "/team:ship", "/btw why")) {
            assertEquals(Typed.Command(text), typed(text))
        }
        // omp's extension commands end the name at a space only.
        assertEquals(Typed.Command("/btw why"), typed("/btw\nwhy"))
    }

    @Test
    fun commandsOfTheTerminalScreenStayInTheApp() {
        assertEquals(Typed.App(AppCommand.New, ""), typed("/clear"))
        assertEquals(Typed.App(AppCommand.Collab, "view"), typed("/collab view"))
        assertEquals(Typed.App(AppCommand.Join, "abc.def"), typed("/join  abc.def"))
        assertEquals(Typed.Unsupported("vibe"), typed("/vibe on"))
        assertEquals(Typed.Unsupported("btw:x"), typed("/btw:x"))
        assertEquals(Typed.Unsupported("없는명령"), typed("/없는명령"))
        // A command the user's own file defines wins over the app's.
        assertEquals(Typed.Command("/copy"), classify("/copy", listOf("copy")))
    }

    @Test
    fun wordsThatOnlyStartWithASlashGoToTheModel() {
        for (text in listOf("/data/data/x 파일 봐줘", "/ 는 뭐야", "//주석", "/2 더해", "설명: /plan")) {
            assertEquals(text, Typed.Message, typed(text))
        }
    }

    @Test
    fun anAgentsWordsNeverRunACommand() {
        for (prompt in listOf("/collab", "\n/share", "\uFEFF /collab", "\u00A0/plan")) assertEquals("Task: $prompt", asTask(prompt))
        assertEquals("fix /tmp", asTask("fix /tmp"))
    }

    @Test
    fun theTerminalsShellLineKeepsEachArgumentWhole() {
        assertEquals("stty cols 100 rows 40; exec 'omp' 'it'\\''s; rm x'", terminalCommand(listOf("omp", "it's; rm x")))
    }
}
