<p align="center"><img src="docs/images/logo.svg" width="112" alt="포켓 omp 앱 아이콘"></p>

<h1 align="center">포켓 omp</h1>

<p align="center"><b>한국어</b> | <a href="README.en.md">English</a></p>

<p align="center">
  <a href="https://github.com/R00neyj/pocket-omp/actions/workflows/ci.yml"><img src="https://github.com/R00neyj/pocket-omp/actions/workflows/ci.yml/badge.svg?branch=main" alt="빌드 상태"></a>
  <a href="https://github.com/R00neyj/pocket-omp/releases/latest"><img src="https://img.shields.io/github/v/release/R00neyj/pocket-omp" alt="최신 버전"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/R00neyj/pocket-omp" alt="라이선스 MIT"></a>
  <a href="#설치"><img src="https://img.shields.io/badge/Android-11%2B%20arm64-3DDC84?logo=android&logoColor=white" alt="Android 11+ arm64"></a>
</p>

안드로이드 폰에서 [omp](https://omp.sh)를 터미널 없이 쓰는 **비공식** 앱입니다.

> omp를 만든 Stencil, agy를 만든 Google과 관계가 없고 승인이나 보증을 받지 않았습니다. omp의 이름과 로고는 각 소유자의 것입니다.

<p align="center"><img src="docs/images/hub.png" width="640" alt="첫 화면. 왼쪽은 한국어, 오른쪽은 영어"></p>

## 할 수 있는 것

- **폰에서 개발:** Node.js, Python, Git 같은 도구를 폰 안에 설치하고 omp에게 작업을 맡깁니다. PC나 서버가 필요 없습니다
- **화면 조작:** 허용한 앱의 화면을 읽고 누릅니다. 화면을 만지면 바로 멈춥니다
- **에이전트 포켓 파이:** 하나로 이어지는 대화입니다. 예약한 시각이나 고른 앱의 알림이 왔을 때 먼저 알려 주고, 할 일은 omp에게 맡깁니다. 이름은 바꿀 수 있습니다
- **서비스 연결:** Notion, Gmail, Google Drive와 Docs를 대화에서 씁니다. 처음에는 읽기만 하고, Gmail은 초안까지만 씁니다. 다른 서비스는 검색해서 추가합니다. Google은 [클라이언트를 직접 만들어야](docs/connections.md) 합니다
- **PC와 함께:** PC의 omp에 [플러그인](pc/README.md)을 설치하면 메모와 할 일을 폰과 맞추고, 터미널에서 포켓 파이와 대화합니다
- **엔진 선택:** omp 대신 Google의 Antigravity CLI(agy)를 쓸 수 있습니다
- **한국어와 영어:** 다른 언어는 [언어팩](docs/design/foundations/i18n.md)으로 추가합니다

## 설치

안드로이드 11 이상, 64비트(arm64) 기기와 사용할 AI의 구독 또는 API 키가 필요합니다.

1. [릴리즈](https://github.com/R00neyj/pocket-omp/releases/latest)에서 APK를 받아 설치합니다
   - Google Play 프로텍트가 앱 검사를 권할 수 있습니다. 처음 보는 앱을 Google에 보내 검사하는 기능이며, 검사하면 설치가 이어집니다
2. 앱의 안내에 따라 omp와 도구를 설치하고 AI를 연결합니다

새 버전은 설정 > 앱 정보에서 받습니다.

아이폰이나 아이패드에서는 PC의 세션을 원격으로 다루는 [Tern](https://stencil.so/tern)을 써 보세요.

## 사용 전 확인

- 대화 내용, omp가 읽은 화면, 접근을 허용한 캘린더와 알림, 연결한 서비스에서 읽은 내용은 연결한 AI로 전송됩니다
- omp의 명령은 이 기기에서 실제로 실행됩니다. 삭제나 업로드처럼 되돌리기 어려운 명령은 먼저 물어봅니다
- 결제, 인증, 주요 금융 앱은 화면 조작을 막아 두었지만 모든 앱을 막지는 못합니다. 자세한 내용은 [안전 규칙](docs/safety.md)에 있습니다
- 각 AI의 약관과 요금이 적용됩니다

**책임의 한계:** 이 앱은 있는 그대로 제공되며 어떤 보증도 하지 않습니다. omp는 파일을 지우거나 명령을 잘못 실행할 수 있습니다. 데이터 손실, 요금, 계정 문제를 포함해 이 앱을 써서 생긴 손해에 개발자는 법이 허용하는 범위에서 책임지지 않습니다. 중요한 자료는 미리 백업해 주세요.

## 감사한 프로젝트

이 앱은 아래 프로젝트가 없었다면 만들 수 없었습니다.

| 프로젝트 | 이 앱에서 하는 역할 |
|---|---|
| **[omp (oh-my-pi)](https://omp.sh)** · Stencil | 앱의 엔진. 모든 작업을 실제로 수행합니다 |
| **[Termux](https://termux.dev)** | 폰에서 도는 개발 도구와 패키지 저장소. 이것 덕분에 폰이 개발 환경이 됩니다 |
| **[omp-termux](https://github.com/jamesandrs/omp-termux)** · jamesandrs | omp를 안드로이드에서 바로 실행되게 만든 빌드 |
| **[omp-i18n-ko](https://github.com/allbegray/omp-i18n-ko)** · allbegray | omp 고급 설정의 한국어 번역 |
| **[Agent Client Protocol](https://agentclientprotocol.com)** | 앱과 엔진이 대화하는 규약 |
| **[Model Context Protocol](https://modelcontextprotocol.io)** | 화면 조작, 캘린더 같은 폰 기능을 엔진에 연결하는 규약 |
| **[Antigravity CLI](https://antigravity.google)** · Google | 선택할 수 있는 두 번째 엔진. 앱에 포함하지 않고 Google에서 직접 받습니다 |

## 사용한 라이브러리

| 라이브러리 | 라이선스 |
|---|---|
| [Jetpack Compose, Material 3, Material Icons, AndroidX](https://developer.android.com/jetpack/androidx) | Apache 2.0 |
| [Kotlin](https://kotlinlang.org), [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines), [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) | Apache 2.0 |
| [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) | Apache 2.0 |
| [XZ for Java](https://tukaani.org/xz/java.html) | 0BSD |
| [Mermaid](https://mermaid.js.org) | MIT |
| [MathJax](https://www.mathjax.org) | Apache 2.0 |
| [Pretendard](https://github.com/orioncactus/pretendard), [JetBrains Mono](https://github.com/JetBrains/JetBrainsMono) | OFL 1.1 |

라이선스 원문은 앱의 설정 > 앱 정보 > 오픈소스 라이선스에 있습니다. 설치하는 도구는 각자의 라이선스를 따릅니다.

## 라이선스

이 저장소의 코드는 [MIT](LICENSE)입니다. omp의 이름과 로고, 위 표의 글꼴과 번역처럼 다른 사람이 만든 것은 포함되지 않으며 각자의 조건을 따릅니다.

## 개발

빌드와 배포는 [docs/release.md](docs/release.md), 진행 상황은 [docs/STATUS.md](docs/STATUS.md), 문서 목록은 [AGENTS.md](AGENTS.md)에 있습니다.
