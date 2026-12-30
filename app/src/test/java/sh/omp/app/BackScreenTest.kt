package sh.omp.app

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.screen.BackClient
import sh.omp.app.screen.BackHost
import sh.omp.app.screen.BackReply
import sh.omp.app.screen.BackScreen
import sh.omp.app.screen.BackSetup
import sh.omp.app.screen.BlockedApps
import sh.omp.app.screen.Handover
import sh.omp.app.screen.ScreenException
import sh.omp.app.screen.backMessage
import sh.omp.app.screen.typeStep

/**
 * How Agent-VScreen's `act` reads its argument (VScreenSteps.split, tokens and unquote): steps end at `;`, `；`
 * or a new line outside quotes; `"`, `'` and `“` open a quote that only its own closing mark ends; no escapes.
 */
private object Grammar {
    private fun closing(c: Char) = when (c) {
        '"', '\'' -> c
        '“' -> '”'
        else -> null
    }

    fun steps(body: String): List<String> {
        val out = mutableListOf(StringBuilder())
        var quote: Char? = null
        for (c in body) {
            if (quote != null) {
                if (c == quote) quote = null
            } else if (closing(c) != null) quote = closing(c)
            else if (c == ';' || c == '；' || c == '\n') {
                out += StringBuilder()
                continue
            }
            out.last().append(c)
        }
        return out.map { it.toString().trim() }.filter { it.isNotEmpty() }
    }

    fun words(step: String): List<String> {
        val out = mutableListOf<String>()
        val word = StringBuilder()
        var quote: Char? = null
        var quoted = false
        for (c in step) when {
            quote != null -> if (c == quote) quote = null else word.append(c)
            closing(c) != null -> { quote = closing(c); quoted = true }
            c.isWhitespace() -> {
                if (word.isNotEmpty() || quoted) out += word.toString()
                word.clear()
                quoted = false
            }
            else -> word.append(c)
        }
        if (word.isNotEmpty() || quoted) out += word.toString()
        return out
    }
}

private const val APP = "com.example.shop"
private const val SELF = "sh.omp.app"
private const val BANK = "viva.republica.toss"

private fun reply(app: String?, vararg elements: String, ok: Boolean = true, code: String = "OK") = Json.parseToJsonElement(
    """{"ok":$ok,"code":"$code","text":"SCREEN TEXT","notes":[{"text":"SCREEN TEXT"}],"screen":{"app":${app?.let { "\"$it\"" }},
    "activity":"x","width":1080,"height":2400,"image":"http://127.0.0.1:18765/v2/shot/vscreen_1.jpg",
    "elements":[${elements.joinToString(",")}]}}""",
) as JsonObject

private fun element(n: Int, text: String, extra: String = "") = """{"n":$n,"text":"$text","x":540,"y":1200,"clickable":true$extra}"""

private class Fake(vararg replies: JsonObject) : BackClient, BackHost {
    val replies = ArrayDeque(replies.toList())
    val sent = mutableListOf<List<String>>()
    var allowed = setOf(APP)

    override suspend fun run(args: List<String>): JsonObject {
        sent += args
        if (args == listOf("release") || args == listOf("act", "key back")) return reply(null)
        return replies.removeFirst()
    }

    override suspend fun shot(name: String) = ByteArray(1)
    override fun abort() = Unit
    override suspend fun step(acts: Boolean) = Unit
    override suspend fun permit(app: String) {
        if (app !in allowed) throw ScreenException("The user did not allow $app.")
    }

    override fun refusal(app: String) = BlockedApps.refusal(app, SELF)
    override fun requireActive() = Unit
    override fun launchable(app: String) = true
    override fun requireHandOver() = Unit
    override suspend fun handOver(card: Handover, app: String) = "card"
    override suspend fun jpeg(image: ByteArray, width: Int, height: Int) = image
}

private fun refused(block: suspend () -> Any?): String = runBlocking {
    try {
        block()
        throw AssertionError("Not refused")
    } catch (e: ScreenException) {
        e.message!!
    }
}

class BackScreenTest {
    @Test
    fun hostileTextStaysOneTypingStep() {
        listOf(
            "a; tap 결제", "a；key enter", "a\nhandoff in", "x\" ; tap 1 \"", "x' until text:ok; tap 1", "it's; a \"test\" 'x'",
            "until", "go until text:Pay", "if text:Pay { tap Pay }", "} else { tap 1", "repeat 9 { tap 1 }", "<password> {1}",
            "word\" slow", "a\" paste", "50% 50%", "--full", "\\\"; tap 1", "“; tap 1", "”; tap 1",
        ).forEach { text ->
            val step = typeStep(text)
            assertEquals(text, listOf(step.trim()), Grammar.steps(step))
            assertEquals(text, listOf("type", text), Grammar.words(step))
        }
    }

    @Test
    fun textNoQuoteCanHoldIsRefusedAndNothingIsSent() {
        val fake = Fake(reply(APP, element(1, "Search", ""","input":true""")))
        val screen = BackScreen(fake, fake)
        runBlocking { screen.read() }
        refused { screen.type(1, "\" ' ”; tap 1", false) }
        refused { screen.type(1, "a\rb", false) }
        assertEquals(1, fake.sent.size)
    }

    @Test
    fun readsTheReplyLikeTheRealScreen() = runBlocking {
        val fake = Fake(reply(APP, element(1, "Buy"), element(2, "password: hunter2")))
        val read = BackScreen(fake, fake).read()
        assertEquals("app: $APP\n[1] View \"Buy\" @288,640 clickable\n[2] View \"password: [hidden password]\" @288,640 clickable\n", read)
    }

