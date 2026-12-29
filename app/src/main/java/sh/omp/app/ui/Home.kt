package sh.omp.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import sh.omp.app.App
import java.io.File

private val TABS = listOf("대화", "파일", "화면", "환경")

@Composable
fun Home(app: App) {
    val installed by app.environment.installed.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Surface(Modifier.fillMaxSize(), color = Palette.background) {
        Box(Modifier.systemBarsPadding().imePadding()) {
            if (!remember(installed) { app.environment.ready }) SetupScreen(app)
            else Workspace(app, tab) { tab = it }
        }
    }
}

@Composable
private fun Workspace(app: App, tab: Int, onTab: (Int) -> Unit) {
    val agent = app.agent
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(drawer.isOpen) { if (drawer.isOpen) agent.loadSessions() }
    BackHandler(tab != 0 && drawer.isClosed) { onTab(0) }
    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }

    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen || tab == 0,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Palette.panel) {
                Sessions(app) { onTab(0); scope.launch { drawer.close() } }
            }
        },
    ) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ scope.launch { drawer.open() } }) { Icon(Icons.Default.Menu, "세션 목록") }
                Column(Modifier.weight(1f)) {
                    Text(agent.transcript.title ?: "새 대화", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
                    Text(short(app, agent.project), style = Mono, color = Palette.muted, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                }
                IconButton({ agent.newSession(); onTab(0) }, enabled = !agent.running) { Icon(Icons.Default.Add, "새 대화") }
            }
            PrimaryTabRow(tab, containerColor = Palette.background) {
                TABS.forEachIndexed { i, name -> Tab(tab == i, { onTab(i) }, text = { Text(name, fontSize = 13.sp) }, unselectedContentColor = Palette.muted) }
            }
            when (tab) {
                0 -> Chat(agent, draft, { draft = it }, openEnvironment = { onTab(3) })
                1 -> Files(agent.project) { path ->
                    draft = (draft.trimEnd() + " @" + path.path + " ").trimStart()
                    onTab(0)
                }
                2 -> ScreenTab()
                else -> EnvironmentTab(app)
            }
        }
    }
}

private fun short(app: App, file: File) = file.path.replace(app.environment.home.path, "~")

@Composable
private fun Sessions(app: App, onDone: () -> Unit) {
    val agent = app.agent
    var naming by remember { mutableStateOf(false) }
    val projects = remember(naming, agent.project) {
        app.environment.projects.listFiles { file -> file.isDirectory }.orEmpty().sortedBy { it.name }
    }
    LazyColumn(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Heading("프로젝트", Modifier.weight(1f))
                TextButton({ naming = true }, enabled = !agent.running) { Text("새 프로젝트") }
            }
            if (agent.running) Muted("작업 중에는 다른 대화로 전환할 수 없습니다.")
        }
        items(listOf(app.environment.projects) + projects) { directory ->
            Entry(if (directory == app.environment.projects) "전체 프로젝트 폴더" else directory.name, null, directory == agent.project, !agent.running) {
                agent.openProject(directory)
                onDone()
            }
        }
        item {
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Heading("대화 기록", Modifier.padding(bottom = 6.dp))
            if (agent.sessions.isEmpty()) Muted("아직 대화 기록이 없습니다.")
        }
        items(agent.sessions, key = { it.id }) { session ->
            val detail = "${short(app, File(session.cwd))} · ${session.updatedAt.take(16).replace('T', ' ')}"
            Entry(session.title, detail, session.id == agent.currentSession, !agent.running) {
                agent.openSession(session)
                onDone()
            }
        }
    }
    if (naming) {
        var name by remember { mutableStateOf("") }
        // Trimmed here, not while typing: rewriting the field would break Hangul composition.
        val folder = name.trim()
        val valid = folder.isNotEmpty() && '/' !in folder && !folder.startsWith(".")
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("새 프로젝트") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("폴더 이름") }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = valid, onClick = {
                    val directory = File(app.environment.projects, folder).apply { mkdirs() }
                    naming = false
                    agent.openProject(directory)
                    onDone()
                }) { Text("만들기") }
            },
            dismissButton = { TextButton({ naming = false }) { Text("취소") } },
        )
    }
}

@Composable
private fun Entry(title: String, detail: String?, selected: Boolean, enabled: Boolean, onClick: () -> Unit) = Surface(
    color = if (selected) Palette.raised else Palette.panel,
    shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
) {
    Column(Modifier.padding(10.dp)) {
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
        if (detail != null) Text(detail, style = Mono, color = Palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
