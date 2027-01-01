# omp 모바일 디자인 기준

모든 화면에 공통인 규칙만 담는다. 나머지는 아래 표에서 **지금 하는 일에 필요한 문서만** 연다. 전부 읽지 않는다.

## 어떤 문서를 볼까

| 하는 일 | 문서 |
|---|---|
| 글자 크기나 굵기를 정한다 | [foundations/typography.md](foundations/typography.md) |
| 색을 고른다, 밝은 화면과 어두운 화면을 맞춘다 | [foundations/color.md](foundations/color.md) |
| 간격, 모서리, 그림자를 정한다 | [foundations/layout.md](foundations/layout.md) |
| 애니메이션, 화면 전환, 진동을 넣는다 | [foundations/motion.md](foundations/motion.md) |
| 글을 번역하거나 언어팩을 다룬다 | [foundations/i18n.md](foundations/i18n.md) |
| **화면을 만든다.** 개수, 길이, 숫자가 달라질 때를 정한다 | [foundations/data.md](foundations/data.md) |
| 한글 입력, 줄바꿈, 검색, 조사를 다룬다 | [foundations/korean.md](foundations/korean.md) |
| 누름, 길게 누름, 초점, 쓸 수 없음, 진동 같은 상태를 만든다 | [components/states.md](components/states.md) |
| 버튼, 아이콘 버튼 | [components/button.md](components/button.md) |
| **부품이 필요하다.** 있는지, 앱의 어느 파일인지 본다 | [components/index.md](components/index.md) |
| 입력창 | [components/input.md](components/input.md) |
| 글 입력 칸, 여러 줄, 비밀번호, 검색 | [components/field.md](components/field.md) |
| 잠깐 알림, 띠, 진행 막대, 빈 화면 | [components/feedback.md](components/feedback.md) |
| 카드, 목록 | [components/card.md](components/card.md) |
| 스위치, 체크, 동그라미, 선택 시트 | [components/selection.md](components/selection.md) |
| 시트, 승인 창, 대화 상자, 메뉴, 딤 | [components/sheet.md](components/sheet.md) |
| 행성 (omp의 상태) | [components/planet.md](components/planet.md) |
| 할 일 칸, 도구 한 줄, 지금 하는 일 | [components/progress.md](components/progress.md) |
| 앱을 켤 때 (로고가 행성이 되는 움직임) | [screens/launch.md](screens/launch.md) |
| 에이전트 허브 | [screens/hub.md](screens/hub.md) |
| 에이전트와 대화 (먼저 알려 주는 에이전트) | [screens/omp.md](screens/omp.md) |
| 작업 대화와 승인 | [screens/conversation.md](screens/conversation.md) |
| 화면 조작 | [screens/screen-control.md](screens/screen-control.md) |
| 첫 설치, AI 연결 | [screens/setup.md](screens/setup.md) |
| 프로젝트 파일 보기 | [screens/files.md](screens/files.md) |
| 설정, / 명령 | [screens/settings.md](screens/settings.md) |
| 오류, 알림 | [screens/errors.md](screens/errors.md) |
| 화면에 글을 쓴다 | [writing.md](writing.md) |
| 이 디자인이 어디서 왔는지 본다 | [references.md](references.md) |

화면을 만들 때는 그 화면 문서와 거기 적힌 부품 문서, 그리고 `foundations/data.md`를 연다. 누를 수 있는 것이 있으면 `components/states.md`도, 화면에 글이 들어가면 `writing.md`도, 글을 입력받거나 자르면 `foundations/korean.md`도 연다.

눈으로 볼 때는 [index.html](index.html)을 브라우저로 연다. 정확한 값은 [style.css](style.css)에 있다. 문서와 값이 다르면 `style.css`를 따르고 문서를 고친다.

## 방향

- 첫 화면은 채팅방이 아니라 에이전트 허브다. 맡긴 작업이 어떻게 되고 있는지 본다.
- omp는 시키는 일을 하고, 필요할 때만 먼저 말한다.
- 사용자가 결정해야 하는 것을 가장 위에 둔다.
- 터미널 프로그램처럼 보이지 않게 한다. 터미널 모양은 명령과 코드에만 남긴다.
- 글을 읽는 화면은 촘촘하게, 결정하는 창은 여유 있게 만든다.
- 화려한 것은 행성과 허브의 에이전트 줄 테두리뿐이다. 나머지는 조용하게 둔다.

## 꼭 지킬 것

1. 글자 크기는 24, 17, 15, 13 네 단계뿐이다.
2. 버튼 크기는 높이 44 버튼과 지름 36 아이콘 버튼 두 가지뿐이다.
3. 간격은 4, 8, 12, 16, 24, 32 여섯 단계뿐이다. 부품마다 정해진 값은 [layout](foundations/layout.md)에 있다.
4. 누르는 영역은 48dp 이상이다.
5. 색은 상태를 알릴 때만 쓴다. 회색은 끝남이나 쉼, 청록색은 작업 중, 자홍색은 확인 필요, 빨간색은 실패나 멈춤이다.
6. 색만으로 뜻을 전하지 않는다. 옆에 항상 글을 둔다.
7. 테두리 대신 면의 밝기로 나눈다. 허브의 에이전트 줄, 화면 조작 중인 폰의 가장자리, 보이지 않는 화면을 보는 작은 창만 예외다.
8. 실행할 명령은 줄이거나 숨기지 않는다.
9. 한국어는 "-해요"체로 쓴다. 문장은 코드에 직접 쓰지 않고 한국어와 영어 파일에 함께 넣는다.
10. 새 크기, 색, 부품이 필요하면 코드보다 문서를 먼저 고친다.

## 앱으로 옮기기

시안은 HTML/CSS지만 앱은 Kotlin + Jetpack Compose로 만든다. HTML을 앱에 넣지 않는다. 시안의 1px은 1dp이고 글자 크기는 sp다. 기준 화면은 384 x 832dp(화면 배율 450으로 쓰는 Galaxy S24)다. 360dp 너비에서도 넘치지 않아야 한다. 색과 글자 이름은 문서의 이름을 코드에서도 그대로 쓴다.

지금 앱의 화면은 이 기준 이전에 만든 임시 화면이다. `ui/` 전체와 앱의 모든 문구, `ScreenService`의 배지를 바꿔야 한다.
