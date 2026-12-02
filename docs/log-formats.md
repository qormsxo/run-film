# 입력 로그 포맷 노트

## Claude Code 세션 로그 (JSONL)

- 위치: `~/.claude/projects/<프로젝트 경로를 - 로 바꾼 이름>/<sessionId>.jsonl`
- 서브에이전트: `~/.claude/projects/<프로젝트>/<sessionId>/subagents/agent-<id>.jsonl`
- 조사 기준: Claude Code 2.1.x, 로컬 세션 24개 + 서브에이전트 로그 (2026-12)
- 한 줄에 JSON 객체 하나. 모든 줄에 `type`이 있다.

### 줄 종류 (`type`)

| type | 쓰는가 | 내용 |
|---|---|---|
| `user` | ✅ | 사람의 프롬프트, 또는 도구 실행 결과(`tool_result`) |
| `assistant` | ✅ | 모델 응답. **content 블록 하나당 한 줄** |
| `system`, `attachment`, `api-request*`, `file-history-*`, `custom-title`, `last-prompt`, `agent-name`, `queue-operation`, `data-flow-*`, `mode`, `relocated`, `bridge-session`, `cost-state` 등 | ❌ | 앱 내부 기록. 무시한다 |

대부분의 줄이 무시 대상이고 `api-request-blob` 같은 줄은 수백 KB라서, 파서는 줄 문자열에 `"type":"user"`나 `"type":"assistant"`가 없으면 JSON 파싱 없이 건너뛴다.

### 공통 필드 (user, assistant)

| 필드 | 설명 |
|---|---|
| `uuid` | 줄 고유 ID. 같은 줄이 두 번 나오면 중복 제거에 쓴다 |
| `timestamp` | ISO-8601, 밀리초, UTC (`2026-12-02T00:40:01.600Z`) |
| `sessionId` | 세션 ID (파일 이름과 같다) |
| `cwd` | 작업 디렉터리. **세션 중에 바뀐다** (`cd backend` 같은 명령 뒤에 하위 디렉터리가 됨). 그래서 경로 기준은 세션의 첫 `cwd`로 잡는다 |
| `isSidechain` | 서브에이전트 줄이면 `true`. 이때 `agentId`가 있다 |
| `isMeta` | 시스템이 끼워 넣은 줄. 무시 |
| `isCompactSummary` | 대화 압축 요약. 무시 |
| `isApiErrorMessage` | API 오류로 만들어진 assistant 줄. 무시 |
| `origin.kind` | 최신 버전에만 있음. `human`이면 사람이 보낸 프롬프트, `task-notification` 등은 자동 생성 |

### user 줄

`message.content`가 **문자열**이면 프롬프트다.

```json
{"type":"user","uuid":"u1","timestamp":"2026-12-02T00:40:01.600Z","sessionId":"s1","cwd":"/work/app",
 "origin":{"kind":"human"},"message":{"role":"user","content":"로그인 API 만들어 줘"}}
```

사람이 쓴 프롬프트가 아닌 것들도 같은 모양으로 들어온다. 다음은 걸러 낸다.

| 판별 | 예 |
|---|---|
| `isMeta: true` 또는 `isCompactSummary: true` | 시스템 안내, 압축 요약 |
| `origin.kind`가 있고 `human`이 아님 | 백그라운드 작업 알림, 예약 작업 |
| 내용이 시스템 태그로 시작 | `<task-notification>`, `<local-command-stdout>`, `<local-command-stderr>`, `<local-command-caveat>`, `<system-reminder>`, `<scheduled-task ...>` |

슬래시 명령은 `<command-name>/review</command-name>` 와 `<command-args>...</command-args>` 태그로 들어온다. 프롬프트로 남기고 명령 이름과 인자를 따로 뽑는다. `<pasted_content>`는 사람이 붙여 넣은 글이라 프롬프트로 남긴다.

`message.content`가 **배열**이면 블록마다 처리한다.

| 블록 | 처리 |
|---|---|
| `{"type":"tool_result","tool_use_id":"...","content":"...","is_error":true}` | 도구 실행 결과. `content`는 문자열 또는 `[{"type":"text","text":"..."}]` |
| `{"type":"text","text":"[Request interrupted by user]"}` | 사용자가 작업을 중단함 |
| 그 밖의 `text` | 프롬프트 |
| `image` | 무시 |

