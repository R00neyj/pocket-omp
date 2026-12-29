# Antigravity CLI (agy)

omp 옆의 두 번째 엔진. `agy acp`가 ACP v1을 말하고, Google이 Android arm64 빌드를 직접 배포한다.

## 설치와 로그인

- 설정 > 개발 도구에서 설치한다. [업데이트 목록](https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/android_arm64.json)의 SHA-512를 확인하고 `<files>/agy/agy`에 둔다. 비공개 소스라 APK에 넣지 않는다([약관](https://antigravity.google/terms)). `agy update`는 쓰지 않는다.
- 설정 > AI 연결에서 `agy acp --login`으로 로그인한다. 토큰은 agy가 앱 HOME에 저장하고 앱은 읽지 않는다.

## omp와 다른 점

- 비서 대화, 모델 그래프와 모델별 설정, 확장(`assets/omp/mobile.ts`)은 omp에만 있다.
- 알림, 캘린더, 기억 도구를 주지 않는다. 화면 도구와 `app_open`은 "매번 묻기"에서만 준다.
- 승인은 시작할 때마다 `~/.gemini/antigravity-cli/settings.json`을 새로 써서 정한다([권한 문서](https://antigravity.google/docs/permissions)). 우선순위는 deny, ask, allow다.

| 단계 | 규칙 |
|---|---|
| 자동 | `command(*)` 허용, 되돌리기 어려운 명령과 `url_open`, `calendar_add`, `package_install`은 묻기. 파일 읽기와 웹 읽기 허용 |
| 매번 묻기 | 모든 명령과 위 도구 묻기 |
| 모두 허용 | `--dangerously-skip-permissions` |

## omp보다 약한 것

- 개인 정보를 읽은 대화를 표시하고 바깥 전송을 다시 묻는 확장이 없다.
- 규칙은 명령 앞 단어로 맞춘다. `git -C 폴더 push`처럼 옵션이 앞에 오거나 스크립트 안에서 지우면 묻지 않는다. `find`의 `-delete`는 8번째 낱말 뒤에 오면 놓친다.
- 하위 에이전트를 시작하기 전에 묻는 규칙이 없다.
- 프로젝트의 `.agents/hooks.json`과 `~/.gemini/config/hooks.json`의 훅은 agy가 그대로 실행한다. 앱은 이 파일을 지우지 않는다.

## 폰에서 확인하지 않은 것

규칙 문법은 문서를 따랐고, PC의 1.6.4에서는 `session/new`까지만 시험했다. 규칙이 실제로 묻는지, 폰 MCP 도구가 `mcp(phone/...)`에 맞는지는 폰에서 확인한다.
