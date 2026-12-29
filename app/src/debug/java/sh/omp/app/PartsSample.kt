package sh.omp.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import sh.omp.app.i18n.t
import sh.omp.app.ui.Banner
import sh.omp.app.ui.ButtonKind
import sh.omp.app.ui.Card
import sh.omp.app.ui.Empty
import sh.omp.app.ui.Field
import sh.omp.app.ui.FieldKind
import sh.omp.app.ui.Heading
import sh.omp.app.ui.LocalOnCard
import sh.omp.app.ui.Mark
import sh.omp.app.ui.MarkIcon
import sh.omp.app.ui.MarkRow
import sh.omp.app.ui.Muted
import sh.omp.app.ui.Notice
import sh.omp.app.ui.Notices
import sh.omp.app.ui.OmpButton
import sh.omp.app.ui.ProgressBar
import sh.omp.app.ui.SearchField
import sh.omp.app.ui.Type
import sh.omp.app.ui.colors
import sh.omp.app.ui.space12
import sh.omp.app.ui.space16
import sh.omp.app.ui.space8

private val long = "환불 금액이 음수로 나오는 문제를 고치고 배포한 다음 담당자에게 알려 주는 아주 긴 이름 ".repeat(3).trim()
private val unbroken = "https://example.com/" + "averyveryverylongpathwithoutanybreak/".repeat(4)
private val manyLines = List(12) { "${it + 1}번째 줄: 값을 읽고 닭볶음탕 👨‍👩‍👧 ㅋㅋ" }.joinToString("\n")

/** Every field, feedback and selection part in every state, once on the pane and once on a card. */
@Composable
fun PartsSample() {
    val notices = remember { Notices() }
    Box(Modifier.fillMaxSize().background(colors.pane).safeDrawingPadding().imePadding()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(space16),
            verticalArrangement = Arrangement.spacedBy(space16),
        ) {
            Heading("pane")
            Parts(notices)
            Heading("card")
            Card(Modifier.fillMaxWidth()) {
                CompositionLocalProvider(LocalOnCard provides true) {
                    Column(verticalArrangement = Arrangement.spacedBy(space16)) { Parts(notices) }
                }
            }
        }
        Notice(notices, Modifier.align(Alignment.BottomCenter).padding(space16))
    }
}

@Composable
private fun Parts(notices: Notices) {
    Fields()
    Searches()
    Feedbacks(notices)
    Marks()
}

/** A field that keeps what is typed into it. */
@Composable
private fun Editable(
    label: String,
    initial: String = "",
    kind: FieldKind = FieldKind.Line,
    hint: String? = null,
    help: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    onDone: (() -> Unit)? = null,
) {
    var value by rememberSaveable { mutableStateOf(initial) }
    Field(value, { value = it }, label, kind = kind, hint = hint, help = help, error = error, enabled = enabled, onDone = onDone)
}

@Composable
private fun Fields() {
    Editable("비어 있음 (선택)", hint = "my-app", help = "누르면 ‘쓰는 중’ 모양이 돼요")
    Editable("채워짐", "my-app")
    // Fixing the value clears the error at once.
    var name by rememberSaveable { mutableStateOf("my app") }
    Field(name, { name = it }, "오류", help = "띄어쓰기 없이 적어 주세요", error = "띄어쓰기는 쓸 수 없어요".takeIf { ' ' in name })
    Editable("확인하는 중", "https://example.com", help = t("field.checking"))
    Editable("쓸 수 없음, 비어 있음", hint = "my-app", help = "연결한 뒤에 쓸 수 있어요", enabled = false)
    Editable("쓸 수 없음, 채워짐", "my-app", help = "작업 중에는 바꿀 수 없어요", enabled = false)
    Field("https://example.com/callback", null, "읽기만")
    Field("", null, "읽기만, 빈 값")
    Field(unbroken, null, "읽기만, 긴 값")
    Editable(long, unbroken, help = long, error = long)
    Editable("공백만", "   ")
    Editable("여러 줄, 비어 있음", kind = FieldKind.Lines, hint = "지켜볼 일을 적어 주세요")
    Editable("여러 줄, 8줄 넘음", manyLines, FieldKind.Lines)
    Editable("여러 줄, 쓸 수 없음", manyLines, FieldKind.Lines, enabled = false)
    Editable("가린 값, 비어 있음", kind = FieldKind.Secret, hint = "sk-")
    Editable("가린 값", "sk-1234567890abcdef", FieldKind.Secret)
    Editable("가린 값, 오류", "sk", FieldKind.Secret, error = "키가 너무 짧아요")
    Editable("가린 값, 쓸 수 없음", "sk-1234", FieldKind.Secret, enabled = false)
    Editable("숫자", "1234567", FieldKind.Number)
    Editable("코드 (마지막 칸)", "ABCD-1234 한글", FieldKind.Code, hint = "XXXX-XXXX", onDone = {})
}

