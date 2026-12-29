package sh.omp.app.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import sh.omp.app.App
import sh.omp.app.acp.OmpLogin
import sh.omp.app.env.Bundle
import sh.omp.app.env.Environment
import sh.omp.app.env.InstallException

/** Installs outlive the screen that started them. */
private val installs = CoroutineScope(SupervisorJob() + Dispatchers.Main)

private class Installer(private val app: App) {
    var message by mutableStateOf<String?>(null)

    fun install(names: List<String>, refresh: Boolean = false, restart: Boolean = false) {
        message = null
        installs.launch {
            message = try {
                val failed = app.environment.install(names, refresh)
                if (restart) app.agent.restart()
                if (failed.isEmpty()) "설치가 끝났습니다." else "설치했지만 일부 설정을 마치지 못했습니다: ${failed.joinToString()}"
            } catch (e: InstallException) {
                e.message
            }
        }
    }
}

@Composable
private fun InstallState(app: App, installer: Installer) {
    val progress by app.environment.progress.collectAsState()
    progress?.let {
        Muted(it.label)
        LinearProgressIndicator({ it.fraction }, Modifier.fillMaxWidth())
    }
    installer.message?.let { Muted(it) }
}

@Composable
fun SetupScreen(app: App) {
    val installer = remember { Installer(app) }
    val progress by app.environment.progress.collectAsState()
    var chosen by remember { mutableStateOf(setOf("base", "node", "python")) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("π", fontSize = 44.sp, color = Palette.accent)
        Text("개발 환경 설치", fontSize = 22.sp)
        Muted("필요한 도구를 고르면 이 폰에 바로 설치합니다. 나중에 환경 탭에서 추가할 수도 있습니다. 기본 구성은 약 170MB를 내려받으니 Wi-Fi 연결을 권장합니다.")
        Environment.BUNDLES.forEach { bundle ->
            BundleRow(bundle) {
                Checkbox(bundle.id in chosen, { on -> chosen = if (on) chosen + bundle.id else chosen - bundle.id }, enabled = !bundle.required && progress == null)
            }
        }
        InstallState(app, installer)
        Button(
            { installer.install(Environment.BUNDLES.filter { it.id in chosen }.flatMap { it.packages }, restart = true) },
            Modifier.fillMaxWidth(), enabled = progress == null,
        ) { Text("설치 시작") }
    }
}

@Composable
private fun BundleRow(bundle: Bundle, action: @Composable () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(bundle.title, fontSize = 14.sp)
        Muted(bundle.detail)
    }
    action()
}

@Composable
fun EnvironmentTab(app: App) {
    val installer = remember { Installer(app) }
    val installed by app.environment.installed.collectAsState()
    val progress by app.environment.progress.collectAsState()
    val storage = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LoginPanel(app)
        KeysPanel(app)
        Panel(Modifier.fillMaxWidth()) {
            Heading("개발 도구")
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Environment.BUNDLES.filter { !it.required }.forEach { bundle ->
                    BundleRow(bundle) {
                        if (app.environment.has(bundle, installed)) Muted("설치 완료")
                        else OutlinedButton({ installer.install(bundle.packages) }, enabled = progress == null) { Text("설치") }
                    }
                }
                InstallState(app, installer)
            }
        }
        Panel(Modifier.fillMaxWidth()) {
            Heading("omp ${installed["omp"].orEmpty()}")
            Muted("업데이트하면 omp가 다시 시작됩니다.", Modifier.padding(vertical = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ installer.install(installed.keys.toList(), refresh = true, restart = true) }, enabled = progress == null && !app.agent.running) { Text("모두 업데이트") }
                OutlinedButton({ app.agent.restart() }, enabled = !app.agent.running) { Text("omp 재시작") }
            }
        }
        Panel(Modifier.fillMaxWidth()) {
            Heading("폰 저장소")
            Muted("허용하면 omp가 /storage/emulated/0 의 파일을 읽고 쓸 수 있습니다.", Modifier.padding(vertical = 6.dp))
            OutlinedButton({
                storage.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
            }) { Text("접근 허용") }
        }
    }
}

