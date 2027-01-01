package sh.omp.helper.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.text.Collator
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.omp.app.ui.ButtonKind
import sh.omp.app.ui.Card
import sh.omp.app.ui.HeroPlanet
import sh.omp.app.ui.Mark
import sh.omp.app.ui.MarkRow
import sh.omp.app.ui.OmpButton
import sh.omp.app.ui.OmpIconButton
import sh.omp.app.ui.OmpTheme
import sh.omp.app.ui.Pair
import sh.omp.app.ui.PlanetState
import sh.omp.app.ui.RowCard
import sh.omp.app.ui.RowShape
import sh.omp.app.ui.Tap
import sh.omp.app.ui.Type
import sh.omp.app.ui.colors
import sh.omp.app.ui.pressable
import sh.omp.app.ui.space12
import sh.omp.app.ui.space16
import sh.omp.app.ui.space24
import sh.omp.app.ui.space4
import sh.omp.app.ui.space8
import sh.omp.helper.R

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { OmpTheme { Home(application as Helper) } }
    }
}

/** Moves the app omp prepared to the user's screen. */
class HandActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val screen = (application as Helper).screen
        thread {
            screen.hand()
            runOnUiThread { finish() }
        }
    }
}

/** A question of [Screen], over whatever the user has in front. */
class AskActivity : ComponentActivity() {
    override fun onStop() {
        super.onStop()
        // Left without an answer: the notification leads back to it.
        val helper = application as Helper
        helper.screen.question.value?.let(helper.notices::ask)
    }

    override fun onStart() {
        super.onStart()
        (application as Helper).notices.answered()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Another app must not draw over the buttons and pass the tap through.
        window.decorView.filterTouchesWhenObscured = true
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        val screen = (application as Helper).screen
        setContent {
            OmpTheme {
                val question by screen.question.collectAsState()
                val now = question
                LaunchedEffect(now == null) { if (now == null) finish() }
                if (now != null) key(now) { Ask(now, screen.label(now.app), ::finish) }
            }
        }
    }
}

private const val ARM_MS = 800L

/** The same order as the app's own sheets: the question, what it means, then the two answers. */
@Composable
private fun Ask(question: Question, app: String, onLeave: () -> Unit) {
    // A finger aimed at what was there before must not decide.
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(ARM_MS); armed = true }
    fun reply(yes: Boolean) { if (armed) question.reply(yes) }
    BackHandler(onBack = onLeave)
    Box(Modifier.fillMaxSize().background(colors.scrim).clickable(null, null) {}, Alignment.BottomCenter) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().background(colors.card, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .navigationBarsPadding().padding(start = space16, end = space16, top = space16, bottom = space12),
            Arrangement.spacedBy(space8),
        ) {
            Text(stringResource(question.title, app), Modifier.semantics { heading() }, style = Type.heading, color = colors.ink)
            Text(
                stringResource(
                    when (question.kind) {
                        Question.Kind.First -> R.string.ask_first_why
                        Question.Kind.Again -> R.string.ask_again_why
                        Question.Kind.Many -> R.string.ask_many_why
                    },
                ),
                style = Type.body, color = colors.ink2,
            )
            Pair(
                stringResource(R.string.refuse), { reply(false) },
                stringResource(if (question.kind == Question.Kind.First) R.string.allow else R.string.go_on), { reply(true) },
                Modifier.fillMaxWidth().padding(top = space4),
            )
        }
    }
}

private enum class Page { Home, Setup, Licenses }

@Composable
private fun Home(helper: Helper) {
    val paired by helper.store.paired.collectAsState()
    var page by rememberSaveable { mutableStateOf(Page.Home) }
    LaunchedEffect(paired) { if (paired && page == Page.Setup) page = Page.Home }
    BackHandler(page != Page.Home) { page = Page.Home }
    when {
        page == Page.Licenses -> Licenses { page = Page.Home }
        !paired || page == Page.Setup -> Setup(helper)
        else -> Status(helper, { page = Page.Setup }) { page = Page.Licenses }
    }
}

/** The planet, a title and what belongs to it, as on the app's first start; [bottom] stays above the navigation bar. */
@Composable
private fun Frame(state: PlanetState, title: String, body: String, bottom: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) =
    Box(Modifier.fillMaxSize().background(colors.pane), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                HeroPlanet(state, colors.isLight)
                Column(Modifier.padding(start = space16, end = space16, bottom = space24), Arrangement.spacedBy(space8)) {
                    Text(title, Modifier.padding(horizontal = space4).semantics { heading() }, style = Type.title, color = colors.ink)
                    Text(body, Modifier.padding(start = space4, end = space4, bottom = space4), style = Type.body, color = colors.ink2)
                    content()
                    if (bottom == null) Box(Modifier.navigationBarsPadding())
                }
            }
            if (bottom != null) Box(Modifier.navigationBarsPadding().padding(horizontal = space16, vertical = space12)) { bottom() }
        }
    }

