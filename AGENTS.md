# pocket-omp

안드로이드 폰에서 omp(oh-my-pi)를 네이티브로 실행하는 앱. Kotlin + Jetpack Compose. 모듈은 앱(`app`)과 보이지 않는 화면을 맡는 보조 앱(`helper`) 두 개다.

## 현황

무엇이 끝났고 다음에 무엇을 할지는 [현황](docs/STATUS.md)에 있다. 일을 시작하기 전에 본다. 새 기능을 커밋할 때 함께 고친다.

## 디자인

화면을 만들거나 고치기 전에 [docs/design/DESIGN.md](docs/design/DESIGN.md)를 먼저 읽는다. 공통 규칙과 문서 목록이 있다. 나머지 디자인 문서는 그 목록에서 지금 하는 일에 필요한 것만 연다. 한꺼번에 모두 읽지 않는다.

삭제, 해제 같은 버튼을 넣기 전에는 [파괴적 동작 규칙](docs/design/components/feedback.md#파괴적-동작)을 따른다.

모양은 [시안](docs/design/index.html)을 브라우저로 열어 확인한다. 시안은 HTML이지만 앱은 Compose로 만든다.

## 문구 규칙

- 앱 화면, 알림, 오류에 글을 넣기 전에 [문구 기준](docs/design/writing.md)을 본다. "-해요"체로 쓰고 음슴체("-함", "-됨")를 쓰지 않는다.
- 에이전트가 읽는 문구(MCP 도구 설명과 결과, `ScreenException`)는 영어로 쓴다.
- 화면의 문장은 코드에 직접 쓰지 않고 한국어와 영어 파일에 함께 넣는다. 방식은 [언어 문서](docs/design/foundations/i18n.md)에 있다.
- 코드 주석은 영어로, 코드만 봐서는 알 수 없는 이유만 적는다.

## 연결

캘린더, 알림, 메일 같은 앱과 서비스를 연결하기 전에 [연결 문서](docs/connections.md)의 순서를 본다.

## 안전

도구를 더하거나 승인, 화면 조작, 예약 실행, 토큰을 다루기 전에 [안전 규칙](docs/safety.md)을 읽는다. 상태가 바뀌면 그 문서의 표도 고친다.

## 구조

- `env/`: Termux 패키지와 omp를 앱 데이터 폴더에 설치하고 프로세스 환경을 만든다.
- `acp/`: `omp acp`를 자식 프로세스로 띄워 JSON-RPC로 대화한다. `Transcript`가 화면에 보이는 대화 상태다. 로그인만 `omp login`을 쓴다.
- `mcp/`: 폰 기능(화면, 앱, 링크, 패키지 설치)을 에이전트에게 MCP 도구로 제공한다. 127.0.0.1 전용이며 토큰이 필요하다.
- `screen/`: 접근성 서비스. 화면을 읽고 누른다.
- `ui/`: Compose 화면.
- `helper/`: 따로 설치하는 보조 앱. 무선 디버깅 열쇠를 갖고 보이지 않는 화면을 만든다. 테마, 버튼, 행성, 막은 앱 목록은 빌드할 때 `app`의 파일을 복사해 쓰므로 `app`에서 고친다. 구조는 [helper/README.md](helper/README.md)에 있다.

## 커밋

[Conventional Commits 1.0.0](https://www.conventionalcommits.org/en/v1.0.0/)을 쓴다. 영역은 꼭 적는다.

```
feat(ui): stream replies at an even pace

Chunks arrive in uneven bursts, which made text jump.
```

- 종류: `feat`(새 기능), `fix`(오류 수정), `refactor`(동작은 그대로), `perf`, `test`, `docs`, `build`, `ci`, `chore`, `revert`. 앱을 쓰는 사람에게 달라지는 것이 있을 때만 `feat`과 `fix`를 쓴다.
- 영역: `env`, `acp`, `mcp`, `screen`, `ui`, `i18n`, `design`(디자인 문서와 시안), `app`(여러 곳), `repo`(저장소 설정과 규칙).
- 제목은 영어 명령형으로 72자까지, 마침표 없이 쓴다. 무엇이 달라지는지 적고 파일 이름을 늘어놓지 않는다.
- 이유가 바로 보이지 않으면 본문에 이유를 적는다. 모르는 이유를 지어내지 않는다.
- 커밋 하나에는 목적 하나만 담는다. 동작을 바꾸는 일과 정리하는 일은 나눈다.
- 쓰던 것이 깨지면 `feat(env)!:`처럼 `!`를 붙이고 본문에 `BREAKING CHANGE:`로 할 일을 적는다.
- 개인 정보가 담긴 캡처, 기기 주소, 토큰은 올리지 않는다.

제목은 훅이 검사한다. 레포를 받은 뒤 한 번 실행한다: `git config core.hooksPath .githooks`

## 브랜치와 배포

혼자 개발하므로 `main` 하나만 쓴다. PR은 만들지 않는다.

- `main`에 바로 커밋하고 푸시한다. 앱 코드를 바꿨으면 푸시하기 전에 빌드와 테스트가 통과해야 한다.
- 버릴 수도 있는 실험이나 며칠 동안 앱이 깨지는 작업만 `try/이름` 브랜치에서 한다. 끝나면 `main`에 합치고 지운다.
- 푸시한 커밋은 고쳐 쓰지 않는다. 잘못된 커밋은 `git revert`로 되돌린다.
- 폰에서 확인한 버전에만 `v0.1.0` 같은 태그를 붙인다. 태그를 푸시하면 GitHub Actions가 서명한 APK를 Releases에 올린다. 순서는 [배포 문서](docs/release.md)에 있다.

## 바꾸면 안 되는 것

- `applicationId`는 `com.termux`와 같은 10글자여야 한다. 실행 파일 안의 경로를 같은 길이로 치환하기 때문이다.
- `targetSdk`는 28로 둔다. 29부터는 앱 데이터 폴더의 파일을 실행할 수 없다. 그래서 Play 스토어에는 올릴 수 없다.
- 에이전트가 omp 앱 자신의 화면을 읽거나 누르지 못하게 막는다. 승인 버튼을 스스로 누를 수 있기 때문이다. 같은 이유로 알림에 승인 버튼을 넣지 않고, 조작 창에서 승인을 묻는 동안에는 화면을 누르지 못하게 한다.
- 화면 조작은 앱을 시작할 때마다 꺼진 상태여야 한다.
- 보이지 않는 화면의 제한(막은 앱, 앱별 허용, 멈추기, 횟수)은 보조 앱에 둔다. 본 앱은 omp와 UID가 같아 속은 omp가 건너뛸 수 있다. 무선 디버깅 열쇠를 본 앱으로 옮기지 않는다.
- 비밀번호 칸의 내용은 화면 읽기 결과에 넣지 않는다.
- 사용자의 기존 Termux 앱(`com.termux`)은 건드리지 않는다.

## agy

두 번째 엔진이다. 설치, 로그인, 승인, omp와 다른 점은 [agy 문서](docs/agy.md)에 있다. 대화 화면과 MCP 도구는 omp와 같이 쓴다.

## 빌드와 검증

Android SDK 37.2와 JDK 21이 필요하다. SDK 위치는 `local.properties`의 `sdk.dir`에 적는다.

```
./gradlew :app:testDebugUnitTest :app:assembleDebug :helper:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

폰 안에서 빌드할 때는 메모리를 줄인다. 기본 설정(`-Xmx3g`에 데몬)으로는 메모리가 모자라 안드로이드가 앱을 omp와 함께 끝낼 수 있다(#43). 빌드는 한 번에 하나만 돌린다.

```
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1400m -Pkotlin.compiler.execution.strategy=in-process :app:testDebugUnitTest
```

`-Pdev`를 붙이면 `sh.omp.dev`(omp dev)와 `sh.omp.helper.dev`로 빌드된다. 쓰고 있는 앱과 자료를 건드리지 않고 옆에 설치해 시험할 때 쓴다. 릴리즈에는 쓰지 않는다.

omp 실행 파일이 arm64 전용이므로 설치, 대화, 화면 조작은 실제 폰에서 확인한다. 앱 내부 파일은 `adb shell run-as sh.omp.app`으로 볼 수 있다. 앱이 튕긴 까닭은 앱 데이터의 `files/exits.log`에 남는다. 앱 안의 셸에서도 읽을 수 있다. 시험할 때 `am force-stop`과 `am start -S`를 쓰지 않는다. 둘 다 강제 종료라서 사용자가 켜 둔 접근성 권한이 꺼진다.
