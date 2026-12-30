package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SecretsTest {
    private val a = "Ab3".repeat(20)

    @Test
    fun keysOfKnownShapesAreHidden() {
        val keys = listOf(
            "sk-proj-$a", "sk-ant-api03-$a", "sk_live_$a", "AIza${a.take(35)}", "ya29.$a", "AKIAIOSFODNN7EXAMPLE",
            "ghp_${a.take(36)}", "github_pat_$a", "xoxb-1234567890-$a", "hf_${a.take(34)}",
            "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NSJ9.SflKxwRJSMeKKF2QT4",
        )
        for (key in keys) assertEquals(key, "키는 [hidden key] 이에요", hideSecrets("키는 $key 이에요"))
        assertEquals("Authorization: Bearer [hidden key]", hideSecrets("Authorization: Bearer $a"))
        assertEquals(
            "앞\n[hidden key]\n뒤",
            hideSecrets("앞\n-----BEGIN OPENSSH PRIVATE KEY-----\nb3BlbnNz\nAAAA\n-----END OPENSSH PRIVATE KEY-----\n뒤"),
        )
        // Cut off by the screen or the notification.
        assertEquals("[hidden key]", hideSecrets("-----BEGIN PRIVATE KEY-----\nMIIEvQIBADAN"))
    }

    @Test
    fun namedValuesAreHidden() {
        assertEquals("password: [hidden password]", hideSecrets("password: hunter2"))
        assertEquals("비밀번호: [hidden password] 입니다", hideSecrets("비밀번호: qwer!234 입니다"))
        assertEquals("DB_PASSWORD=[hidden password]", hideSecrets("DB_PASSWORD=\"p@ss word\""))
        assertEquals("\"api_key\": \"[hidden key]\"", hideSecrets("\"api_key\": \"abcd1234efgh\""))
        assertEquals("AWS_SECRET_ACCESS_KEY=[hidden key]", hideSecrets("AWS_SECRET_ACCESS_KEY=wJalrXUtnFEMI/K7MDENG"))
        val once = hideSecrets("password: hunter2, token: abcd1234efgh")
        assertEquals(once, hideSecrets(once))
    }

    @Test
    fun joinedNamesParticlesAndAddressesAreHidden() {
        val cases = listOf(
            "PW: hunter2x" to "PW: [hidden password]",
            "비밀번호는 qwer1234" to "비밀번호는 [hidden password]",
            "비밀번호는 1234입니다" to "비밀번호는 [hidden password]입니다",
            "비밀번호는: qwer1234" to "비밀번호는: [hidden password]",
            "PGPASSWORD=hunter2" to "PGPASSWORD=[hidden password]",
            "dbPassword: hunter2" to "dbPassword: [hidden password]",
            "\"accessToken\": \"abcd1234efgh\"" to "\"accessToken\": \"[hidden key]\"",
            "\"clientSecret\": \"abcd1234\"" to "\"clientSecret\": \"[hidden key]\"",
            "postgres://app:hunter2@db/x" to "postgres://app:[hidden password]@db/x",
            "redis://:p@ss@cache:6379" to "redis://:[hidden password]@cache:6379",
            "Authorization: Basic YXBwOmh1bnRlcjI=" to "Authorization: Basic [hidden key]",
        )
        for ((text, hidden) in cases) {
            assertEquals(text, hidden, hideSecrets(text))
            assertEquals(text, hidden, hideSecrets(hidden))
        }
    }

    @Test
    fun ordinaryTextStays() {
        val texts = listOf(
            "내일 7시에 저녁 먹자",
            "비밀번호: 바꿔 주세요",
            "비밀번호를 잊으셨나요?",
            "토큰: 3개 남음",
            "https://github.com/R00neyj/pocket-omp/commit/eb69a0d4c1b2a39f8e7d6c5b4a3f2e1d0c9b8a7f",
            "https://example.com/docs/task-management-with-a-very-long-slug-2026?page=2&sort=asc",
            "commit eb69a0d4c1b2a39f8e7d6c5b4a3f2e1d0c9b8a7f (HEAD -> main)",
            "010-1234-5678로 전화 주세요",
            "결제 금액: 1,234,500원 ($12.99)",
            "max_token: 100000000",
            "The bearer of this message is welcome",
            "desk-organizer-for-the-home-office-2026",
            "비밀번호는 잊어버렸어요",
            "비밀번호는 8~20자로 만들어 주세요",
            "PWD=/data/data/sh.omp.app/files/home",
            "OLDPWD=~/projects",
            "http://localhost:8080/@vite/client",
            "https://user@example.com/a:b",
            "git@github.com:R00neyj/pocket-omp.git",
            "Basic information about your plan",
        )
        for (text in texts) assertEquals(text, hideSecrets(text))
    }

    /** Backtracking over these would take minutes. */
    @Test(timeout = 10_000)
    fun hostileTextTakesLinearTime() {
        for (piece in listOf("eyJ", "sk-", "a.", "password ", "token:", "bearer ", "-----BEGIN PRIVATE KEY-----", "password" + " ".repeat(50), "://a:", "://", "pw:", "pwd ", "비밀번호는 ", "비밀번호는 a", "authorization: basic ")) {
            hideSecrets(piece.repeat(200_000 / piece.length))
        }
        hideSecrets("token: " + "a".repeat(200_000))
        hideSecrets("eyJ" + "a".repeat(200_000))
    }
}
