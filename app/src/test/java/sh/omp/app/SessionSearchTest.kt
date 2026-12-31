package sh.omp.app

import java.text.Normalizer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.ui.matches

class SessionSearchTest {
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
    fun anEmptyQueryFindsEverything() = assertTrue(matches("  ", "결제", null))
}
