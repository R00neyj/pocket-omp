# omp 보조 앱

omp가 조작할 앱을 사용자에게 보이지 않는 화면에서 연다. Shizuku 같은 다른 앱은 필요 없다. 안전 규칙은 [safety](../docs/safety.md), 화면 모양은 [screen-control](../docs/design/screens/screen-control.md#보조-앱)에 있다.

## 구조

```
omp 앱 BackScreen ─ContentProvider.call→ Gate → Screen(규칙) → Link(adb) ─stdin/stdout→ server.Main(셸)
```

- `app/Gate`: 들어오는 길은 이것 하나다. 서명과 패키지 이름을 확인한다. omp 앱이 쥐고 있는 동안 안드로이드가 이 프로세스를 살려 둔다.
- `app/Screen`: 무엇을 해도 되는지 정한다. 막은 앱, 앱별 허용, 멈추기, 횟수 제한, 넘기기.
- `app/Link`, `Adb`: 폰 자신의 adb에 127.0.0.1로 붙어 서버를 띄운다. 안 되면 폰 자신의 Wi-Fi 주소로 붙는다. 연결이 끊기면 서버와 화면도 사라진다.
- `app/Pages`: 준비, 상태, 묻기 화면.
- `server/`: `app_process`가 셸 권한으로 실행한다. 한 줄에 JSON 하나를 받아 하나를 답한다. 허용 여부는 정하지 않는다. 시작은 `app/Link`에 있다.
- 테마, 버튼, 행성, 막은 앱 목록은 `build.gradle.kts`의 `Shared`가 `app`에서 복사한다.

## 서버만 시험하기

```
printf '%s\n' '{"do":"open","app":"com.google.android.calculator"}' '{"do":"see"}' '{"do":"close"}' |
  adb shell -T 'CLASSPATH=$(pm path sh.omp.helper.dev | cut -d: -f2) app_process / sh.omp.helper.server.Main'
```

## 알아 둘 것

- 화면을 읽는 데 `UiAutomation`을 쓴다. 한 번에 하나만 연결할 수 있어서 `uiautomator dump`와 함께 쓰면 둘 중 하나가 실패한다.
- 폰 화면이 꺼지면 안드로이드가 보이지 않는 화면의 입력도 막는다. 그 화면을 깨우면 폰 화면도 켜진다.
- 무선 디버깅은 Wi-Fi에서만 켜진다.
- 화면 크기는 720 x 1280이다. omp에게 보내는 그림의 픽셀과 좌표가 같다.

## 가져온 것

`src/main/assets/NOTICE`에 있다. scrcpy에서 셸 프로세스 준비, 화면 플래그, 앱 시작, 입력을, libadb-android에서 adb 프로토콜과 페어링을 가져왔다.
