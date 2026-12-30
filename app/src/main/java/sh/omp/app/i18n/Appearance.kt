package sh.omp.app.i18n

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import sh.omp.app.App

/** [dark] is null when the phone decides. */
enum class Brightness(val dark: Boolean?) { System(null), Light(false), Dark(true) }

/** The chosen language and brightness. A change reaches the screens through the flows at once. */
class Appearance(private val preferences: SharedPreferences, val languages: Languages) {
    private val chosen = MutableStateFlow(preferences.getString(LANGUAGE, null))
    private val shown = MutableStateFlow(languages.also { it.choice = chosen.value }.select(null))
    private val light = MutableStateFlow(
        Brightness.entries.firstOrNull { it.name == preferences.getString(BRIGHTNESS, null) } ?: Brightness.System,
    )

    /** The chosen language id; null follows the phone. */
    val language: StateFlow<String?> get() = chosen

    /** The language to show. A new value after every change, also when a pack was replaced. */
    val current: StateFlow<Language> get() = shown
    val brightness: StateFlow<Brightness> get() = light

    fun setLanguage(id: String?) {
        preferences.edit().putString(LANGUAGE, id).apply()
        languages.choice = id
        chosen.value = id
        refresh()
    }

    fun setBrightness(value: Brightness) {
        preferences.edit().putString(BRIGHTNESS, value.name).apply()
        light.value = value
    }

    /** Also for a change of the phone's language. */
    fun refresh() {
        shown.value = languages.select(null)
    }

    fun add(bytes: ByteArray) {
        languages.add(bytes)
        refresh()
    }

    /** The returned call brings the pack back, and chooses it again if it was chosen and nothing else is since. */
    fun remove(id: String): () -> Unit {
        val wasChosen = chosen.value == id
        val restore = languages.remove(id)
        if (wasChosen) setLanguage(null) else refresh()
        return {
            restore()
            if (wasChosen && chosen.value == null) setLanguage(id) else refresh()
        }
    }

    companion object {
        private const val LANGUAGE = "language"
        private const val BRIGHTNESS = "brightness"
        private var instance: Appearance? = null

        /** One per process; main thread only. */
        fun of(app: App): Appearance = instance
            ?: Appearance(app.getSharedPreferences("appearance", 0), app.languages).also { instance = it }
    }
}
