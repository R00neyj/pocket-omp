package sh.omp.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import sh.omp.app.screen.ScreenService

@Composable
fun ScreenTab() {
    val context = LocalContext.current
    val connected by ScreenService.connected.collectAsState()
    val control by ScreenService.control.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel(Modifier.fillMaxWidth(), if (control) Palette.accent else Palette.line) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Heading("에이전트 화면 조작")
                    Muted(if (!connected) "접근성 권한이 필요합니다." else if (control) "켜져 있습니다. 화면 위 배지를 누르면 바로 중지됩니다." else "꺼져 있습니다.")
                }
                Switch(control, { ScreenService.setControl(it) }, enabled = connected)
            }
        }
        if (!connected) Panel(Modifier.fillMaxWidth()) {
            Heading("접근성 켜기")
            Muted("설치된 앱 → omp 화면 조작을 차례로 눌러 켜 주세요. \"제한된 설정\" 안내가 나오면 앱 정보의 ⋮ 메뉴에서 '제한된 설정 허용'을 먼저 눌러 주세요.", Modifier.padding(vertical = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("접근성 설정") }
                OutlinedButton({
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                }) { Text("앱 정보") }
            }
        }
        Panel(Modifier.fillMaxWidth()) {
            Heading("알아둘 점")
            Muted(
                "• 켜진 동안 에이전트가 읽은 화면과 스크린샷은 선택한 모델 제공사로 전송됩니다.\n" +
                    "• 탭과 입력은 건별 승인 없이 실행됩니다. 설정, 설치, 문자, 인증 앱과 주요 금융·결제 앱은 막혀 있지만 모든 앱을 막지는 못합니다. 이런 앱을 쓰기 전에는 꺼 주세요.\n" +
                    "• 비밀번호 칸의 내용은 화면 목록에서 제외됩니다. 비밀번호 칸이 보이면 스크린샷도 찍지 않습니다.\n" +
                    "• omp 앱 자체는 에이전트가 읽거나 누를 수 없습니다.\n" +
                    "• 앱을 다시 시작하면 꺼진 상태로 돌아갑니다.",
                Modifier.padding(top = 6.dp),
            )
        }
    }
}
