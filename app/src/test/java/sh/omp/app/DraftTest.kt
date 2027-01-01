package sh.omp.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import sh.omp.app.screen.BackScreen.View
import sh.omp.app.screen.Draft
import sh.omp.app.screen.ScreenException

class DraftTest {
    private fun draft(to: String, fields: List<String>, words: List<String>) = Draft.of("a.b", to, "전송", fields, words)

    @Test
    fun showsEverythingWrittenAndNotOnlyTheMessage() {
        val mail = draft("kim@example.com", listOf("kim@example.com, ", "Subject", "", "Line 1\nLine 2"), listOf("Compose"))
        assertEquals("kim@example.com", mail.to)
        assertEquals(listOf("Subject", "Line 1\nLine 2"), mail.text)
        // A second recipient in the field is not passed over.
        assertEquals(listOf("kim@example.com, eve@example.com", "Hi"), draft("kim@example.com", listOf("kim@example.com, eve@example.com", "Hi"), listOf("kim@example.com")).text)
    }

    @Test
    fun refusesARecipientTheScreenDoesNotShow() {
        assertEquals("김 철수", draft("김 철수", listOf("안녕"), listOf("뒤로", "김  철수, 채팅방")).to)
        assertThrows(ScreenException::class.java) { draft("김철수", listOf("안녕"), listOf("김철수민")) }
        // Naming someone in the message does not make them the recipient.
        assertThrows(ScreenException::class.java) { draft("김철수", listOf("김철수 안녕"), listOf("이영희")) }
        assertThrows(ScreenException::class.java) { draft(" ", listOf("안녕"), listOf(" ")) }
    }

    @Test
    fun refusesWhenNothingIsWritten() {
        assertThrows(ScreenException::class.java) { draft("Kim", listOf("", " \n"), listOf("Kim")) }
        assertThrows(ScreenException::class.java) { draft("Kim", listOf("Kim"), emptyList()) }
    }

    @Test
    fun hiddenCharactersCannotReorderWhatTheUserReads() {
        assertEquals(listOf("pay 100\n👨‍👩‍👧"), draft("Kim", listOf("pay \u202E100\u2066\n👨‍👩‍👧"), listOf("Kim")).text)
    }

    private fun view(message: String?, title: String = "Kim") = View.of(
        Json.parseToJsonElement(
            """{"app":"a.b","elements":[{"class":"TextView","label":"$title","flags":[]},
            {"class":"EditText","label":"cut",${if (message == null) "" else "\"text\":\"$message\","}"flags":["editable"]},
            {"class":"Button","label":"Send","x":9,"y":9,"flags":["clickable"]}]}""",
        ) as JsonObject,
    )

    @Test
    fun theHiddenScreenIsReadWholeAndComparedAgain() {
        val long = "a".repeat(400)
        val shown = view(long).draft("Kim", 2)
        assertEquals(listOf(long), shown.text)
        assertEquals("Send", shown.button)
        assertEquals(shown, view(long).draft("Kim", 2))
        assertNotEquals(shown, view(long + "b").draft("Kim", 2))
        // Another chat came up meanwhile.
        assertThrows(ScreenException::class.java) { view(long, title = "Lee").draft("Kim", 2) }
        // A helper from before this tells only the part that fits a line.
        assertThrows(ScreenException::class.java) { view(null).draft("Kim", 2) }
    }
}
