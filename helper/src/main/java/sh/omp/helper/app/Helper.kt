package sh.omp.helper.app

import android.app.Application
import kotlin.concurrent.thread

class Helper : Application() {
    val store by lazy { Store(this) }
    val link by lazy { Link(this, store) }
    val screen by lazy { Screen(this, store, link) }
    val notices by lazy { Notices(this) }

    override fun onCreate() {
        super.onCreate()
        // Killed in the middle of work, it had no chance to switch wireless debugging off again.
        if (store.switchedOn) thread { if (screen.now.value == Now.Idle) link.close() }
    }
}
