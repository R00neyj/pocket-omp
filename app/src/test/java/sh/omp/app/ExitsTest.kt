package sh.omp.app

import android.app.ApplicationExitInfo
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

class ExitsTest {
    private fun <T> fake(type: Class<T>, call: (Any, String, Array<out Any?>) -> Any?): T =
        type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args -> call(self, method.name, args.orEmpty()) })!!

    private fun preferences(stored: MutableMap<String, Any?>): SharedPreferences {
        val editor = fake(SharedPreferences.Editor::class.java) { self, name, args ->
            if (name.startsWith("put")) stored[args[0] as String] = args[1] else if (name == "remove") stored -= args[0] as String
            self.takeIf { name != "apply" }
        }
        return fake(SharedPreferences::class.java) { _, name, args ->
            when (name) { "edit" -> editor; "getAll" -> stored; else -> stored[args[0]] ?: args[1] }
        }
    }

    @Test
    fun onlyWorkStillUnderWayWhenTheAppEndedIsCutOff() {
        val stored = HashMap<String, Any?>()
        Settings(preferences(stored)).run {
            setWorking("cut", 1_000)
            setWorking("finished", 2_000)
            setWorking("finished", null)
        }
        val second = Settings(preferences(stored))
        second.findCutOff { since -> "began.$since" }
        assertEquals(mapOf("cut" to "began.1000"), second.cutOff.value)

        // Not read yet, it is still there after one more start, with its own reason.
        val third = Settings(preferences(stored))
        third.findCutOff { "other" }
        assertEquals(mapOf("cut" to "began.1000"), third.cutOff.value)

        third.setWorking("cut", 3_000)
        third.setWorking("cut", null)
        val fourth = Settings(preferences(stored))
        fourth.findCutOff { "other" }
        assertEquals(emptyMap<String, String>(), fourth.cutOff.value)
    }

    @Test
    fun saysWhatCutTheWorkOff() {
        assertEquals("conversation.cut.memory", Exits.cause(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals("conversation.cut.crash", Exits.cause(ApplicationExitInfo.REASON_ANR))
        assertEquals("conversation.cut.update", Exits.cause(16))
        assertEquals("conversation.cut.other", Exits.cause(ApplicationExitInfo.REASON_SIGNALED))
        assertEquals("conversation.cut.other", Exits.cause(null))
    }

    @Test
    fun keepsEachExitOnceInOrder() {
        val first = Exits.line(1_000, "LOW_MEMORY", 0, 100, 2048, 4096, "a\nb")
        val second = Exits.line(2_000, "CRASH", 1, 125, 0, 0, null)
        assertEquals("1970-01-01T00:00:01Z LOW_MEMORY status=0 importance=100 pss=2MB rss=4MB a b", first)
        // Android lists the newest first, and lists old ones again at every start.
        assertEquals(listOf(first, second), Exits.merged(listOf(first), listOf(second, first)))
    }
}
