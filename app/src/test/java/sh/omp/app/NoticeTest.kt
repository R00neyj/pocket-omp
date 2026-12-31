package sh.omp.app

import android.service.notification.NotificationListenerService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sh.omp.app.companion.Memories
import sh.omp.app.companion.NoticeStore
import sh.omp.app.companion.Posted
import sh.omp.app.companion.Seen
import sh.omp.app.companion.briefLines
import sh.omp.app.screen.BlockedApps
import sh.omp.app.companion.Shared
import sh.omp.app.companion.looksLikeOneTimeCode
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant

class NoticeTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val start = Instant.parse("2026-12-30T08:00:00Z")
    private var now = start
    private val chat = "com.kakao.talk"

    private fun store() = NoticeStore(File(folder.root, "notices.json"), "sh.omp.app", { now }, { it.run() })

    private fun posted(
        text: String,
        app: String = chat,
        key: String = "1",
        title: String = "엄마",
        messages: List<String> = emptyList(),
        ongoing: Boolean = false,
        at: Instant = now,
        answered: Boolean = false,
    ) = Posted(key, app, app, title, text, messages = messages, ongoing = ongoing, answered = answered, at = at)

    private fun NoticeStore.texts() = recent(Instant.EPOCH).map { it.text }

    @Test
    fun oneTimeCodesAreRecognised() {
        val codes = listOf(
            "[Web발신] 인증번호 123456 을 입력해 주세요",
            "[네이버] 인증번호[482913]를 입력해주세요",
            "본인확인 인증 번호는 0912입니다",
            "확인코드: 55 1234\n123456",
            "G-123456",
            "G-123456 is your Google verification code.",
            "Your verification code is 991122",
            "123 456 is your login code",
            "OTP A7K9Q2 입력",
        )
        for (text in codes) assertTrue(text, looksLikeOneTimeCode(text))
    }

    @Test
    fun ordinaryKoreanNoticesAreNotCodes() {
        val notices = listOf(
            "내일 7시에 저녁 먹자",
            "[CJ대한통운] 고객님의 상품이 오늘 14~16시에 배송될 예정이에요",
            "주문번호 20261230001 결제 12,000원 완료",
            "인증번호가 발송되었어요",
            "본인 인증 후 50000원 쿠폰을 받으세요",
            "010-1234-5678로 전화 주세요",
        )
        for (text in notices) assertFalse(text, looksLikeOneTimeCode(text))
    }

    @Test
    fun onlyChosenAppsAndRealNoticesAreStored() {
        val store = store()
        store.add(posted("고르기 전"))
        store.setChosen(chat, true)
        store.setChosen("com.android.settings", true, warned = true)
        store.add(posted("설정", app = "com.android.settings"))
        store.add(posted("다른 앱", app = "com.other"))
        store.add(posted("다운로드 중", ongoing = true))
        store.add(posted("인증번호 123456", key = "2"))
        store.add(posted("민감한 알림 내용이 숨겨졌습니다", key = "3"))
        store.add(posted("저녁 먹자", key = "4"))
        assertEquals(listOf("저녁 먹자"), store.texts())
    }

    @Test
    fun aGrowingConversationReplacesItsEarlierNotice() {
        val store = store()
        store.setChosen(chat, true)
        store.add(posted("", messages = listOf("엄마: 어디야", "엄마: 밥은?")))
        now += Duration.ofMinutes(1)
        store.add(posted("", messages = listOf("엄마: 밥은?", "엄마: 전화해")))
        store.add(posted("", messages = listOf("엄마: 밥은?", "엄마: 전화해")))
        assertEquals(listOf("엄마: 밥은?\n엄마: 전화해"), store.texts())
        // Other text under the same notification is another piece of news.
        store.add(posted("택배 도착"))
        assertEquals(2, store.texts().size)
    }

    private fun NoticeStore.states() = recent(Instant.EPOCH).map { it.seen }

    @Test
    fun openedOrWithdrawnNoticesAreReadAndSwipedOnesAreNot() {
        val store = store()
        store.setChosen(chat, true)
        store.add(posted("눌러서 염", key = "1"))
        store.add(posted("앱이 지움", key = "2"))
        store.add(posted("밀어서 지움", key = "3"))
        store.removed("1", NotificationListenerService.REASON_CLICK)
        store.removed("2", NotificationListenerService.REASON_APP_CANCEL)
        store.removed("3", NotificationListenerService.REASON_CANCEL)
        assertEquals(listOf(Seen.Read, Seen.Read, Seen.Unread), store().states())
        assertTrue(Regex("\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d com\\.kakao\\.talk \\[read] · 엄마: 눌러서 염").matches(briefLines(store.recent(Instant.EPOCH)).first()))
    }

    @Test
    fun anAnsweredConversationIsLeftOutUntilTheNextMessage() {
        val store = store()
        store.setChosen(chat, true)
        store.add(posted("", messages = listOf("엄마: 어디야")))
        assertEquals(null, store.add(posted("", messages = listOf("엄마: 어디야", "가는 중"), answered = true)))
        assertEquals(listOf(Seen.Answered), store().states())
        assertEquals(emptyList<String>(), briefLines(store.recent(Instant.EPOCH)))
        store.removed("1", NotificationListenerService.REASON_APP_CANCEL)
        assertEquals(listOf(Seen.Answered), store.states())
        store.add(posted("", messages = listOf("가는 중", "엄마: 조심해")))
        assertEquals(listOf(Seen.Unread), store.states())
    }

    @Test
    fun aReplyThatIsNotStoredStillAnswers() {
        val store = store()
        store.setChosen(chat, true)
        store.add(posted("계좌 알려 줘"))
        store.add(posted("", messages = listOf("인증번호 123456"), answered = true))
        assertEquals(listOf(Seen.Answered), store.states())
    }

    @Test
    fun oldFilesLoadAsUnreadWithSecretsHidden() {
        val file = File(folder.root, "notices.json")
        file.writeText("""{"apps":["$chat"],"notices":[{"key":"1","app":"$chat","name":"톡","title":"t","text":"password: hunter2","at":"$start"}]}""")
        val store = store()
        assertEquals(listOf("password: [hidden password]"), store.texts())
        assertEquals(listOf(Seen.Unread), store.states())
        assertFalse("hunter2" in file.readText())
    }

    @Test
    fun secretsAreHiddenBeforeStoring() {
        val store = store()
        store.setChosen(chat, true)
        val heard = store.add(posted("비밀번호: qwer1234!"))
        assertEquals("비밀번호: [hidden password]", heard?.text)
        assertFalse("qwer1234" in File(folder.root, "notices.json").readText())
    }

    @Test
    fun moneyNoticesNeedTheWarningAndNeverOpenTheScreen() {
        val store = store()
        val bank = "viva.republica.toss"
        store.setChosen(bank, true)
        assertTrue(bank !in store.apps.value)
        store.setChosen(bank, true, warned = true)
        store.setChosen("com.android.settings", true, warned = true)
        assertEquals(setOf(bank), store().apps.value)
        store.add(posted("12,000원 결제", app = bank))
        store.add(posted("인증번호 123456", app = bank, key = "2"))
        assertEquals(listOf("12,000원 결제"), store.texts())
        assertFalse(BlockedApps.mayTouch(bank))
    }

    @Test
    fun noticesLastSevenDaysAndAtMostFiveHundred() {
        val store = store()
        store.setChosen(chat, true)
        store.add(posted("오래된 글", key = "old"))
        now += Duration.ofDays(8)
        assertEquals(emptyList<String>(), store.texts())
        repeat(510) { store.add(posted("글 $it", key = "$it", at = now + Duration.ofMillis(it.toLong()))) }
        assertEquals(500, store.texts().size)
        assertEquals("글 10", store().texts().first())
    }

    @Test
    fun leavingAnAppOutDeletesItsNotices() {
        val store = store()
        store.setChosen(chat, true)
        store.add(posted("저녁 먹자"))
        store.setChosen(chat, false)
        assertEquals(emptyList<String>(), store().texts())
    }

    @Test
    fun aBurstIsWrittenOnceAndDeletionsAtOnce() {
        val file = File(folder.root, "notices.json")
        val delayed = ArrayList<Runnable>()
        val store = NoticeStore(file, "sh.omp.app", { now }, { it.run() }, { delayed.add(it) })
        store.setChosen(chat, true)
        repeat(3) { store.add(posted("글 $it", key = "$it")) }
        assertEquals(1, delayed.size)
        assertEquals(emptyList<String>(), store().texts())
        delayed.removeAt(0).run()
        assertEquals(3, store().texts().size)
        store.add(posted("더", key = "3"))
        store.forget()
        assertEquals(emptyList<String>(), store().texts())
        // The write left waiting has nothing more to say.
        file.delete()
        delayed.removeAt(0).run()
        assertFalse(file.exists())
    }

    @Test
    fun aFileOfTheCurrentVersionIsNotHiddenAgain() {
        val file = File(folder.root, "notices.json")
        val content = """{"hiding":1,"apps":["$chat"],"notices":[{"key":"1","app":"$chat","name":"톡","title":"t","text":"password: hunter2","at":"$start"}]}"""
        file.writeText(content)
        assertEquals(listOf("password: hunter2"), store().texts())
        assertEquals(content, file.readText())
    }

    @Test
    fun memoriesAreCutAndTheOldestMakesRoom() {
        val file = File(folder.root, "memories.json")
        val memories = Memories(file) { now }
        val first = memories.add("가".repeat(600))
        assertEquals(500, first.text.length)
        repeat(200) { memories.add("$it") }
        assertEquals(200, Memories(file) { now }.all.value.size)
        assertFalse(memories.all.value.any { it.id == first.id })
    }

    @Test
    fun sharedFilesGetSafeFreeNames() {
        val into = folder.newFolder("shared")
        val first = Shared.copy("a".byteInputStream(), into, "../../회의 기록.txt")
        val second = Shared.copy("b".byteInputStream(), into, "회의 기록.txt")
        assertEquals(into, first.parentFile)
        assertEquals("회의_기록.txt", first.name)
        assertEquals("회의_기록-2.txt", second.name)
        assertEquals("a", first.readText())
        assertEquals("env", Shared.copy("".byteInputStream(), into, ".env").name)
    }

    @Test
    fun tooLargeAShareLeavesNothingBehind() {
        val into = folder.newFolder("large")
        assertThrows(IOException::class.java) { Shared.copy(ByteArray(11).inputStream(), into, "big", limit = 10) }
        assertEquals(0, into.list()!!.size)
    }
}
