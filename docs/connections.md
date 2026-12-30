# 앱과 서비스 연결

omp가 에이전트로 일하려면 사용자가 쓰는 앱의 정보를 볼 수 있어야 한다. 2026-12-30에 문서로 조사한 결과다. **폰에서 시험한 것은 아직 없다.**

## 구조

```
omp ── MCP ──> 앱 (도구 허용, 승인, 기록)
                ├─ 폰 안: 캘린더, 알림, 파일, 연락처, 화면
                └─ 인터넷: Google, GitHub, 카카오 PlayMCP, 네이버 메일
```

연결은 앱이 맡고 omp는 지금의 MCP 서버 하나만 본다.

- omp는 ACP에서 MCP 로그인이 끊겨도 로그인 창을 띄우지 않는다.
- `omp acp`는 디스크의 MCP 설정과 플러그인의 MCP 서버를 읽지 않는다. 앱이 넘긴 것만 쓴다. 그래서 플러그인을 설치하지 않고, 플러그인에 적힌 공식 MCP 주소를 앱이 직접 쓴다.
- omp의 MCP 클라이언트는 서버가 되묻는 승인(elicitation)을 지원하지 않는다. [Google의 외부 전송](https://developers.google.com/workspace/guides/mcp-elicitation)에는 이것이 필요하다.
- 승인과 토큰을 한 곳에서 다룰 수 있다.

## 순서

| 순서 | 연결 | 얻는 것 | 방법 | 난이도 |
|---|---|---|---|---|
| 1 | 폰 캘린더 | 일정 읽기와 쓰기. 폰에 동기화된 Google 일정 포함 | [`CalendarContract`](https://developer.android.com/guide/topics/providers/calendar-provider) | 쉬움 |
| 1 | 예약 실행 | 정해진 시각에 먼저 알리기 | [정확한 알람](https://developer.android.com/develop/background-work/services/alarms) | 보통 |
| 2 | 알림 | 메신저, 결제, 배송, 예약 알림 | [`NotificationListenerService`](https://developer.android.com/reference/android/service/notification/NotificationListenerService) | 보통 |
| 2 | 파일, 공유 | 노트, 다운로드, 다른 앱에서 공유한 글 | 저장소 권한, [공유 받기](https://developer.android.com/training/sharing/receive) | 쉬움 |
| 3 | Gmail, Google 할 일과 Drive | 메일, 예약과 주문 확인, 할 일 | [Google 공식 MCP](https://developers.google.com/workspace/guides/configure-mcp-servers) | 보통 |
| 3 | GitHub | 이슈, PR, 알림 | [공식 MCP](https://github.com/github/github-mcp-server), 토큰 | 쉬움 |
| 4 | 카카오 PlayMCP | 톡캘린더, 지도, 나에게 보내기 | [게이트웨이](https://playmcp.kakao.com/llms.txt) | 보통 |
| 4 | 네이버 메일 | 메일 | IMAP, 앱 비밀번호 | 쉬움 |
| 4 | 날씨, 길찾기 | "지금 나가야 해요" 같은 안내 | [기상청](https://www.data.go.kr/data/15084084/openapi.do), TMAP | 쉬움 |

## 서비스 연결

설정 > 서비스 연결. Notion, Gmail, Google Drive의 공식 MCP 서버를 앱이 대신 부른다(`connect/`). 따로 준비가 필요한 서비스만 `SERVICES`에 둔다. 나머지는 사용자가 [직접 추가](#서비스-추가)한다. S24에서 Notion 로그인과 검색, Google 로그인, Drive 읽기와 문서 만들기, Docs 본문 고치기, Gmail 초안, 서비스 검색과 추가(로그인 없는 Context7, 로그인하는 Cloudflare), 연결할지 묻고 화면을 여는 것, 만료된 Google 로그인의 자동 갱신까지 확인했다. **Gmail 읽기, Notion 고치기, Notion 로그인 갱신은 확인한 기록이 없다.**

- 로그인은 브라우저에서 하고 `http://127.0.0.1:12798/callback`으로 돌아온다. Notion은 앱이 스스로 등록하고, Google은 사용자가 [개인용 설정](https://developers.google.com/workspace/guides/configure-mcp-servers)에서 웹 애플리케이션 클라이언트를 한 번 만든다.
- 에이전트에게는 서비스마다 도구를 주지 않고 `service_tools`, `service_call`, `service_connect` 셋만 준다. 대화 중에 연결해도 바로 쓸 수 있고, 연결하지 않았을 때 드는 글이 적다. `service_tools`는 이름과 한 줄 설명만 주고, 긴 설명은 쓸 도구의 것만 준다. Notion은 도구가 40개쯤이라 전부 주면 약 12,000토큰, $0.10이 더 들었다(S24, Opus 5.6).
- 필요한 서비스가 연결되지 않았으면 에이전트가 연결할지 묻고, 그러자고 하면 화면을 연다. 필요하지 않을 때는 먼저 꺼내지 않는다(`mcp/Instructions.kt`).
- Gmail과 Google Drive에는 "브리핑에 포함" 스위치가 있다. 기본은 꺼짐이고 연결을 해제하면 사라진다. 켜면 예약 실행 때 앱이 모델 없이 읽기 도구를 직접 불러 짧은 줄로 만든다(`companion/ServiceNews.kt`). 부르는 도구는 정해진 이름뿐이다: Gmail `search_threads`, `list_drafts`, Drive `search_files`, `list_recent_files`. 본문은 읽지 않고, 인증 번호와 비밀번호 재설정 메일은 뺀다. Drive 도구는 댓글을 단 사람을 알려 주지 않고, 댓글만 달린 파일은 놓칠 수 있다. 도구의 모양은 [Gmail](https://developers.google.com/workspace/gmail/api/reference/mcp)과 [Drive](https://developers.google.com/workspace/drive/api/reference/mcp) MCP 문서를 따랐고 실제 응답으로 확인하지 않았다.
- 서비스가 읽기 전용이라고 표시한 도구만 준다. Notion은 "내용 고치기"를 켜면 나머지도 준다. Google Drive는 켤 때 다시 로그인해 `drive.file`을 더 받는다. 앱이 만든 파일만 고칠 수 있는 권한이다. Google 문서의 본문은 Docs MCP로 고치며, Drive의 로그인을 같이 쓴다. Gmail은 켜면 초안만 쓰는 `gmail.drafts`를 더 받는다. 보내기는 사용자가 Gmail에서 한다. Google 서비스는 고치는 도구를 허용 목록(`writing`)으로만 준다. 공유(`share_file`)와 보내기는 거기 없다.
- Google은 연결을 취소하면 같은 클라이언트가 받은 권한을 모두 거둔다. 그래서 다른 Google 서비스가 남아 있으면 앱에서만 지운다.

## 서비스 추가

앱을 배포할 때마다 서비스를 늘리지 않고 사용자가 찾아서 추가한다(`connect/Discovery.kt`).

- 플러그인이 아니라 원격 MCP 서버를 추가한다. 플러그인에는 폰에서 실행되는 코드가 들어 있을 수 있고 `omp acp`도 읽지 않는다. 원격 서버는 폰에서 아무것도 실행하지 않는다.
- 찾는 곳은 [MCP 공식 목록](https://registry.modelcontextprotocol.io)이다. 누구나 올릴 수 있어 이름만으로 믿을 수 없다. 회사가 직접 운영하는 것을 확인한 서버(`KNOWN`)를 맨 위에, 올린 쪽의 도메인에서 돌아가는 서버를 그다음에 둔다. 목록에 없으면 `https://` 주소를 넣는다.
- 앱이 스스로 등록할 수 있거나(동적 등록) 로그인이 없는 서버만 된다. 2026-12-30에 Slack, GitHub, Asana, Stripe는 되지 않았다. 키를 직접 넣어야 하는 서버는 결과에서 뺀다.
- 연결하기 전에 서버의 주소와 로그인하는 곳을 보여 준다. 서버가 다른 서비스의 토큰을 요구하면(`resource`가 다른 곳이거나, 로그인하는 곳이 `SERVICES`와 `KNOWN`의 회사인데 서버는 아닐 때) 막는다.
- `https`이고 이름이 있는 주소만 받는다. 폰 자신이나 집 안의 기기로 보내지 못하게 하려는 것이다.
- 에이전트도 `service_connect`에 이름을 넣어 검색 화면을 열 수 있다. 고르고 로그인하는 것은 사용자가 한다.

## 만든 것

코드는 있고 폰에서 시험하지 않았다.

- **알림:** 설정 > 에이전트와 대화 > 알림 보기. 시스템의 알림 접근을 켠 뒤 앱을 고른다. 메신저의 대화 형식과 긴 글도 읽는다. 저장하는 것과 빼는 것은 [안전 규칙](safety.md)의 표에 있다.
- **조건 알림:** 에이전트에게 "택배 알림이 오면", "일정 30분 전에"처럼 말하면 만든다. 조건은 앱이 확인하고 맞을 때만 omp를 부른다. 일정은 6시간마다, 앱이 켜져 있으면 바뀔 때마다 다시 읽는다. 그래서 앱이 꺼진 동안 넣은 일정은 늦게 알 수 있다.
- **공유받기:** 다른 앱의 공유에서 omp를 고르면 글과 파일이 입력창 초안이 된다. 파일은 앱의 홈 `shared` 폴더에 복사하므로 저장소 권한이 필요 없다.

## 하지 않을 것

- 은행과 결제 앱의 화면을 읽거나 누르기. 결제 내역은 알림으로만 본다.
- 쇼핑과 예매 자동화. [쿠팡은 승인받지 않은 AI 에이전트의 접근을 막는다](https://www.fnnews.com/news/202611301643174900).
- 카카오톡 지난 대화를 통째로 모으기. 알림으로 온 새 메시지만 다룬다.
- 다른 앱의 AppFunctions 부르기. [시스템 어시스턴트만 쓸 수 있다](https://developer.android.com/ai/appfunctions).

## 안전 규칙

[안전 규칙](safety.md)을 먼저 지킨다. 특히 새로운 정보를 연결하면 "꼭 지킬 것" 1번에 따라 동의를 다시 받고, 메일 보내기를 넣기 전에는 5번이 되어 있어야 한다.

## 먼저 시험할 것

- 폰 브라우저에서 Google과 카카오 로그인을 마치고 앱으로 돌아오는지
- 카카오톡 알림에 보낸 사람과 내용이 나오는지, 결제 알림이 가려지지 않는지
- 접근성 서비스나 무선 디버깅을 켜면 실행되지 않는 은행 앱이 있는지
- 절전 상태에서도 예약이 제시간에 실행되는지
