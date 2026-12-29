# 포켓 omp

[omp](https://omp.sh)를 안드로이드 폰에서 터미널 없이 쓰는 **비공식** 앱입니다. omp를 만든 Stencil과 관계가 없습니다.

- 폰 안에 Node.js, Python 같은 개발 도구를 설치하고 그 위에서 omp가 일합니다
- 허락하면 화면을 읽고 눌러 다른 앱을 조작합니다. 앱마다 처음에 물어봅니다
- 비서 "파이"가 예약한 시각에 소식을 알려 주고, 할 일을 omp에게 맡깁니다
- omp 대신 Google의 agy를 골라 쓸 수 있습니다

## 설치

안드로이드 11 이상, arm64 폰이 필요합니다.

1. [릴리즈](https://github.com/R00neyj/omp-mobile/releases/latest)에서 APK를 받아 설치합니다
2. 앱이 안내하는 대로 omp를 준비하고 AI를 연결합니다. 구독이나 API 키가 있어야 합니다

새 버전은 앱의 설정 > 앱 정보에서 받습니다.

## 알아 두기

- 대화 내용, omp가 읽은 화면, 허락한 캘린더와 알림은 연결한 AI로 보내집니다
- 결제, 비밀번호, 은행 앱은 화면 조작에서 막아 두었습니다. 막는 방법과 한계는 [docs/safety.md](docs/safety.md)에 있습니다
- 언어팩을 만들려면 [docs/design/foundations/i18n.md](docs/design/foundations/i18n.md)를 보세요

## 개발

빌드와 배포는 [docs/release.md](docs/release.md), 문서 목록은 [AGENTS.md](AGENTS.md)에 있습니다.

omp는 MIT 라이선스입니다. 이 앱에 든 다른 코드와 글꼴의 라이선스는 앱 정보에 있습니다.
