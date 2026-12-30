# 부품 목록

앱에 필요한 부품을 모두 적는다. **화면을 만들기 전에 그 화면에 필요한 부품이 여기 있는지 먼저 보고, 없으면 여기에 더하고 규칙을 정한 뒤 만든다.** 화면 안에서 즉석으로 부품을 만들지 않는다.

| 부품 | 규칙 | 앱 | 쓰는 화면 |
|---|---|---|---|
| 버튼, 아이콘 버튼 | [button](button.md) | `Parts.kt` | 모두 |
| 누름, 초점, 진동 | [states](states.md) | `Parts.kt` | 모두 |
| 카드, 목록 줄 | [card](card.md) | `Parts.kt`, `Hub.kt` | 허브, 설정 |
| 스위치, 체크, 동그라미 | [selection](selection.md) | `Select.kt` | 설정, 설치, 질문 |
| 선택 줄, 선택 시트 | [selection](selection.md) | `Task.kt` | 대화, 설정 |
| 입력창 | [input](input.md) | `Hub.kt`, `Task.kt` | 허브, 대화 |
| 글 입력 칸, 여러 줄, 가린 값, 숫자, 검색 | [field](field.md) | `Field.kt` | 설정, 연결, 질문 |
| 시트, 승인 창, 딤 | [sheet](sheet.md) | `Task.kt` | 대화 |
| 대화 상자 | [sheet](sheet.md) | 아직 | 삭제, 저장하지 않고 나가기 |
| 작은 메뉴 | [sheet](sheet.md) | 아직 | 길게 누르기, 더 보기 |
| 잠깐 알림, 띠, 진행 막대, 빈 화면 | [feedback](feedback.md) | `Feedback.kt` | 모두 |
| 할 일 칸, 도구 한 줄, 하위 작업 가지 | [progress](progress.md) | `Hub.kt`, `Task.kt` | 허브, 대화 |
| 행성 | [planet](planet.md) | `Planet.kt` | 허브, 대화, 화면 조작 |
| 답변 글, 코드, 바뀐 코드 | [typography](../foundations/typography.md) | `Markdown.kt`, `Task.kt` | 대화, 파일 |
| 표 | [typography](../foundations/typography.md#표) | `Markdown.kt` | 대화, 파일 |
| 붙인 파일과 이미지 | [input](input.md) | 개수만 | 대화 |
| 화면 조작 창 | [screen-control](../screens/screen-control.md) | 옛 배지 | 다른 앱 위 |
| 시간과 요일 고르기 | 정하지 않음 | 아직 | 예약(에이전트와 대화) |
| 파일 고르기 | 정하지 않음 | 옛 화면 | 파일 |

"아직"과 "정하지 않음"은 그 부품이 필요한 화면을 만들 때 먼저 끝낸다.
