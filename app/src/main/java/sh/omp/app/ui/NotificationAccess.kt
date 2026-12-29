package sh.omp.app.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

fun notificationsOn(context: Context): Boolean = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

/** Null while notifications reach the user; else what turns them on. Read again whenever the app comes back. */
@Composable
internal fun rememberNotificationFix(): (() -> Unit)? {
    val context = LocalContext.current
    var on by remember { mutableStateOf(notificationsOn(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { on = notificationsOn(context) }
    fun openSettings() = context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    var asked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        on = notificationsOn(context)
        // Android answers for the user once they have refused twice, or for an app built like this one.
        if (!granted && !on) openSettings()
    }
    if (on) return null
    return {
        if (Build.VERSION.SDK_INT >= 33 && !asked) {
            asked = true
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else openSettings()
    }
}
