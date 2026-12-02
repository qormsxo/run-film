# 입력 로그 포맷 노트

세 도구의 로그를 받는다. 형식은 파일 앞부분 50줄의 키로 판별한다 (`SessionLogFormatDetector`). 여러 도구의 로그를 한 필름에 섞어도 된다.

| 형식 | 판별 기준 |
|---|---|
| Codex | `"type"`이 `session_meta`·`response_item`·`event_msg`·`turn_context`이고 `"payload"`가 있음 |
| Cursor | 줄이 `{"role":"user\|assistant"`로 시작하거나 `{"type":"turn_ended"` |
| Claude Code | 줄이 `{"parentUuid"` 또는 kebab-case `type`(`custom-title` 등)으로 시작하거나 `"sessionId"`가 있음 |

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

슬래시 명령은 `<command-name>/review</command-name>` 와 `<command-args>...</command-args>` 태그로 들어온다. 프롬프트로 남기고 명령 이름과 인자를 따로 뽑는다. `/compact`, `/clear` 같은 앱 조작 명령은 판단 분석에서 턴으로 치지 않는다.

Claude 데스크톱 앱은 붙여 넣은 글을 `<pasted_content ...>…</pasted_content ...>`로 감싼다. 프롬프트로 남기되 직접 쓴 글(`ownText`)과 붙여 넣은 글(`pastedText`)을 나눈다. 판단 분류는 직접 쓴 글을 주로 본다.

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
| 사용자가 거부 | 문자열 `"User rejected tool use"`, `is_error: true`. 거부하며 남긴 말은 content의 `the user said:` 뒤에 있다 |
| AskUserQuestion | content가 `User has answered your questions: "질문"="답"`. 거부하면 위와 같은 거부 |
| ExitPlanMode | 승인: content가 `User has approved your plan`. 반려: 거부 형태 + 사용자가 남긴 말 |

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
| 사람 프롬프트 | `USER_PROMPT` | 프롬프트 첫 줄 (붙여 넣은 글만 있으면 `[붙여 넣은 글] …`) | `text`, `ownText`, `pastedText`, `pastedCount`, `command`, `commandArgs`, `interrupted` |
| assistant `text` | `ASSISTANT_MESSAGE` | 응답 첫 줄 | `text` |
| `tool_use` Write | `FILE_WRITE` | `Write src/A.java` | `toolUseId`, `tool`, `content`, `lineCount` |
| `tool_use` Edit 계열 | `FILE_EDIT` | `Edit src/A.java` | `toolUseId`, `tool`, `oldString`, `newString` |
| `tool_use` Bash, PowerShell | `COMMAND_RUN` | 명령 첫 줄 | `toolUseId`, `tool`, `command`, `description` |
| 그 밖의 `tool_use` | `TOOL_CALL` | 도구 이름 | `toolUseId`, `tool`, `input`(JSON 문자열) |
| `tool_result` | `TOOL_RESULT` | `exit 2 · 첫 줄`, `거부됨 · Write` | `toolUseId`, `tool`, `isError`, `exitCode`, `output`, `rejected`, `rejectionReason`, `writeType` |
| AskUserQuestion·ExitPlanMode 결과 | `USER_ANSWER` | `선택 · 세션`, `계획 반려 · 이유` | `answerKind`(QUESTION, PLAN), `answer`, `approved`, `declined`, `reason` |

- 파일 경로는 세션의 첫 `cwd` 아래면 상대 경로(`/` 구분)로 바꾼다. git 커밋의 파일 경로와 맞추기 위해서다. 줄마다의 `cwd`를 쓰면 `cd backend` 뒤의 경로가 `src/...`로 바뀌어 git 경로와 어긋난다 (실제 로그로 확인한 문제). 세션을 저장소 루트가 아닌 곳에서 시작했다면 경로가 어긋날 수 있다.
- 검증: 로컬 실제 로그 80개(서브에이전트 포함, 339MB, 65,000줄)를 깨진 줄 0개로 읽었고, 처리 시간 약 16초, 힙 사용 70MB 안팎.
- 서브에이전트 줄에는 `sidechain: true`, `agentId`를 붙인다. 서브에이전트 로그의 문자열 프롬프트는 부모가 넘긴 작업 지시라서 프롬프트로 만들지 않는다.
- 긴 텍스트는 설정한 길이에서 자른다 (`runfilm.session.*`).
- 비밀값 마스킹은 파서 다음 단계에서 한다 (PLAN 3단계).

## Cursor 에이전트 대화 기록 (JSONL)

- 위치: `~/.cursor/projects/<프로젝트>/agent-transcripts/<대화 id>/<대화 id>.jsonl`
- 조사 기준: 로컬 기록 81개 (2026-11~12). 깨진 줄 0개, 사용자 메시지 1,835개 모두 시각을 읽음.

