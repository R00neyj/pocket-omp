# Antigravity CLI (agy)

omp 옆의 두 번째 엔진. `agy acp`가 ACP v1을 말하고, Google이 Android arm64 빌드를 직접 배포한다.

## 지켜야 할 선

- 고치지 않은 agy를 ACP로 다른 화면에 붙이는 것, `agy -p`, 다른 에이전트가 agy에 일을 맡기는 것은 허용이다([약관 6조](https://antigravity.google/terms/), 2026-12-01 개정). Google은 이 개정이 그전 답변(#1493)을 대체한다고 밝혔다([#2065](https://github.com/google-antigravity/antigravity-cli/issues/2065)).
- 금지: 로그인 토큰을 agy 밖에서 쓰기, agy를 고치거나 우회하기, 모델 중계로 쓰기, 한 계정을 여러 사람이 쓰기. 앱에 agy를 넣어 배포하지도 않는다.
- 자동 차단의 기준은 공개되지 않는다. 대화 내용을 매번 새 프로세스에 다시 넣는 식으로 부르지 않고 한 세션을 이어 쓴다.
- 대화는 Google의 제품 개선에 쓰일 수 있다(약관 5조). 설치 카드에서 알린다.

## 설치와 로그인

- 설정 > AI 연결에서 설치한다. [업데이트 목록](https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/android_arm64.json)의 SHA-512를 확인하고 `<files>/agy/agy`에 둔다. 비공개 소스라 APK에 넣지 않는다([약관](https://antigravity.google/terms)). `agy update`는 쓰지 않는다.
- 설정 > AI 연결에서 `agy acp --login`으로 로그인한다. 토큰은 agy가 앱 HOME에 저장하고 앱은 읽지 않는다.
- 로그인됐는지는 `agy login --status`의 종료 코드(0이면 로그인됨, 1이면 아님)로 알고, 로그아웃은 `agy logout`으로 한다([문서](https://antigravity.google/docs/install/), 1.5.28부터). 알 수 없으면 로그인 버튼을 보여 준다.
- 새 세션의 엔진은 허브 입력창 위, 프로젝트 칩 옆에서 고른다.

## omp와 다른 점

- 에이전트 대화, 모델 그래프와 모델별 설정, 확장(`assets/omp/mobile.ts`)은 omp에만 있다.
- 세션 이름을 바꾸는 기능(`session/set_title`)이 없다(1.6.7에서 확인). 앱이 지은 이름을 앱에만 저장하므로 agy CLI에는 보이지 않는다.
- 알림, 캘린더, 기억 도구를 주지 않는다. 화면 도구와 `app_open`은 "매번 묻기"에서만 준다.
- 승인은 시작할 때마다 `~/.gemini/antigravity-cli/settings.json`을 새로 써서 정한다([권한 문서](https://antigravity.google/docs/permissions)). 우선순위는 deny, ask, allow다.

| 단계 | 규칙 |
|---|---|
| 자동 | `command(*)`, 앱의 도구, 파일 읽기와 웹 읽기 허용. 되돌리기 어려운 명령만 묻기 |
| 매번 묻기 | 모든 명령과 `url_open`, `calendar_add`, `package_install`, `service_call` 묻기 |
| 모두 허용 | `--dangerously-skip-permissions` |

## omp보다 약한 것

- 규칙은 명령 앞 단어로 맞춘다. `git -C 폴더 push --force`처럼 옵션이 앞에 오거나 스크립트 안에서 지우면 묻지 않는다. `find`의 `-delete`는 8번째 낱말 뒤에 오면 놓친다.
- 하위 에이전트를 시작하기 전에 묻는 규칙이 없다.
- 프로젝트의 `.agents/hooks.json`과 `~/.gemini/config/hooks.json`의 훅은 agy가 그대로 실행한다. 앱은 이 파일을 지우지 않는다.

## 확인한 것과 남은 것

폰(Galaxy S24, 1.6.5)에서 설치, 로그인, 대화, 명령 실행을 확인했다. "자동"에서 `rm`이 섞인 명령을 묻고, 거부하면 실행하지 않는다. "매번 묻기"와 "모두 허용", 화면 도구는 확인하지 않았다.
