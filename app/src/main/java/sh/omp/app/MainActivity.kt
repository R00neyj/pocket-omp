package sh.omp.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import sh.omp.app.i18n.LocalLanguage
import sh.omp.app.screen.ScreenService
import sh.omp.app.ui.Home
import sh.omp.app.ui.OmpTheme

class MainActivity : ComponentActivity() {
    private val app get() = application as App

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CompositionLocalProvider(LocalLanguage provides remember { app.languages.select(null) }) { OmpTheme { Home(app) } } }
    }

    override fun onStart() {
        super.onStart()
        app.agent.visible = true
        ScreenService.onAppOpened()
        app.agent.start()
    }

    override fun onStop() {
        app.agent.visible = false
        super.onStop()
    }
}
