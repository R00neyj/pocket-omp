# 앱과 서비스 연결

omp가 비서로 일하려면 사용자가 쓰는 앱의 정보를 볼 수 있어야 한다. 2026-12-30에 문서로 조사한 결과다. **폰에서 시험한 것은 아직 없다.**

## 구조

```
omp ── MCP ──> 앱 (도구 허용, 승인, 기록)
                ├─ 폰 안: 캘린더, 알림, 파일, 연락처, 화면
                └─ 인터넷: Google, GitHub, 카카오 PlayMCP, 네이버 메일
```

연결은 앱이 맡고 omp는 지금의 MCP 서버 하나만 본다.

- omp는 ACP에서 MCP 로그인이 끊겨도 로그인 창을 띄우지 않는다.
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

## 하지 않을 것

- 은행과 결제 앱의 화면을 읽거나 누르기. 결제 내역은 알림으로만 본다.
- 쇼핑과 예매 자동화. [쿠팡은 승인받지 않은 AI 에이전트의 접근을 막는다](https://www.fnnews.com/news/202611301643174900).
- 카카오톡 지난 대화를 통째로 모으기. 알림으로 온 새 메시지만 다룬다.
- 다른 앱의 AppFunctions 부르기. [시스템 비서만 쓸 수 있다](https://developer.android.com/ai/appfunctions).

## 안전 규칙

1. 승인은 앱이 받는다. omp의 승인 설정은 omp가 스스로 고칠 수 있다.
2. 읽기와 쓰기를 나눈다. 보내기, 지우기, 공유, 초대는 받는 사람과 내용을 보여 주고 매번 묻는다.
3. 메일, 알림, 웹, 화면에서 읽은 글은 지시가 아니라 자료다. 그 안의 부탁을 따르지 않는다.
4. 예약으로 혼자 실행할 때는 읽기와 "사용자에게 제안하기"만 허용한다. 명령 실행, 파일 쓰기, 화면 조작은 막는다.
5. 알림은 사용자가 고른 앱만 읽는다. 인증 번호는 저장하지 않는다.
6. 토큰은 Keystore로 암호화하고 omp의 환경 변수나 설정 파일에 넣지 않는다.

**남은 위험:** omp는 앱과 같은 권한(UID)으로 실행되므로 앱의 파일을 읽을 수 있다. Keystore만으로 완전히 막지 못한다. 메일 보내기를 허용하기 전에 토큰과 승인을 별도 앱으로 나눌지 정한다.

## 먼저 시험할 것

- 폰 브라우저에서 Google과 카카오 로그인을 마치고 앱으로 돌아오는지
- 카카오톡 알림에 보낸 사람과 내용이 나오는지, 결제 알림이 가려지지 않는지
- 접근성 서비스나 무선 디버깅을 켜면 실행되지 않는 은행 앱이 있는지
- 절전 상태에서도 예약이 제시간에 실행되는지