    @Test
    fun tapsAreSentInScreenPixels() = runBlocking {
        val fake = Fake(reply(APP, element(1, "Buy")), reply(APP), reply(APP))
        val screen = BackScreen(fake, fake)
        screen.read()
        screen.tap(null, 288, 640, false)
        assertEquals("tap 540 1200", fake.sent[1][1])
    }

    @Test
    fun nothingOfABlockedOrUnknownOrRefusedAppIsReturned() {
        for (app in listOf(SELF, BANK, "com.android.settings", "com.kilon.agentvscreen", null, "com.example.other")) {
            val fake = Fake(reply(app, element(1, "SCREEN TEXT")))
            val screen = BackScreen(fake, fake)
            val why = refused { screen.read() }
            assertFalse(why, "SCREEN TEXT" in why)
            assertEquals(listOf(listOf("act"), listOf("act", "key back"), listOf("release")), fake.sent)
        }
    }

    @Test
    fun aBlockedAppIsNotOpened() {
        val fake = Fake()
        refused { BackScreen(fake, fake).open(BANK) }
        assertTrue(fake.sent.isEmpty())
    }

    @Test
    fun anAppThatATapLeadsIntoIsLeftAndActionsStop() {
        val fake = Fake(reply(APP, element(1, "Pay")), reply(BANK, element(1, "BALANCE")))
        val screen = BackScreen(fake, fake)
        runBlocking { screen.open(APP) }
        assertFalse("BALANCE" in refused { screen.tap(1, null, null, false) })
        assertEquals(listOf("release"), fake.sent.last())
        refused { screen.tap(1, null, null, false) }
        refused { screen.swipe(1, 1, 2, 2) }
        assertEquals(4, fake.sent.size)
    }

    @Test
    fun aListOfTapsStopsWhereTheElementIsGone() {
        val fake = Fake(reply(APP, element(1, "7"), element(2, "8")), reply(APP, element(1, "Other")))
        val screen = BackScreen(fake, fake)
        runBlocking { screen.read() }
        assertTrue(refused { screen.tapAll(listOf(1, 2)) }.startsWith("Tapped 1 of 2."))
        assertEquals(2, fake.sent.size)
    }

    @Test
    fun passwordFieldsGiveNothingAway() {
        val field = element(1, "s3cretPass", ""","password":true,"input":true,"focused":true,"box":[0,1100,1080,1300]""")
        val fake = Fake(reply(APP, field, element(2, "s")), reply(APP, field), reply(APP, field))
        val screen = BackScreen(fake, fake)
        val read = runBlocking { screen.read() }
        assertFalse(read, "s3cretPass" in read || "[2]" in read)
        refused { screen.screenshot() }
        refused { screen.type(null, "x", false) }
        assertEquals(2, fake.sent.size)
    }

    @Test
    fun theUsersStopIsPassedOnWithoutTouchingTheirScreen() {
        val fake = Fake(reply(APP, ok = false, code = "USER_STOPPED"))
        assertEquals(backMessage("USER_STOPPED"), refused { BackScreen(fake, fake).read() })
        assertEquals(1, fake.sent.size)
    }

    @Test
    fun aCodeWithoutAScreenBecomesItsMessage() {
        val fake = Fake(Json.parseToJsonElement("""{"ok":false,"code":"APP_IN_USE","text":"SCREEN TEXT"}""") as JsonObject)
        assertEquals(backMessage("APP_IN_USE"), refused { BackScreen(fake, fake).open(APP) })
    }

    @Test
    fun endingClosesOnlyWhatWasUsed() = runBlocking {
        val fake = Fake(reply(APP, element(1, "Buy")))
        val screen = BackScreen(fake, fake)
        assertNull(screen.end(release = false))
        screen.read()
        fake.replies += reply(null)
        screen.end(release = false)!!.invoke()
        assertEquals(listOf("done"), fake.sent.last())
        // Left for a request that follows on, then closed once, unless it is in use again.
        fake.replies += listOf(reply(APP, element(1, "Buy")), reply(null))
        screen.read()
        screen.closeKept()
        assertEquals(listOf("act"), fake.sent.last())
        screen.end(release = false)!!.invoke()
        screen.closeKept()
        assertEquals(listOf("release"), fake.sent.last())
        val sent = fake.sent.size
        screen.closeKept()
        assertNull(screen.end(release = true))
        assertEquals(sent, fake.sent.size)
    }

    @Test
    fun anAppWithTheUserKeepsTheWindowThatGivesItBack() = runBlocking {
        val fake = Fake(reply(null, ok = false, code = "APP_WITH_USER"), reply(null))
        val screen = BackScreen(fake, fake)
        refused { screen.open(APP) }
        screen.end(release = false)!!.invoke()
        screen.closeKept()
        assertEquals(listOf("done"), fake.sent.last())
    }

    @Test
    fun understandsWhatIsPasted() {
        val token = "avs_ab12cd_" + "A1".repeat(16)
        val pasted = BackSetup.parse("1. Its API: POST http://127.0.0.1:18767/v2/run. Token: $token (for you alone).")!!
        assertEquals(token, pasted.token)
        assertEquals(18767, pasted.port)
        assertEquals("avc_ABCD1234efgh", BackSetup.parse("""{"code":"avc_ABCD1234efgh"}""")!!.code)
        assertNull(BackSetup.parse("with my token avs_<id>_<secret>"))
        assertNull(BackReply.parse(Json.parseToJsonElement("""{"ok":true,"code":"OK","screen":null}""") as JsonObject).view)
    }
}