private class Step(val title: Int, val why: Int, val done: Boolean, val action: Int, val run: () -> Unit)

@Composable
private fun Setup(helper: Helper) {
    val context = LocalContext.current
    // Everything here is changed outside this app, so it is looked at anew on every return.
    var looks by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        looks++
        onPauseOrDispose {}
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        looks++
        // Refused for good, Android no longer asks.
        if (!granted) context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    }
    val askNetwork = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { looks++ }
    val steps = remember(looks) {
        val link = helper.link
        listOfNotNull(
            if (Build.VERSION.SDK_INT < 33) null else Step(R.string.step_notices, R.string.step_notices_why, context.has(Manifest.permission.POST_NOTIFICATIONS), R.string.allow) {
                ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            if (Build.VERSION.SDK_INT < 37) null else Step(R.string.step_network, R.string.step_network_why, context.has(Manifest.permission.ACCESS_LOCAL_NETWORK), R.string.allow) {
                askNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            },
            Step(R.string.step_wifi, R.string.step_wifi_why, link.wifi(), R.string.open_settings) { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) },
            Step(R.string.step_developer, R.string.step_developer_why, link.developer(), R.string.open_settings) { context.startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) },
            Step(R.string.step_debugging, R.string.step_debugging_why, link.debuggingOn(), R.string.open_settings) { context.startActivity(debugging()) },
            Step(R.string.step_pair, R.string.step_pair_why, false, R.string.start_pairing) {
                helper.notices.pairing(R.string.pair_ask)
                context.startActivity(debugging())
            },
        )
    }
    val next = steps.first { !it.done }
    Frame(PlanetState.Idle, stringResource(R.string.setup_title), stringResource(R.string.setup_body), { OmpButton(stringResource(next.action), next.run) }) {
        RowCard {
            steps.forEachIndexed { i, step ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = space8), Arrangement.spacedBy(space12), Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp), Alignment.Center) {
                        if (step.done) Icon(Icons.Outlined.Check, stringResource(R.string.done), Modifier.size(22.dp), tint = colors.ink3)
                        else Text("${i + 1}", style = Type.bodyStrong, color = if (step === next) colors.ink else colors.ink3)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(step.title), style = if (step === next) Type.bodyStrong else Type.body, color = if (step === next) colors.ink else colors.ink3)
                        // Only what is to be done now is explained.
                        if (step === next) Text(stringResource(step.why), style = Type.caption, color = colors.ink2)
                    }
                }
            }
        }
    }
}

private fun Context.has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** Developer options, scrolled to wireless debugging where the phone's settings know how. */
private fun debugging() = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
    .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", "toggle_adb_wireless") })

@Composable
private fun Status(helper: Helper, onPair: () -> Unit, onLicenses: () -> Unit) {
    val screen = helper.screen
    val now by screen.now.collectAsState()
    val question by screen.question.collectAsState()
    val on by helper.store.on.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val (title, body) = when (val n = now) {
        is Now.Working -> stringResource(R.string.working, screen.label(n.app)) to stringResource(R.string.working_why)
        is Now.Handed -> stringResource(R.string.handed, screen.label(n.app)) to stringResource(R.string.handed_note)
        Now.Idle -> if (on) stringResource(R.string.idle) to stringResource(R.string.idle_body) else stringResource(R.string.off) to stringResource(R.string.off_body)
    }
    val planet = if (question != null || now is Now.Handed) PlanetState.Wait else if (now is Now.Working) PlanetState.Run else PlanetState.Idle
    Frame(planet, if (question != null) stringResource(R.string.waiting) else title, question?.let { stringResource(it.title, screen.label(it.app)) } ?: body) {
        if (question != null) OmpButton(stringResource(R.string.ask_open), { context.startActivity(Intent(context, AskActivity::class.java)) })
        if (now != Now.Idle) Live(screen, now) { context.startActivity(Intent(context, HandActivity::class.java)) }
        var checking by remember { mutableStateOf(false) }
        var checked by remember { mutableStateOf(false) }
        var trouble by remember { mutableStateOf<Trouble?>(null) }
        RowCard {
            MarkRow(Mark.Switch, stringResource(R.string.use), stringResource(R.string.use_why), on, screen::setOn)
            NavRow(
                stringResource(R.string.check),
                when (trouble?.code) {
                    null -> if (checking) stringResource(R.string.checking) else if (checked) stringResource(R.string.check_ok) else null
                    "NO_WIFI" -> stringResource(R.string.trouble_NO_WIFI)
                    "DEBUGGING_OFF" -> stringResource(R.string.trouble_DEBUGGING_OFF)
                    "NOT_SET_UP" -> stringResource(R.string.trouble_NOT_SET_UP)
                    else -> stringResource(R.string.trouble_other)
                },
                wrong = trouble != null, enabled = !checking,
            ) {
                checking = true
                trouble = null
                scope.launch {
                    trouble = withContext(Dispatchers.IO) { screen.check() }
                    checked = true
                    checking = false
                }
            }
            // The phone's own words: what to do about them differs from phone to phone.
            trouble?.takeIf { it.code !in EXPLAINED }?.let {
                SelectionContainer { Text("${it.code}: ${it.message}", Modifier.fillMaxWidth().padding(bottom = space12), style = Type.code, color = colors.ink2) }
            }
            NavRow(stringResource(R.string.again), onClick = onPair)
        }
        Allowed(helper)
        Card(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.notes), style = Type.bodyStrong, color = colors.ink)
            NOTES.forEach { Text("• " + stringResource(it), style = Type.caption, color = colors.ink2) }
        }
        RowCard { NavRow(stringResource(R.string.licenses), onClick = onLicenses) }
    }
}

