package sh.omp.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.omp.app.acp.AppCommand
import sh.omp.app.acp.Entry
import sh.omp.app.acp.Transcript
import sh.omp.app.acp.Typed
import sh.omp.app.acp.classify

class SlashCommandsTest {
    private val listed = listOf("model", "plan", "move", "collab", "skill:notes", "team:ship", "init")
    private fun typed(text: String) = classify(text, listed)

    @Test
    fun listedCommandsAndTheirOtherNamesRun() {
        for (text in listOf("/plan", "/models", "/model:opus", "/cd /tmp", "/skill:notes now", "/team:ship", "/collab view")) {
            assertEquals(Typed.Command(text), typed(text))
        }
        // omp's extension commands end the name at a space only.
        assertEquals(Typed.Command("/collab view"), typed("/collab\nview"))
    }

    @Test
    fun commandsOfTheTerminalScreenStayInTheApp() {
        assertEquals(Typed.App(AppCommand.New, ""), typed("/clear"))
        assertEquals(Typed.App(AppCommand.Join, "abc.def"), typed("/join  abc.def"))
        assertEquals(Typed.Unsupported("vibe"), typed("/vibe on"))
        assertEquals(Typed.Unsupported("collab:view"), typed("/collab:view"))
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
    fun aGuestsTurnShowsOnlyWhenTheAppsOwnDoesNot() {
        val report = Json.parseToJsonElement("""{"guest":{"asked":[{"from":"a","text":"hi"}],"reply":"yo"}}""").jsonObject
        val busy = Transcript().apply { report(report, busy = true) }
        assertEquals(emptyList<Entry>(), busy.entries.toList())
        val idle = Transcript().apply { report(report, busy = false) }
        assertEquals(listOf("collab.guest_said", "yo"), idle.entries.map { if (it is Entry.User) it.text else (it as Entry.Agent).text })
    }
}
