package sh.omp.app

import sh.omp.app.ui.Limits
import sh.omp.app.acp.Limit
import sh.omp.app.acp.AccountLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import sh.omp.app.acp.Diff
import sh.omp.app.acp.Entry
import sh.omp.app.acp.FormPrompt
import sh.omp.app.acp.PermissionPrompt
import sh.omp.app.acp.Prompt
import sh.omp.app.acp.Transcript
import sh.omp.app.i18n.t
import sh.omp.app.ui.Composer
import sh.omp.app.ui.Hub
import sh.omp.app.ui.HubState
import sh.omp.app.ui.Projects
import sh.omp.app.ui.TaskActions
import sh.omp.app.ui.TaskScreen
import sh.omp.app.ui.TaskView
import java.io.File

private const val ANSWER = "환불할 때 할인 금액을 두 번 빼고 있었어요. 한 번만 빼도록 고쳤어요.\n\n주문을 저장할 때 이미 할인된 금액을 `total`에 넣는데, 환불 함수가 같은 할인을 다시 빼서 금액이 음수가 됐어요. **\"할인\"**이 결제 금액의 절반을 넘는 주문에서만 생기던 문제예요.\n\n- 환불 계산에서 할인을 한 번만 빼요\n- 금액이 0보다 작아지면 오류를 내고 멈춰요\n\n이미 음수로 기록된 환불이 12건 있어요."

private fun Transcript.update(json: String) = apply(Json.parseToJsonElement(json).jsonObject)

private fun Transcript.usage(used: Int, size: Int, cost: Double) = update("""{"sessionUpdate":"usage_update","used":$used,"size":$size,"cost":{"amount":$cost,"currency":"USD"}}""")

private fun Transcript.options(model: String) = update(
    """{"sessionUpdate":"config_option_update","configOptions":[
    {"id":"model","name":"Model","category":"model","type":"select","currentValue":"m0","options":[${(0..30).joinToString { """{"value":"m$it","name":"${if (it == 0) model else "Model $it"}","description":"provider/model-$it"}""" }}]},
    {"id":"thinking","name":"Thinking","category":"thought_level","type":"select","currentValue":"low","options":[{"value":"low","name":"low"},{"value":"xhigh","name":"xhigh"}]}]}""",
)

private fun tool(id: Int, title: String, intent: String?, status: String = "completed", kind: String = "execute", diffs: List<Diff> = emptyList(), output: String = "") =
    Entry.Tool("t$id", title, kind, status, output, diffs, null, intent)

private fun permission(command: String, why: String?, always: Boolean = true) = PermissionPrompt(
    "bash", command,
    listOfNotNull(PermissionPrompt.Option("1", "Allow", "allow_once"), PermissionPrompt.Option("2", "Always", "allow_always").takeIf { always }, PermissionPrompt.Option("3", "Reject", "reject_once")),
    why = why, command = command,
)

/** `task`, `task-ask`, `task-askLong`, `task-form`, `task-long`, `task-empty`, `task-new`, `task-stream`. */
@Composable
fun TaskSample(name: String) {
    val transcript = remember { Transcript().apply { fill(name) } }
    val prompts = remember {
        mutableStateListOf<Prompt<*>>().apply {
            if (name == "task-ask") { add(permission("npm run deploy -- --prod", "변경한 결제 모듈 배포")); add(permission("git push", null)) }
            if (name == "task-form") add(FormPrompt("어느 환경에 배포할까요?", Json.parseToJsonElement("""{"properties":{"where":{"type":"string","title":"환경"},"note":{"type":"string","title":"메모"}},"required":["where"]}""").jsonObject))
            if (name == "task-askLong") add(permission((1..60).joinToString("\n") { "echo $it ${"x".repeat(it * 3)}" } + "\nrm -rf ~/projects/old", "아주 긴 명령 ".repeat(20), always = false))
        }
    }
    var draft by remember { mutableStateOf(if (name == "task-long") "여러 줄로 쓴 글\n".repeat(12) else "") }
    val running = name != "task-long" && name != "task-empty"
    if (name == "task-stream") LaunchedEffect(Unit) {
        // Uneven, like a network.
        var i = 0
        var n = 0
        val text = ANSWER.repeat(3)
        while (i < text.length) {
            val end = (i + intArrayOf(6, 31, 4, 18, 52, 9)[n % 6]).coerceAtMost(text.length)
            transcript.update("""{"sessionUpdate":"agent_message_chunk","messageId":"s","content":{"type":"text","text":${JsonPrimitive(text.substring(i, end))}}}""")
            i = end
            delay(longArrayOf(90, 420, 60, 240, 520, 130)[n++ % 6])
        }
    }
    TaskScreen(
        TaskView(transcript, running, System.currentTimeMillis() - 72_000, prompts, draft.takeIf { name != "task-new" }, limits = { delay(500); LIMITS }),
        TaskActions({}, { draft = it }, { text, _ -> transcript.entries += Entry.User(text) }, {}, { _, _ -> }, {}),
    )
}

internal val LIMITS = (System.currentTimeMillis() + 7_500_000).let { soon ->
    Limits(listOf(AccountLimits("anthropic", "me@example.com", listOf(
        Limit("Claude 5 Hour", null, 0.62, null, null, "percent", soon),
        Limit("Claude 7 Day", null, 0.07, null, null, "percent", soon + 300_000_000),
        Limit("Extra usage", null, null, 4.5, null, "usd", null),
    ))))
}