@Composable
private fun Searches() {
    var empty by rememberSaveable { mutableStateOf("") }
    SearchField(empty, { empty = it }, "작업 검색")
    var query by rememberSaveable { mutableStateOf("결제") }
    SearchField(query, { query = it }, "작업 검색")
    if (query.isNotEmpty()) Empty(t("field.no_match", "query" to query), t("field.clear_search")) { query = "" }
}

@Composable
private fun Feedbacks(notices: Notices) {
    OmpButton("알림, 버튼 없음", { notices.show("저장했어요") }, kind = ButtonKind.Quiet)
    OmpButton("알림, 되돌리기", { notices.show("작업을 옮겼어요", "되돌리기") }, kind = ButtonKind.Quiet)
    OmpButton("알림, 긴 글", { notices.show(long, "되돌리기") }, kind = ButtonKind.Quiet)

    Banner("인터넷에 연결되어 있지 않아요", t("common.retry")) {}
    Banner(long, "아주 긴 이름의 버튼을 눌러 주세요") {}

    listOf(0f, 0.004f, 0.999f, 1f, 1.3f, Float.NaN).forEach { ProgressBar(it, "$it") }
    var fraction by remember { mutableFloatStateOf(0.42f) }
    ProgressBar(fraction, long)
    Row(horizontalArrangement = Arrangement.spacedBy(space8)) {
        OmpButton("뒤로 (그대로)", { fraction -= 0.2f }, Modifier.weight(1f), ButtonKind.Quiet)
        OmpButton("앞으로", { fraction += 0.2f }, Modifier.weight(1f), ButtonKind.Quiet)
    }

    Empty("이 폴더는 비어 있어요")
    Empty("연결한 AI가 없어요", "AI 연결하기") {}
    Empty(long, long) {}
}

@Composable
private fun Marks() {
    Row(horizontalArrangement = Arrangement.spacedBy(space12), verticalAlignment = Alignment.CenterVertically) {
        for (mark in Mark.entries) for (on in listOf(true, false)) for (enabled in listOf(true, false)) MarkIcon(mark, on, enabled)
    }
    for (mark in Mark.entries) {
        Muted(mark.name)
        Toggle(mark, "화면 조작", "켜져 있어요", true)
        Toggle(mark, "화면 조작", "꺼져 있어요", false)
        Toggle(mark, "쓸 수 없음, 켜짐", "접근성을 켜야 바꿀 수 있어요", true, enabled = false)
        Toggle(mark, "쓸 수 없음, 꺼짐", "접근성을 켜야 쓸 수 있어요", false, enabled = false)
        Column {
            Toggle(mark, "오류", "꺼져 있어요", false)
            Text("설정을 바꾸지 못했어요", color = colors.red, style = Type.caption)
        }
        Toggle(mark, long, unbroken, true)
        Toggle(mark, "", null, false)
        Toggle(mark, "여러 줄\n두 번째 줄", manyLines, true)
    }
}

@Composable
private fun Toggle(mark: Mark, title: String, detail: String?, initial: Boolean, enabled: Boolean = true) {
    var on by rememberSaveable { mutableStateOf(initial) }
    MarkRow(mark, title, detail, on, { on = it }, enabled = enabled)
}