@Composable
private fun LoginPanel(app: App) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val login = remember {
        OmpLogin(scope, app.environment, openUrl = { url ->
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: ActivityNotFoundException) {
                // No browser: the message panel still tells the user to finish there.
            }
        }, onSignedIn = { app.agent.restart() })
    }
    var open by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    DisposableEffect(login) { onDispose { login.close() } }
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Heading("모델 제공사 로그인", Modifier.weight(1f))
            TextButton({ open = !open; if (open) login.open() else login.close() }) { Text(if (open) "닫기" else "열기") }
        }
        val models = app.agent.transcript.options.firstOrNull { it.id == "model" }?.choices.orEmpty()
        val names = models.map { it.value.substringBefore('/') }.distinct()
        if (names.isEmpty()) Muted("연결된 제공사가 없습니다.")
        else Text("연결됨: ${names.joinToString()} (모델 ${models.size}개)", color = Palette.good, fontSize = 13.sp)
        if (!open) return@Panel
        login.message?.let { Muted(it) }
        val providers = login.providers
        val chosen = login.chosen
        when {
            chosen != null -> {
                Text(chosen, Modifier.padding(vertical = 8.dp), fontSize = 14.sp)
                if (login.url != null) {
                    Muted("브라우저에서 로그인한 뒤 이 화면으로 돌아와 주세요.")
                    OutlinedButton({ login.openAgain() }) { Text("브라우저 다시 열기") }
                }
                TextButton({ login.open() }) { Text("다른 제공사 선택") }
            }
            providers == null && login.message == null -> Muted("불러오는 중입니다.")
            providers == null -> TextButton({ login.open() }) { Text("제공사 목록 다시 열기") }
            else -> {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("검색: claude, chatgpt, copilot") }, singleLine = true)
                providers.withIndex().filter { it.value.contains(query, true) }.take(12).forEach { (index, name) ->
                    Text(name, Modifier.fillMaxWidth().clickable { login.login(index) }.padding(vertical = 11.dp), fontSize = 14.sp)
                }
            }
        }
    }
    login.question?.let { question ->
        var value by remember(question) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = {},
            title = { Text("입력이 필요합니다", fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Muted(question)
                    if (login.url != null) Muted("브라우저에서 로그인을 마치면 이 창은 자동으로 닫힙니다. 닫히지 않을 때만 코드나 주소를 붙여 넣어 주세요.")
                    OutlinedTextField(value, { value = it })
                    if (login.url != null) TextButton({ login.openAgain() }) { Text("브라우저 다시 열기") }
                }
            },
            confirmButton = { TextButton({ login.answer(value.trim()) }, enabled = value.isNotBlank()) { Text("확인") } },
            dismissButton = { TextButton({ login.open() }) { Text("취소") } },
        )
    }
}

private val KEY_NAMES = listOf("ANTHROPIC_API_KEY", "OPENAI_API_KEY", "GEMINI_API_KEY", "OPENROUTER_API_KEY", "GH_TOKEN")

@Composable
private fun KeysPanel(app: App) {
    val variables by app.settings.variables.collectAsState()
    var editing by remember { mutableStateOf<String?>(null) }
    Panel(Modifier.fillMaxWidth()) {
        Heading("API 키 · 환경 변수")
        (KEY_NAMES + variables.keys).distinct().forEach { name ->
            Row(Modifier.fillMaxWidth().clickable { editing = name }.padding(vertical = 10.dp)) {
                Text(name, Modifier.weight(1f), style = Mono)
                Muted(if (name in variables) "저장 완료" else "미설정")
            }
        }
        TextButton({ editing = "" }) { Text("직접 추가") }
    }
    editing?.let { initial ->
        var name by remember(initial) { mutableStateOf(initial) }
        var value by remember(initial) { mutableStateOf("") }
        fun save(next: String?) {
            app.settings.setVariable(name, next)
            editing = null
            app.agent.restart()
        }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(initial.ifEmpty { "환경 변수" }, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (initial.isEmpty()) OutlinedTextField(name, { name = it.trim() }, label = { Text("이름") }, singleLine = true)
                    OutlinedTextField(value, { value = it }, label = { Text("값") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    Muted("저장하면 omp가 다시 시작됩니다.")
                }
            },
            confirmButton = {
                TextButton({ save(value.trim()) }, enabled = value.isNotBlank() && ENV_NAME.matches(name) && !app.agent.running) { Text("저장") }
            },
            dismissButton = {
                if (name in variables) TextButton({ save(null) }, enabled = !app.agent.running) { Text("삭제") }
                else TextButton({ editing = null }) { Text("취소") }
            },
        )
    }
}

private val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
