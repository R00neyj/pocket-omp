package sh.omp.app

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import sh.omp.app.i18n.Appearance
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.screen.ScreenService
import sh.omp.app.ui.Home
import sh.omp.app.ui.OmpTheme

class MainActivity : ComponentActivity() {
    private val app get() = application as App

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        route(intent)
        val appearance = Appearance.of(app).apply { refresh() }
        setContent {
            val language by appearance.current.collectAsState()
            val brightness by appearance.brightness.collectAsState()
            CompositionLocalProvider(LocalLanguage provides language) {
                OmpTheme(brightness.dark ?: isSystemInDarkTheme()) { Home(app) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        route(intent)
    }

    private fun route(intent: Intent?) {
        // The assist gesture, once the user has chosen this app for it.
        if (intent?.action == Intent.ACTION_ASSIST) app.route.value = Quick.TYPE
        else intent?.getStringExtra("open")?.let { app.route.value = it }
    }

    override fun onStart() {
        super.onStart()
        front = this
        app.agents.forEach { it.show(true) }
        ScreenService.onAppOpened()
        app.agents.forEach { it.start() }
        app.sync.front()
    }

    override fun onStop() {
        // When the app is opened anew, the old one stops only after the new one has started.
        if (front === this) {
            front = null
            app.agents.forEach { it.show(false) }
        }
        super.onStop()
    }

    private companion object {
        /** Cleared as soon as it stops. */
        @SuppressLint("StaticFieldLeak")
        var front: MainActivity? = null
    }
}