`tool_result`가 든 줄에는 `toolUseResult`(도구별 구조화 결과)도 있다.

| 도구 | `toolUseResult` |
|---|---|
| Bash, PowerShell | 성공: `{stdout, stderr, interrupted, ...}`. 실패: 문자열 `"Error: Exit code 2\n..."` (`is_error: true`, content가 `Exit code N`으로 시작) |
| Write | `{type: "create" \| "update", filePath, content, structuredPatch}` |
| Edit | `{filePath, oldString, newString, replaceAll, structuredPatch}` |
| 사용자가 거부 | 문자열 `"User rejected tool use"`, `is_error: true` |

### assistant 줄

응답 하나가 블록마다 여러 줄로 나뉜다. 같은 응답의 줄은 `message.id`가 같고 `apiBlockIndex`(0, 1, 2…)만 다르다.

```json
{"type":"assistant","uuid":"a1","timestamp":"...","message":{"id":"msg_1","role":"assistant","model":"...",
 "content":[{"type":"tool_use","id":"toolu_1","name":"Write","input":{"file_path":"/work/app/src/A.java","content":"..."}}]}}
```

| 블록 | 처리 |
|---|---|
| `text` | 응답 문장 |
| `tool_use` | 도구 호출. `name`, `input`, `id` (결과와 연결하는 키) |
| `thinking` | 모델 내부 추론. **저장하지 않는다** |

주요 도구 입력:

| 도구 | input |
|---|---|
| Write | `file_path`, `content` |
| Edit | `file_path`, `old_string`, `new_string`, `replace_all` |
| MultiEdit (구버전) | `file_path`, `edits[]` |
| NotebookEdit | `notebook_path`, ... |
| Bash, PowerShell | `command`, `description`, `timeout` |

## 정규화 결과 (`TimelineEvent`)

| 원본 | EventType | summary 예 | 주요 attributes |
|---|---|---|---|
| 사람 프롬프트 | `USER_PROMPT` | 프롬프트 첫 줄 | `text`, `command`, `commandArgs`, `interrupted` |
| assistant `text` | `ASSISTANT_MESSAGE` | 응답 첫 줄 | `text` |
| `tool_use` Write | `FILE_WRITE` | `Write src/A.java` | `toolUseId`, `tool`, `content`, `lineCount` |
| `tool_use` Edit 계열 | `FILE_EDIT` | `Edit src/A.java` | `toolUseId`, `tool`, `oldString`, `newString` |
| `tool_use` Bash, PowerShell | `COMMAND_RUN` | 명령 첫 줄 | `toolUseId`, `tool`, `command`, `description` |
| 그 밖의 `tool_use` | `TOOL_CALL` | 도구 이름 | `toolUseId`, `tool`, `input`(JSON 문자열) |
| `tool_result` | `TOOL_RESULT` | `exit 2 · 첫 줄`, `거부됨 · Write` | `toolUseId`, `tool`, `isError`, `exitCode`, `output`, `rejected`, `writeType` |

- 파일 경로는 세션의 첫 `cwd` 아래면 상대 경로(`/` 구분)로 바꾼다. git 커밋의 파일 경로와 맞추기 위해서다. 줄마다의 `cwd`를 쓰면 `cd backend` 뒤의 경로가 `src/...`로 바뀌어 git 경로와 어긋난다 (실제 로그로 확인한 문제). 세션을 저장소 루트가 아닌 곳에서 시작했다면 경로가 어긋날 수 있다.
- 검증: 로컬 실제 로그 80개(서브에이전트 포함, 339MB, 65,000줄)를 깨진 줄 0개로 읽었고, 처리 시간 약 16초, 힙 사용 70MB 안팎.
- 서브에이전트 줄에는 `sidechain: true`, `agentId`를 붙인다. 서브에이전트 로그의 문자열 프롬프트는 부모가 넘긴 작업 지시라서 프롬프트로 만들지 않는다.
- 긴 텍스트는 설정한 길이에서 자른다 (`runfilm.session.*`).
- 비밀값 마스킹은 파서 다음 단계에서 한다 (PLAN 3단계).