| 줄 | 처리 |
|---|---|
| `{"role":"user","message":{"content":[{"type":"text","text":"<timestamp>…</timestamp>
<user_query>…</user_query>"}]}}` | `USER_PROMPT`. 글은 `<user_query>` 안쪽, 없으면 앱 컨텍스트 블록(`<attached_files>` 등)을 걷어 낸 나머지 |
| `{"role":"assistant","message":{"content":[{"type":"text"…},{"type":"tool_use","name":…,"input":…}]}}` | 블록마다 `ASSISTANT_MESSAGE` 또는 도구 이벤트 |
| `{"type":"turn_ended","status":"error","error":"User aborted request"}` (또는 `status: aborted`) | 사용자가 작업을 멈춤 → 중단 표시. 사용 한도 같은 다른 오류는 무시 |

| 도구 | input | 이벤트 |
|---|---|---|
| Write | `path`, `contents` | `FILE_WRITE` |
| StrReplace | `path`, `old_string`, `new_string` | `FILE_EDIT` |
| Shell | `command`, `description`, `working_directory` | `COMMAND_RUN` |
| AskQuestion | `title`, `questions[{prompt, options}]` | `TOOL_CALL` (`질문 · …`) |
| CreatePlan | `name`, `plan` | `TOOL_CALL` (`계획 제안 · …`) |
| Read, Grep, Glob, Delete 등 | | `TOOL_CALL` |

Claude Code와 다른 점:

- **시각**: 사용자 메시지의 `<timestamp>Monday, Nov 9, 2026, 8:10 PM (UTC+9)</timestamp>`(분 단위)뿐이다. AI 출력은 직전 사용자 메시지 시각에서 1ms씩 더해 순서만 지키고 `approxTime` 속성을 붙인다. 같은 분에 온 메시지는 앞 이벤트 바로 뒤로 민다.
- **도구 결과가 없다**: 명령의 종료 코드, 테스트 결과를 알 수 없다. "바뀐 것"의 테스트 배지가 나오지 않는다.
- **AI 질문에 고른 답이 없다**: 질문은 남지만 답은 다음 사용자 메시지에서만 짐작할 수 있다.
- **프로젝트 경로가 없다**: 명령의 `working_directory` 중 가장 짧은 것을 기준으로 상대 경로를 만든다. 없으면 파일 경로들의 공통 폴더를 쓰되, Cursor가 프로젝트 밖에 두는 계획 파일(`~/.cursor/plans/…`)은 뺀다. 이 보정 전에는 실제 기록의 파일 변경 6,789개 중 649개가 절대 경로로 남았고, 보정 뒤 75개(실제로 프로젝트 밖 파일)로 줄었다.

## Codex CLI 세션 로그 (JSONL)

- 위치: `~/.codex/sessions/YYYY/MM/DD/rollout-*.jsonl`
- **실제 로그로 검증하지 못했다.** 이 PC에 Codex가 없어서 공개된 rollout 형식을 기준으로 만들었다.

줄마다 `{"timestamp": "...", "type": "...", "payload": {...}}`.

| type / payload.type | 처리 |
|---|---|
| `session_meta` | `id`를 세션 id로, `cwd`를 경로 기준으로 |
| `turn_context` | `cwd` (session_meta에 없을 때) |
| `event_msg` / `user_message` | `USER_PROMPT` |
| `event_msg` / `turn_aborted` | 중단 표시 |
| `event_msg` / `agent_message` | 건너뜀 (`response_item`의 assistant 메시지와 같은 내용) |
| `response_item` / `message`(role=assistant) | `ASSISTANT_MESSAGE` |
| `response_item` / `message`(role=user) | `user_message` 이벤트가 없는 옛 로그에서만 프롬프트로. `<environment_context>` 같은 앱 블록은 뺌 |
| `response_item` / `function_call` (shell, shell_command, exec_command), `local_shell_call` | `COMMAND_RUN`. `["bash","-lc","…"]`이면 마지막 인자가 명령 |
| `response_item` / `custom_tool_call` 또는 `function_call` apply_patch | 패치를 `*** Add/Update/Delete File:` 단위로 나눠 `FILE_WRITE` / `FILE_EDIT` |
| `response_item` / `function_call_output`, `custom_tool_call_output` | `TOOL_RESULT`. 종료 코드는 `metadata.exit_code` 또는 `Exit code: N` |
| `reasoning`, `token_count` 등 | 저장하지 않음 |

명령 실행 승인 같은 사용자 결정은 rollout에 남지 않아 읽지 않는다.

