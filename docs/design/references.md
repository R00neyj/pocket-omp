# 레퍼런스

2026-12-30에 확인했다. 디자인을 새로 정할 때만 본다.

| 출처 | 가져온 것 |
|---|---|
| [Stencil](https://stencil.so/), [omp.sh](https://omp.sh/) | 픽셀 행성, 자홍색 |
| [omp pass](https://pass.omp.sh/) | 몸체를 채우는 고운 디더, 테두리의 두 번째 색, 흐르는 먼지. 코드는 가져오지 않고 원리만 보고 새로 만들었다 |
| Tern의 omp | 내 메시지만 말풍선, 끝난 작업 접기, 도구 한 줄 표시, 입력창 윗선의 대화 용량, 아래의 모델과 사용량, 가지로 잇는 하위 작업 |
| 터미널 omp | 승인 선택지, 허용하지 않으면서 바로 다르게 시키기 |
| Gemini 앱 | 테두리 대신 면의 밝기로 나누기, 한 줄짜리 둥근 입력창, 제목 아래 모델 이름 |
| Claude 앱의 Code | 목록 카드에서 바로 승인하기, 큰 제목과 넉넉한 간격 |

## 먼저 챙겨 주는 에이전트

[Gemini agent](https://blog.google/innovation-and-ai/products/gemini-app/new-gemini-agent), [Claude Duet](https://claude.com/product/claude-duet), [ChatGPT dots](https://openai.com/index/introducing-dots/), [Muse](https://muse.ai/blog/how-we-designed-muse), [Hermes Agent](https://hermes-agent.nousresearch.com/docs/user-guide/features/overview)의 공개 문서를 보고 정했다. 화면을 직접 써 보지는 않았다.

| 공통점 | 앱에서 쓰는 방식 |
|---|---|
| 하나로 이어지는 대화 | 에이전트와 대화 |
| 상태를 보여 주는 아바타, 누르면 하는 일과 예정 (Gemini) | 행성과 활동 창 |
| 아침 요약, 꼭 필요할 때만 알림 | 아침 소식과 먼저 말하는 규칙 |
| 말로 만드는 예약 (Hermes) | 예정 카드 |
| 양쪽 말풍선 (Muse) | 서로 아무 때나 말하므로 어디까지가 한 말인지 구분한다 |
| 중요한 일은 먼저 묻기 | 허용 규칙 |

이 서비스들은 대부분 클라우드에서 돈다. omp는 폰 안에서 돌아서 폰이 켜져 있어야 한다.

터미널 omp의 모양은 `omp gallery`로 다시 볼 수 있다.

## 가져오지 않은 것

- Stencil과 omp의 로고, 배경 이미지와 코드
- 영문 대문자 라벨: 한글에서는 효과가 없다
- 도구마다 두른 상자, 단축키 안내: 좁은 화면에서 복잡해진다
- Claude 앱의 아래쪽 탭: 이 앱은 허브 하나에서 시작한다
