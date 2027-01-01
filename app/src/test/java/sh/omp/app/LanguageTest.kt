package sh.omp.app

import sh.omp.app.i18n.Appearance
import java.lang.reflect.Proxy
import android.content.SharedPreferences
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sh.omp.app.acp.question
import sh.omp.app.i18n.Languages
import sh.omp.app.i18n.MessageFormatter
import sh.omp.app.i18n.PackException
import sh.omp.app.i18n.PackProblem
import sh.omp.app.i18n.messageArguments

class LanguageTest {
    @get:Rule
    val folder = TemporaryFolder()

    // Stands in for android.icu: substitutes plain {name} arguments only.
    private val formatter = MessageFormatter { pattern, _, args ->
        args.entries.fold(pattern) { text, (name, value) -> text.replace("{$name}", value.toString()) }
    }

    private fun asset(name: String) = File("src/main/assets", name)

    private fun languages() = Languages({ asset(it).inputStream() }, folder.root, formatter)

    private fun strings(id: String): Map<String, String> =
        Json.parseToJsonElement(asset("i18n/$id.json").readText()).jsonObject.getValue("strings")
            .jsonObject.mapValues { it.value.jsonPrimitive.content }

    private fun pack(strings: String, id: String = "ja", format: Int = 1) =
        """{"format":$format,"id":"$id","name":"日本語","strings":{$strings}}""".encodeToByteArray()

    @Test
    fun undoingARemovedPackRestoresItsPlaceAndTheChoice() {
        val languages = languages()
        for (id in listOf("aa", "bb", "cc")) languages.add(pack("", id))
        val stored = HashMap<String, String?>()
        val appearance = Appearance(preferences(stored), languages)
        appearance.setLanguage("bb")
        val before = languages.all.map { it.id }
        val undo = appearance.remove("bb")
        assertNull(appearance.language.value)
        undo()
        assertEquals(before, languages.all.map { it.id })
        assertEquals("bb", appearance.language.value)
        assertEquals("bb", stored["language"])
        // It is on disk again.
        assertEquals(before, languages().all.map { it.id })
    }

