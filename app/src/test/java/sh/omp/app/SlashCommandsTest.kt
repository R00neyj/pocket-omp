package sh.omp.app

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import sh.omp.app.acp.AppCommand
import sh.omp.app.acp.Typed
import sh.omp.app.acp.answerOf
import sh.omp.app.acp.asTask
import sh.omp.app.acp.classify
import sh.omp.app.acp.terminalCommand
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch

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

    /** A program that prints nothing and stays until it is killed. */
    private class Stuck : Process() {
        val killed = CountDownLatch(1)
        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
        override fun getInputStream() = object : InputStream() {
            override fun read(): Int { killed.await(); return -1 }
        }
        override fun getErrorStream(): InputStream = InputStream.nullInputStream()
        override fun waitFor(): Int { killed.await(); return 1 }
        override fun exitValue() = if (killed.count == 0L) 1 else throw IllegalThreadStateException()
        override fun destroy() = killed.countDown()
    }

    @Test(timeout = 5_000)
    fun aStuckAnswerIsGivenUpAndCancelled() = runBlocking {
        val slow = Stuck()
        assertNull(answerOf(slow, 100))
        assertFalse(slow.isAlive)

        val dropped = Stuck()
        val asking = launch { answerOf(dropped, 60_000) }
        yield()
        asking.cancelAndJoin()
        assertFalse(dropped.isAlive)
    }

    @Test
    fun theTerminalsShellLineKeepsEachArgumentWhole() {
        assertEquals("stty cols 100 rows 40; exec 'omp' 'it'\\''s; rm x'", terminalCommand(listOf("omp", "it's; rm x")))
    }
}
