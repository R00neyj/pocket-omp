package sh.omp.helper.app

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the user decided here. omp runs as another app and can neither read nor change it. */
class Store(context: Context) {
    private val saved: SharedPreferences = context.getSharedPreferences("helper", Context.MODE_PRIVATE)

    private val _paired = MutableStateFlow(saved.getBoolean("paired", false))
    /** This app's key is known to the phone. */
    val paired: StateFlow<Boolean> = _paired
    private val _on = MutableStateFlow(saved.getBoolean("on", false))
    val on: StateFlow<Boolean> = _on
    private val _pip = MutableStateFlow(saved.getBoolean("pip", false))
    /** Whether the hidden screen shows in a small window while omp works on it. */
    val pip: StateFlow<Boolean> = _pip
    private val _allowed = MutableStateFlow(saved.getStringSet("allowed", null).orEmpty().toSet())
    /** Packages omp may see and operate on the hidden screen. */
    val allowed: StateFlow<Set<String>> = _allowed

    /** Wireless debugging was off and was switched on by this app, which therefore switches it off again. */
    var switchedOn: Boolean
        get() = saved.getBoolean("switched_on", false)
        set(value) = saved.edit().putBoolean("switched_on", value).apply()

    fun setPaired(value: Boolean) {
        saved.edit().putBoolean("paired", value).apply()
        _paired.value = value
    }

    fun setOn(value: Boolean) {
        saved.edit().putBoolean("on", value).apply()
        _on.value = value
    }

    fun setPip(value: Boolean) {
        saved.edit().putBoolean("pip", value).apply()
        _pip.value = value
    }

    @Synchronized
    fun setAllowed(app: String, value: Boolean) {
        val next = if (value) _allowed.value + app else _allowed.value - app
        saved.edit().putStringSet("allowed", next).apply()
        _allowed.value = next
    }
}