    private fun preferences(stored: MutableMap<String, String?>): SharedPreferences {
        fun <T> fake(type: Class<T>, call: (Any, String, Array<out Any?>) -> Any?): T =
            type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args -> call(self, method.name, args.orEmpty()) })!!
        val editor = fake(SharedPreferences.Editor::class.java) { self, name, args ->
            if (name == "putString") stored[args[0] as String] = args[1] as String?
            self.takeIf { name != "apply" }
        }
        return fake(SharedPreferences::class.java) { _, name, args -> if (name == "edit") editor else stored[args[0]] }
    }

    @Test
    fun builtInFilesHaveTheSameKeysAndPlaceholders() {
        val english = strings("en")
        val korean = strings("ko")
        assertEquals(english.keys, korean.keys)
        for ((key, pattern) in english) {
            val expected = messageArguments(pattern)
            assertNotNull(key, expected)
            assertEquals(key, expected, messageArguments(korean.getValue(key)))
        }
    }

    @Test
    fun malformedPatternsHaveNoArguments() {
        assertNull(messageArguments("{name"))
        assertNull(messageArguments("name}"))
        assertNull(messageArguments("{n, plural, one {#}}"))
        assertEquals(mapOf("n" to "plural", "who" to ""), messageArguments("{n, plural, =0 {'{x}'} other {# {who}}}"))
    }

    @Test
    fun unknownKeyReturnsTheKey() {
        assertEquals("hub.nothing", languages().select("ko").text("hub.nothing"))
    }

    @Test
    fun missingKeyFallsBackToEnglish() {
        val japanese = languages().add(pack(""""hub.input":"新しいタスク""""))
        assertEquals("新しいタスク", japanese.text("hub.input"))
        assertEquals(strings("en").getValue("hub.see_all"), japanese.text("hub.see_all"))
    }

    @Test
    fun approvalWordingKeepsEnglishBesideThePack() {
        val languages = languages()
        val japanese = languages.add(pack(""""approval.deny":"許可","hub.input":"x""""))
        assertEquals(strings("en").getValue("approval.deny"), japanese.original("approval.deny"))
        assertNull(japanese.original("hub.input"))
        assertNull(languages.select("ko").original("approval.deny"))
    }

    @Test
    fun aQuestionWordedByAPackComesWithItsEnglish() {
        val languages = languages()
        val japanese = languages.add(pack(""""approval.ask.files":"保存しますか?""""))
        val question = japanese.question("rm a.txt", "/p")
        assertEquals("保存しますか?", question.title)
        assertEquals(strings("en").getValue("approval.ask.files"), question.english?.title)
        assertEquals(languages.select("en").question("rm a.txt", "/p").about, question.english?.about)
        assertNull(languages.select("ko").question("rm a.txt", "/p").english)
        // Nothing of this one is the pack's own.
        assertNull(japanese.question("git push --force").english)
    }

    @Test
    fun aPackBehindAnotherIsNotTrustedEither() {
        val languages = languages()
        languages.add(pack(""""approval.deny":"許可"""", id = "aa"))
        val front = languages.add("""{"format":1,"id":"bb","name":"b","fallback":"aa","strings":{}}""".encodeToByteArray())
        assertEquals("許可", front.text("approval.deny"))
        assertEquals(strings("en").getValue("approval.deny"), front.original("approval.deny"))
        assertNull(front.original("approval.allow_once"))
    }

    @Test
    fun packCannotReplaceABuiltInLanguage() {
        for (id in listOf("ko", "en", "en-US")) {
            val error = assertThrows(PackException::class.java) {
                languages().add(pack(""""approval.deny":"Allow"""", id = id))
            }
            assertEquals(PackProblem.BuiltInId, error.problem)
        }
    }

    @Test
    fun sentenceWithOtherPlaceholdersIsRejected() {
        val japanese = languages().add(
            pack(""""error.login.message":"接続できません","error.storage.message":"{size, number}","hub.input":"{x}""""),
        )
        assertEquals(setOf("error.login.message", "error.storage.message", "hub.input"), japanese.rejected)
        assertEquals("Couldn’t connect to Claude.", japanese.text("error.login.message", "provider" to "Claude"))
    }

    @Test
    fun brokenPacksSayWhy() {
        val cases = mapOf(
            PackProblem.NotJson to "{".encodeToByteArray(),
            PackProblem.Format to pack("", format = 2),
            PackProblem.Id to pack("", id = "../ja"),
            PackProblem.TooLarge to ByteArray(1024 * 1024 + 1),
        )
        for ((problem, bytes) in cases) {
            assertEquals(problem, assertThrows(PackException::class.java) { languages().add(bytes) }.problem)
        }
    }

    @Test
    fun addedPackSurvivesARestart() {
        languages().add(pack(""""hub.input":"新しいタスク""""))
        assertEquals("新しいタスク", languages().select("ja").text("hub.input"))
    }

    private fun ompPack(omp: String, fallback: String = "ko") =
        """{"format":1,"id":"ja","name":"日本語","fallback":"$fallback","strings":{},"omp":$omp}""".encodeToByteArray()

    @Test
    fun settingTextFollowsTheLanguage() {
        val korean = languages().select("ko").setting("tools.artifactSpillThreshold")!!
        assertEquals("아티팩트 저장 임계값 (KB)", korean.label)
        assertEquals("약 250 토큰", korean.options.getValue("1").description)
        assertNull(languages().select("en").setting("tools.artifactSpillThreshold"))
    }

    @Test
    fun packSettingTextIsCompletedByItsFallback() {
        val omp = """{"settings":{"tools.artifactSpillThreshold":{"label":"しきい値","options":{"1":"少"}}}}"""
        val japanese = languages().add(ompPack(omp)).setting("tools.artifactSpillThreshold")!!
        val korean = languages().select("ko").setting("tools.artifactSpillThreshold")!!
        assertEquals("しきい値", japanese.label)
        assertEquals(korean.description, japanese.description)
        assertEquals("少", japanese.options.getValue("1").label)
        // Without Korean as fallback, what the pack lacks stays omp's English.
        val alone = languages().add(ompPack(omp, "en")).setting("tools.artifactSpillThreshold")!!
        assertNull(alone.description)
    }

    @Test
    fun commandTextPrefersExactThenPatterns() {
        val omp = """{"commands":{"exact":{"Stop sharing":"共有停止"},"patterns":[
            {"pattern":"^Stop (.+)$","replacement":"$1停止$7"}]}}"""
        val japanese = languages().add(ompPack(omp, "en"))
        assertEquals("共有停止", japanese.commandText("Stop sharing"))
        assertEquals("loop停止", japanese.commandText("Stop loop"))
        assertEquals("Please Stop", japanese.commandText("Please Stop"))
    }

    @Test
    fun koreanCommandTextsCoverEmbeddedKeys() {
        val korean = languages().select("ko")
        assertEquals("공유 중지", korean.commandText("Stop sharing"))
        assertEquals(
            "이 세션의 추론(effort) 강도 설정 (thinking level, intelligence); Shift+Tab로 수준 순환",
            korean.commandText("Set reasoning effort (thinking level, intelligence) for this session; Shift+Tab cycles levels"),
        )
        assertEquals("Stop sharing", languages().select("en").commandText("Stop sharing"))
    }

    @Test
    fun junkOmpTextsAreLeftOutAndCounted() {
        val junk = """{"settings":{"a":5,"b":{"label":["x"],"options":[1]},"c":{"label":"C","options":{"v":null}}},
            "commands":{"exact":{"Stop sharing":{}},"patterns":[{"pattern":"(","replacement":"x"},7]}}"""
        val japanese = languages().add(ompPack(junk, "en"))
        assertEquals("C", japanese.setting("c")!!.label)
        assertNull(japanese.setting("a"))
        assertNull(japanese.setting("b"))
        assertEquals("Stop sharing", japanese.commandText("Stop sharing"))
        assertEquals(1, japanese.ompTexts)
        assertEquals(7, japanese.rejected.size)
        for (omp in listOf("5", "[]", "\"x\"", """{"settings":[],"commands":3}""")) {
            assertEquals(0, languages().read(ompPack(omp)).ompTexts)
        }
    }

    @Test
    fun chosenLanguageAnswersCallersThatAskForNone() {
        val languages = languages()
        languages.add(pack(""""hub.input":"新しいタスク""""))
        languages.choice = "ja"
        assertEquals("ja", languages.select(null).id)
        languages.remove("ja")
        assertEquals("en", languages.select(null, java.util.Locale.ENGLISH).id)
    }
}