/** Troubles whose sentence says all there is to say. */
private val EXPLAINED = setOf("NO_WIFI", "DEBUGGING_OFF", "NOT_SET_UP")

private val NOTES = listOf(R.string.note_sent, R.string.note_blocked, R.string.note_password, R.string.note_awake, R.string.note_debugging, R.string.note_key)

/** What omp is doing right now, for the user to watch, stop or take over. */
@Composable
private fun Live(screen: Screen, now: Now, onTake: () -> Unit) {
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                withContext(Dispatchers.IO) {
                    screen.glance()?.let { Base64.decode(it, Base64.NO_WRAP) }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                }?.let { picture = it.asImageBitmap() }
                delay(1_000)
            }
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(space12)) {
            Box(Modifier.width(144.dp).aspectRatio(9f / 16f).clip(RoundedCornerShape(8.dp)).background(colors.pane)) {
                picture?.let { Image(it, null, Modifier.fillMaxSize()) }
            }
            Column(Modifier.weight(1f).align(Alignment.Bottom), Arrangement.spacedBy(space8)) {
                if (now is Now.Handed) Text(now.what, style = Type.body, color = colors.ink)
                OmpButton(stringResource(R.string.take), onTake, kind = if (now is Now.Handed) ButtonKind.Primary else ButtonKind.Quiet)
                OmpButton(stringResource(R.string.stop), screen::stop, kind = ButtonKind.Stop)
            }
        }
    }
}

@Composable
private fun Allowed(helper: Helper) {
    val allowed by helper.store.allowed.collectAsState()
    val apps = remember(allowed) {
        val collator = Collator.getInstance()
        allowed.map { it to helper.screen.label(it) }.sortedWith { a, b -> collator.compare(a.second, b.second) }
    }
    Card(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.allowed), style = Type.bodyStrong, color = colors.ink)
        if (apps.isEmpty()) Text(stringResource(R.string.allowed_empty), style = Type.caption, color = colors.ink3)
        for ((app, label) in apps) key(app) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(space8), Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = Type.body, color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                OmpIconButton(Icons.Outlined.Close, stringResource(R.string.remove, label), { helper.store.setAllowed(app, false) })
            }
        }
    }
}

@Composable
private fun NavRow(title: String, detail: String? = null, wrong: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().pressable(onClick, enabled = enabled, shape = RowShape, role = Role.Button, tap = Tap.Press).heightIn(min = 48.dp).padding(vertical = space8),
    Arrangement.spacedBy(space12), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = Type.body, color = colors.ink)
        if (detail != null) Text(detail, style = Type.caption, color = if (wrong) colors.red else colors.ink3)
    }
    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(22.dp), tint = colors.ink3)
}

@Composable
private fun Licenses(onBack: () -> Unit) {
    val context = LocalContext.current
    val texts = remember { listOf("NOTICE", "licenses/Apache-2.0.txt", "licenses/LGPL-3.0.txt", "licenses/Pretendard-OFL.txt", "licenses/JetBrainsMono-OFL.txt").map { name -> context.assets.open(name).bufferedReader().use { it.readText() } } }
    Box(Modifier.fillMaxSize().background(colors.pane).statusBarsPadding(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = space4), verticalAlignment = Alignment.CenterVertically) {
                OmpIconButton(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back), onBack)
                Text(stringResource(R.string.licenses), Modifier.semantics { heading() }, style = Type.heading, color = colors.ink)
            }
            Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(space16), Arrangement.spacedBy(space24)) {
                texts.forEach { Text(it.trim(), style = Type.caption, color = colors.ink2) }
            }
        }
    }
}
