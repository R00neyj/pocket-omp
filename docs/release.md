# 배포

APK는 GitHub Releases(`R00neyj/pocket-omp`)로만 배포한다. `v0.2.0` 같은 태그를 푸시하면 `.github/workflows/release.yml`이 테스트, 서명, 서명 확인을 거쳐 릴리스를 만든다.

## 새 버전 내기

1. `app/build.gradle.kts`의 `appVersion`을 올린다. `x.y.z` 형식이며 `versionCode`는 여기서 계산한다(`major*10000 + minor*100 + patch`).
2. 커밋하고 폰에서 확인한다.
3. `git tag v0.2.0`, `git push origin main v0.2.0`. 태그가 `appVersion`과 다르면 릴리스가 실패한다.

릴리스에는 `pocket-omp-<버전>.apk`와 보조 앱 `pocket-omp-helper-<버전>.apk`, 그리고 각각의 `.sha256`이 올라간다. 설치된 앱이 이 이름으로 새 버전을 찾으므로 바꾸지 않는다. 두 앱은 같은 키로 서명해야 서로 부를 수 있다. 둘 사이의 요청 형식이 바뀌면 `Screen.PROTOCOL`과 `BackScreen.PROTOCOL`을 함께 올린다. 그러면 앱이 보조 앱을 업데이트하라고 알린다.

## 서명 키

저장소의 Actions secrets에 넣는다.

| 이름 | 값 |
|---|---|
| `OMP_KEYSTORE_BASE64` | 키스토어 파일을 base64로 바꾼 값 |
| `OMP_KEYSTORE_PASSWORD` | 키스토어 비밀번호 |
| `OMP_KEY_ALIAS` | 키 별칭 |
| `OMP_KEY_PASSWORD` | 키 비밀번호 |

- 키와 비밀번호는 저장소에 넣지 않는다.
- 키를 잃으면 이미 설치한 앱을 업데이트할 수 없다. 저장소 밖에 따로 보관한다.
- 내 컴퓨터에서 서명하려면 `OMP_KEYSTORE_FILE`에 키스토어 경로를 주고 나머지 셋도 환경 변수로 둔 뒤 `./gradlew :app:assembleRelease`를 실행한다. `OMP_KEYSTORE_FILE`이 없으면 서명하지 않은 APK가 나온다.

## 디버그 빌드에서 옮기기

디버그 빌드와 배포 빌드는 서명이 달라 덮어 설치할 수 없다. 한 번 지우고 설치해야 하며 대화와 로그인이 지워진다.

## 앱 안의 업데이트

2026-12-30에 Galaxy Tab A9+에서 0.1.0이 0.1.1을 찾아 받고 설치 화면을 여는 것까지 확인했다. 그 뒤 Play 프로텍트가 앱 검사를 권해 멈췄고, 검사 뒤 설치는 확인하지 않았다.

설정의 앱 정보를 열 때, 그 밖에는 설정을 열 때 하루 한 번까지 최신 릴리스를 확인한다. 받은 APK는 SHA-256, 패키지 이름, `versionCode`, 서명이 맞을 때만 시스템 설치 화면으로 넘긴다. 설치는 사용자가 그 화면에서 누른다.
