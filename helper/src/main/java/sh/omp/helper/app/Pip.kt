package sh.omp.helper.app

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import sh.omp.app.ui.OmpTheme
import sh.omp.app.ui.colors
import sh.omp.app.ui.turningOutline

/** The hidden screen in a small window over what the user is doing. Pressed, it leads to this app, where they can stop or take over. */
class PipActivity : ComponentActivity() {
    private val params = PictureInPictureParams.Builder().setAspectRatio(Rational(9, 16)).build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val screen = (application as Helper).screen
        setContent {
            OmpTheme {
                val now by screen.now.collectAsState()
                val watched by screen.watched.collectAsState()
                LaunchedEffect(watched) { if (!watched) finish() }
                Box(Modifier.fillMaxSize().background(colors.pane).turningOutline(CORNER, working = now is Now.Working, during = Lifecycle.State.STARTED)) {
                    picture(screen, Lifecycle.State.STARTED)?.let { Image(it, null, Modifier.fillMaxSize()) }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The shell asks for the small window right away, but not every phone does as asked.
        if (!isInPictureInPictureMode) try {
            enterPictureInPictureMode(params)
        } catch (_: IllegalStateException) {
            finish()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) return
        // Made large by the user, or closed, which stops it first.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private companion object {
        /** About the corner Android gives the window. */
        val CORNER = 16.dp
    }
}

/** What the hidden screen shows, looked at once a second [during] that state of the page. */
@Composable
internal fun picture(screen: Screen, during: Lifecycle.State): ImageBitmap? {
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(during) {
            while (true) {
                withContext(Dispatchers.IO) {
                    screen.glance()?.let { Base64.decode(it, Base64.NO_WRAP) }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                }?.let { picture = it.asImageBitmap() }
                delay(1_000)
            }
        }
    }
    return picture
}
