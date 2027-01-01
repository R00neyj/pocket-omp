# pi-sync

폰의 포켓 파이에 있는 메모, 할 일, 직접 만든 스킬을 비공개 GitHub 저장소를 거쳐 PC의 omp에서 쓰는 확장이에요.

## 준비

- `git`과 그 저장소에 푸시할 수 있는 HTTPS 로그인 (Git Credential Manager, 또는 `gh auth login` 뒤 `gh auth setup-git`)
- GitHub에 만들어 둔 **비공개** 저장소. 비어 있어도 돼요.

## 설치

이 폴더의 `.ts` 파일을 omp 확장 폴더에 복사해요.

```powershell
# Windows
$to = "$HOME\.omp\agent\extensions\pi-sync"
New-Item -ItemType Directory -Force $to | Out-Null
Copy-Item pc\*.ts $to
```

```sh
# macOS, Linux
mkdir -p ~/.omp/agent/extensions/pi-sync && cp pc/*.ts ~/.omp/agent/extensions/pi-sync/
```

프로필이나 `PI_CODING_AGENT_DIR`을 쓰면 그 에이전트 폴더의 `extensions`에 넣어요.

## 연결

omp를 새로 켜고 입력해요.

```
/pi-sync <owner>/<repo>
```

- `/pi-sync`: 지금 맞추고 상태를 보여 줘요. 확인을 기다리는 스킬도 여기서 읽고 적용하거나 거절해요.
- 메모와 안 끝난 할 일은 대화에 "참고 메모"로 들어가요. 모델은 `pi_remember`, `pi_forget`, `pi_todo_add`, `pi_todo_done`, `pi_todo_list`로 고쳐요.
- 비밀값으로 보이는 항목은 보내지 않고 알려 줘요. 모양으로만 찾으니 비밀번호는 적지 마세요.
- 저장소가 공개 상태이거나 비공개인지 확인할 수 없으면 아무것도 보내지 않아요.
- 폰 앱에 든 스킬에 덧붙인 내용(`skill-changes`)은 PC에서 쓰지 않아요. PC의 스킬은 저장소에 올리지 않아요.

## PC에서 포켓 파이와 대화하기

omp에서 한 번만 입력해요.

```
/pi-sync home
```

홈 폴더에 `pocket-pi` 폴더와 포켓 파이의 지침(`AGENTS.md`)을 만들고, `~/.local/bin`에 `pocket-pi` 명령을 넣어요. 그다음부터는 터미널 어디에서나 `pocket-pi`를 입력하면 지난 대화를 이어서 열어요.

- 말투나 규칙을 바꾸려면 `pocket-pi/AGENTS.md`를 고쳐요. 명령을 다시 입력해도 고친 내용은 그대로 남아요. 기본 지침으로 되돌리려면 파일을 지우고 다시 입력해요.
- 기억해 달라고 하지 않아도 다음에 쓸 만한 것은 메모하고, 그 메모는 폰에도 가요.
- 대화는 폰과 맞추지 않아요. 폰의 알림, 캘린더, 화면도 여기서는 볼 수 없어요.

## 해제와 삭제

- `/pi-sync off`: 연결만 끊어요. 이 컴퓨터의 메모와 스킬은 남아서 계속 쓰여요.
- `/pi-sync off delete`: 사본까지 지워요. 저장소는 그대로예요.
- 확장까지 없애려면 `extensions/pi-sync` 폴더를 지워요. `pocket-pi` 폴더와 `~/.local/bin`의 `pocket-pi` 명령도 따로 지워요.

## 시험

```sh
cd pc && bun test
```

`bun`이 없으면 omp로 돌려요: `BUN_BE_BUN=1 omp test ./test/sync.test.ts`
