package sh.omp.app

import sh.omp.app.ui.spoken
import java.io.File
import java.nio.file.Files
import java.text.Normalizer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.ui.SessionTexts
import sh.omp.app.ui.Words
import sh.omp.app.ui.excerpt
import sh.omp.app.ui.said

class SessionSearchTest {
    private fun matches(query: String, vararg names: String?) = Words(query).inNames(*names)
    private fun marks(query: String, text: String) = Words(query).places(text, talk = true).map { text.substring(it) }

    @Test
    fun findsByTitleAndProjectTogether() {
        assertTrue(matches("shop 결제", "결제 모듈 배포", "my-shop"))
        assertTrue(matches("모듈배포", "결제 모듈 배포", null))
        assertTrue(matches("README", "Polish the readme", null))
        assertFalse(matches("shop 로그인", "결제 모듈 배포", "my-shop"))
        // The end of the title and the start of the project are not one word.
        assertFalse(matches("배포my", "결제 모듈 배포", "my-shop"))
    }

    @Test
    fun findsKoreanByInitialsAndWithJamoApart() {
        assertTrue(matches("ㄱㅈ", "결제 모듈 배포", null))
        assertTrue(matches("ㄱㅈㅁㄷ", "결제 모듈 배포", null))
        assertFalse(matches("ㄱㅎ", "결제 모듈 배포", null))
        assertTrue(matches("결제", Normalizer.normalize("결제 모듈", Normalizer.Form.NFD), null))
    }

    @Test
    fun anEmptyQueryFindsEveryNameAndNoMessage() {
        assertTrue(matches("  ", "결제", null))
        assertFalse(Words(" ").inTalk("결제"))
    }

    @Test
    fun marksWhatWasFoundInAMessage() {
        assertEquals(listOf("도구 없이"), marks("ㄷㄱㅇㅇ", "이제 도구 없이 답해 줘"))
        assertEquals(listOf("Deploy", "deploy"), marks("deploy", "Deploy, then re-deploy"))
        assertEquals(listOf("결제", "배포"), marks("배포 결제", "결제 모듈을 배포"))
        // Two initials, and initials inside a word, would mark nearly everything.
        assertEquals(emptyList<String>(), marks("ㄷㄱ", "도구 없이"))
        assertEquals(emptyList<String>(), marks("ㄱㅇㅇ", "도구 없이"))
        assertEquals(emptyList<String>(), marks("없이답해", "도구 없이\n답해 줘"))
    }

    @Test
    fun readsWhatWasSaidAndNotWhatToolsReturned() {
        fun line(role: String, content: String) = """{"type":"message","id":"a","message":{"role":"$role","content":$content}}"""
        assertEquals("안녕", said(line("user", """[{"type":"text","text":"안녕"}]""")))
        assertEquals("안녕", said(line("user", "\"안녕\"")))
        assertNull(spoken(line("user", "\"안녕\""))!!.at)
        assertEquals("굵게 a", said(line("assistant", """[{"type":"thinking","thinking":"비밀"},{"type":"text","text":"**굵게** a"}]""")))
        assertNull(said(line("toolResult", """[{"type":"text","text":"안녕"}]""")))
        assertNull(said("""{"type":"custom","data":{"role":"user"}}"""))
        assertNull(said("""{"type":"message","message":{"role":"user","content":[{"""))
    }

    @Test
    fun searchesOnlyTheGivenConversationsAndSeesLaterMessages() = runBlocking {
        val root = Files.createTempDirectory("sessions").toFile()
        try {
            val folder = File(root, "-projects").apply { mkdirs() }
            fun line(text: String) = """{"type":"message","message":{"role":"user","content":"$text"}}""" + "\n"
            val first = File(folder, "2026_a.jsonl").apply { writeText(line("등대 이야기") + line("다른 말") + line("새 등대")) }
            File(folder, "2026_b.jsonl").writeText(line("등대"))
            val texts = SessionTexts(root)
            assertEquals(listOf("a" to "새 등대"), texts.search(setOf("a"), Words("등대")).toList())
            assertEquals(emptyList<Pair<String, String>>(), texts.search(setOf("a"), Words("고래")).toList())
            first.appendText(line("고래"))
            first.setLastModified(first.lastModified() + 5_000)
            assertEquals(listOf("a" to "고래"), texts.search(setOf("a"), Words("고래")).toList())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun anExcerptIsOneLineAroundTheMatch() {
        assertEquals("둘째 등대 줄 셋째", excerpt("첫 줄\n둘째 등대 줄\n셋째", Words("등대")))
        assertEquals("…" + "가".repeat(16) + "등대", excerpt("가".repeat(50) + "등대", Words("등대")))
        // Neither end may split an emoji.
        val text = "😀".repeat(30) + "등대" + "😀".repeat(80)
        assertFalse(excerpt(text, Words("등대")).let { cut -> cut.indices.any { cut[it].isSurrogate() && !(cut[it].isHighSurrogate() && it + 1 < cut.length && cut[it + 1].isLowSurrogate() || cut[it].isLowSurrogate() && it > 0 && cut[it - 1].isHighSurrogate()) } })
    }
}
