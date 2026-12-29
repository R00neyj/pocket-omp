package sh.omp.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import sh.omp.app.ui.Home
import sh.omp.app.ui.OmpTheme

class MainActivity : ComponentActivity() {
    private val app get() = application as App

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { OmpTheme { Home(app) } }
    }

    override fun onStart() {
        super.onStart()
        app.agent.visible = true
        app.agent.start()
    }

    override fun onStop() {
        app.agent.visible = false
        super.onStop()
    }
}