/** The hub of the README's picture. */
@Composable
internal fun ShowHub(korean: Boolean) {
    fun say(ko: String, en: String) = if (korean) ko else en
    val state = remember {
        HubState(
            listOf(HubState.Waiting("w", say("결제 모듈 배포", "Deploy the payment module"), "npm run deploy -- --prod", {}) {}),
            listOf(HubState.Running("r", say("로그인 버그 수정", "Fix the login bug"), say("테스트 실행", "Running tests"), System.currentTimeMillis() - 252_000, 3, 5) {}),
            listOf(
                HubState.Done("a", say("회의록 정리", "Meeting notes"), say("답변 완료", "Answered"), say("12분 전", "12 min ago")) {},
                HubState.Done("b", say("README 다듬기", "Polish the README"), say("파일 2개 변경", "2 files changed"), say("오전 9:20", "9:20 AM")) {},
            ),
            assistant = HubState.Assistant(say("포켓 파이", "Pocket Pi"), say("오후 3시 회의 30분 전이에요", "Your 3 PM meeting starts in 30 minutes"), say("방금", "now"), 1, false) {},
        )
    }
    Hub(state, {}, {}) { SampleComposer("my-app") }
}

private fun Transcript.fill(name: String) {
    if (name == "task-new") return
    options(if (name == "task-long") "Some Provider Very Long Model Name With Preview Suffix 2026-12-30" else "Claude Opus 5.6")
    if (name == "task-empty") return
    title = if (name == "task-long") "환불 금액이 음수로 나오는 문제를 고치고 배포해 달라는 아주 긴 이름" else "결제 모듈 배포"
    if (name == "task-long") {
        entries += Entry.User("한 번에 아주 긴 글을 보냈을 때\n".repeat(30))
        entries += Entry.Thought("생각한 내용 ".repeat(40), null)
        entries += (1..40).map { tool(it, "cat " + "folder/".repeat(20) + "file$it.txt", null, if (it % 9 == 0) "failed" else "completed", "read", output = "x".repeat(400)) }
        entries += Entry.Agent("띄어쓰기없는글".repeat(60) + "\n\n| 이름 | 값 | 설명 |\n|---|---|---|\n| 결제 | 1 | " + "긴 설명 ".repeat(20) + "|\n\n```\n" + "val x = 1; ".repeat(30) + "\n```\n\n### 제목\n1. 하나\n2. 둘", null)
        entries += Entry.Notice("omp가 갑자기 멈췄어요. " + "자세한 이유 ".repeat(30), error = true)
        usage(967_000, 1_000_000, 1234.5)
        return
    }
    if (name == "task-draw") {
        entries += Entry.Agent(DRAWN, null)
        return
    }
    entries += Entry.User("환불 금액이 음수로 나오는 문제를 고치고 배포해 줘")
    entries += tool(1, "Edit refund.ts", "refund.ts 수정", kind = "edit", diffs = listOf(Diff("src/refund.ts", "a\n  total - discount - discount\nb", "a\n  total - discount\nb")))
    entries += tool(2, "npm test", "테스트 실행", output = "24 passed")
    if (name != "task-stream") {
        entries += Entry.Agent(ANSWER, null)
        entries += tool(3, "task", "서버 상태 확인", "in_progress")
        entries += tool(4, "task", "환불 기록 찾기", "in_progress")
    }
    update("""{"sessionUpdate":"plan","entries":[{"content":"a","status":"completed"},{"content":"b","status":"completed"},{"content":"c","status":"in_progress"}]}""")
    usage(420_000, 1_000_000, 1.84)
}

/** Diagrams and formulas, the last of each written wrong. */
private val DRAWN = """
질량과 에너지는 ${'$'}E=mc^2${'$'}이고, ${'$'}\frac{a}{b}${'$'}처럼 높은 것과 ${'$'}\sum_{i=1}^n x_i${'$'}도 줄 안에 들어가요. 값은 ${'$'}5예요.

${'$'}${'$'}
\int_0^\infty e^{-x^2}\,dx=\frac{\sqrt{\pi}}{2},\quad f(x)=\begin{cases}1&\text{양수일 때}\\0&\text{그 외}\end{cases}
${'$'}${'$'}

```mermaid
flowchart LR
  A[요청] --> B{되돌릴 수 있나}
  B -->|예| C[바로 실행]
  B -->|아니요| D[묻기]
  D -->|허용| C
```

```mermaid
sequenceDiagram
  participant U as 사용자
  participant P as 포켓 파이
  U->>P: 아침 소식
  P-->>U: 오늘 할 일
```

틀린 식 ${'$'}\frac{a}{${'$'}

```mermaid
이건 도표가 아님
둘째 줄
```
""".trimIndent()

@Composable
fun SampleComposer(name: String = "아주-긴-이름의-프로젝트-very-long-name") {
    val transcript = remember { Transcript().apply { options("Claude Opus 5.6") } }
    var draft by remember { mutableStateOf("") }
    val root = remember { File("/projects") }
    var project by remember { mutableStateOf(File(root, name)) }
    val projects = Projects(root, project) { project = it }
    Composer(transcript, false, draft, t("hub.input"), { draft = it }, { _, _ -> draft = "" }, {}, { _, _ -> }, projects = projects)
}
