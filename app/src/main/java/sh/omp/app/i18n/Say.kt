package sh.omp.app.i18n

/** Where [say] finds its words; set when the app starts. */
@Volatile
var speaking: () -> Language? = { null }

/** For text made outside the UI, such as errors and notifications. Composables use [t]. */
fun say(key: String, vararg args: Pair<String, Any>): String = speaking()?.text(key, *args) ?: key
