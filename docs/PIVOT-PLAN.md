# 방향 전환 계획: "AI가 한 일" → "사람이 AI를 다룬 방식"

> 상태: **제안**. 확인을 받은 뒤 단계별로 고친다. 이 문서는 코드를 바꾸기 전에 현재 구조를 읽고 정리한 것이다.

## 0. 바뀌는 질문

| | 기존 | 변경 |
|---|---|---|
| 면접관이 답을 얻는 질문 | 무엇을 만들었나 | 이 사람은 AI 결과를 그대로 받아쓰나, 리뷰어처럼 판단하나 |
| 주인공 | 에이전트의 출력 (API, 테스트, 커밋) | 사용자의 프롬프트와 결정 |
| 에이전트 출력의 역할 | 본문 | 맥락("사용자가 본 것")과 근거("결과가 어떻게 바뀌었나") |
| 하이라이트 한 개 | "첫 API: GET /api/health" | "본 것 → 요구한 것 → 바뀐 것" |

필름은 지금도 **AI가 만들지 않는다**. 올린 파일을 규칙으로 분석한다. LLM은 옵션으로 붙일 수 있는 자리만 있다 (`HighlightNarrator`). 새 구조에서도 기본은 규칙 기반이고, LLM 분류는 옵션이다.

## 1. 현재 코드: 재사용 / 수정 / 교체

### 실제 로그로 확인한 것

이 PC의 Claude Code 로그 24개 파일:

| 신호 | 개수 | 지금 파서가 잡나 |
|---|---|---|
| 사용자가 직접 쓴 프롬프트 | 568 | 잡음 (`USER_PROMPT`) |
| 그중 붙여 넣은 글이 들어 있는 것 (`<pasted_content>`) | 62 | 본문과 구분 못 함 |
| 작업 중단 (`[Request interrupted by user]`) | 15 | 잡음 (`interrupted`) |
| 도구 실행 거부 (User rejected tool use) | 5 | 잡음 (`rejected`). 이유 문장은 로그에 없음 |
| AI 질문에 대한 선택 답변 (AskUserQuestion), 계획 승인 (ExitPlanMode) | 이 PC 로그에는 0 | 못 잡음 (일반 도구 결과로 처리) |

Cursor 대화 기록은 `~/.cursor/projects/<프로젝트>/agent-transcripts/<id>/<id>.jsonl`에 있다 (이 PC에 81개).
구조는 `role`(user/assistant), `message.content`(text, tool_use), `turn_ended`다.
**시간 정보와 도구 실행 결과가 없다.** 순서는 알 수 있지만 git 커밋과 시간으로 맞출 수 없다.

Codex CLI는 이 PC에 없다 (`~/.codex` 없음). 공개된 형식(`~/.codex/sessions/YYYY/MM/DD/rollout-*.jsonl`)으로 만들 수는 있지만, 실제 로그로 검증하지 못한 채 들어간다.

### 모듈별 판단

| 영역 | 파일 | 판단 | 이유 |
|---|---|---|---|
| 세션 파서 | `ingest/claudecode/ClaudeCodeSessionParser` | **수정** | 사용자 답변·계획 승인 인식, 붙여 넣은 글과 본인이 쓴 글 분리. 나머지(스트리밍, 서브에이전트, 경로)는 그대로 |
| 새 파서 | `ingest/cursor`, `ingest/codex` | **추가** | 공통 인터페이스 `SessionLogParser` + 파일 내용으로 형식 자동 판별 |
| 타임라인 모델 | `ingest/timeline/*` | **재사용** | `EventType`에 `USER_ANSWER` 하나 추가. Cursor처럼 시간이 없으면 순서 번호로 정렬 |
| git 리더, 라우트 추출 | `ingest/git/**` | **재사용** | "결과가 어떻게 바뀌었나"의 근거(바뀐 파일, 새 API) |
| 마스킹 | `ingest/masking/*` | **재사용** | 프롬프트가 주인공이 되므로 오히려 더 중요. 그대로 앞단에서 처리 |
| 업로드·비동기 분석·공유 링크 | `film/**`, `analysis/**`, `storage/**` | **재사용** | 업로드 필드에 형식(Claude Code/Cursor/Codex) 자동 판별만 추가 |
| 하이라이트 탐지기 5종 | `ApiCreated`, `TestRedToGreen`, `LargeRefactor`, `NewModule`, `ErrorResolved` | **교체** (삭제 전 확인) | 하이라이트 종류로는 쓰지 않는다. 계산 로직은 근거 배지로 흡수 (아래 3장) |
| 근거 계산 도구 | `TestRuns`, `Diffs`, `CommandClassifier`, `FailureRecovery`, `DiffSummary` | **재사용** | "이 수정 요청 뒤 테스트 5개 실패 → 통과", "파일 6개 수정" 같은 근거 |
| 선정 | `HighlightSelector` | **재사용 + 점수 기준 변경** | 2분 압축, 종류별 상한, 시간순 정렬은 그대로 |
| LLM 자리 | `HighlightNarrator` | **유지 + 하나 추가** | 분류용 `TurnClassifier` 인터페이스를 같은 방식(빈 등록 + 설정으로 켬)으로 연다 |
| 요약 지표 | `ProjectSummary` | **교체** | 커밋·API·테스트 수 → 판단 지표 (4장) |
| DB | `V2__films_and_analysis.sql` | **V3 추가** | `user_turn` 테이블, `highlight.kind` 값 변경 |
| 플레이어 | `usePlayer`, `Scrubber`, `ChapterList`, `DiffPreview`, `TestResultBadge` | **재사용** | 자동 재생·일시정지·점프는 그대로 |
| 본문 카드 | `Stage.tsx` | **교체** | "본 것 → 요구한 것 → 바뀐 것" 3단 구성 |
| 상단 요약 | `FilmSummary.tsx` | **교체** | 새 지표 |
| 첫 화면 | `HomePage.tsx` (서버 상태만 표시) | **교체** | 업로드 화면 (5장) |

## 2. 데이터 모델 변경안

### 사용자 턴 (새 단위)

분류는 프롬프트 한 줄이 아니라 **턴** 단위로 한다. 턴 = 사용자 메시지 하나 + 앞뒤 맥락.

```
UserTurn
  index            세션 안 순번
  promptSeq        사용자 메시지 이벤트 (타임라인 seq)
  ownText          사용자가 직접 쓴 부분 (붙여 넣은 글 제외)
  pastedText       붙여 넣은 명세가 있으면 그 부분 (요약만 표시)
  sawSeqs          직전 AI 출력: 마지막 응답 문장, 실패한 명령, 제안 ("사용자가 본 것")
  resultSeqs       다음 사용자 메시지 전까지 AI가 한 일 ("바뀐 것")
  signals          구조 신호: INTERRUPTED_BEFORE, TOOL_REJECTED, ANSWERED_QUESTION, PLAN_APPROVED/REJECTED
  labels[]         { type, subtype, matchedPhrase, confidence }
  primaryType      대표 유형 (우선순위로 하나)
  outcome          { filesChanged, linesAdded, linesDeleted, testBefore, testAfter, commits[] }
```

### 테이블 (V3 마이그레이션)

- `user_turn` 추가: `film_id, turn_index, prompt_seq, primary_type, labels jsonb, own_text, saw jsonb, outcome jsonb`
- `highlight.kind` 값: `REQUEST, CORRECTION, VERIFICATION, REJECTION, DIRECTION_CHANGE`
- `highlight.details`: `{ saw, asked, changed, evidence }`
- `film.stats`: 4장의 지표로 교체
- 기존 테이블(`timeline_event`, `git_commit`, `commit_file`, `highlight_event`)은 그대로

## 3. 분류 규칙 (규칙 기반, LLM은 옵션)

### 구조 신호가 키워드보다 우선

키워드는 틀리기 쉽다. 로그 구조에서 확실히 알 수 있는 것을 먼저 쓴다.

| 신호 | 분류 |
|---|---|
| 작업 중단 직후의 메시지 | 거절과 결정 또는 방향 전환 (내용 키워드로 둘 중 고름) |
| 도구 실행 거부 | 거절 (이유는 다음 메시지에서 찾음) |
| AI가 선택지를 묻고 사용자가 고름 / 계획 승인·반려 | 결정 |
| 세션의 첫 메시지, 직전 AI 출력이 없는 메시지 | 요청 |
| 직전 AI가 "~할까요?"로 제안하고 짧게 동의 ("응", "Yes, set up git") | 승인. 따로 하이라이트하지 않고 직전 제안에 묶음 |

### 키워드 규칙 (한국어 + 영어)

| 유형 | 예시 표현 | 세부 유형 |
|---|---|---|
| 수정 요청 | 아니, 다시, 고쳐, 틀렸, 안 돼, 왜 ~해, 이상해, 말고, 빼 | 버그(에러, 깨져, 실패, 안 돼) · 성능(느려, 메모리, 쿼리, N+1) · 설계(구조, 분리, 책임, 레이어, 인터페이스) · 보안(토큰, 비밀, 마스킹, 권한) · 네이밍·표현(이름, 용어, 말, 한글로) · UX(버튼, 화면, 입력창) |
| 검증 요청 | 테스트, 확인해, 검증, 돌려 봐, 실행해 봐, 엣지 케이스, 재현, 실제 로그로 | 테스트 추가 · 엣지 케이스 · 직접 실행 |
| 거절과 결정 | ~말고, 대신, 하지 마, 필요 없어, ~로 진행, ~로 가자 | 이유가 같은 메시지에 있으면 함께 표시 |
| 방향 전환 | 방향을 바꾸, 기존: … 변경:, 처음부터, 그게 아니라 | |
| 요청 | 위에 안 걸린 나머지. 쪼갠 정도(번호 목록, 항목 수)를 함께 기록 | |

- 한 메시지에 여러 유형이 붙을 수 있다. 대표 유형 우선순위: 거절과 결정 > 방향 전환 > 수정 요청 > 검증 요청 > 요청.
- 걸린 표현(`matchedPhrase`)을 화면에 같이 보여 준다. 면접관이 분류 근거를 직접 볼 수 있고, 규칙이 틀려도 숨기지 않는다.
- 작성자가 분류를 고치거나 숨길 수 있게 한다 (`highlight.hidden`, `author_note` 컬럼은 이미 있음. 편집 API는 새로 필요).
- LLM 분류: `TurnClassifier` 인터페이스. 켜면 규칙 결과를 LLM이 다시 판정하고, 실패하면 규칙 결과를 그대로 쓴다. 마스킹이 끝난 텍스트만 넘긴다.

### 이 프로젝트 세션에 적용하면 (예상)

| 시각 | 사용자 메시지 | 분류 | 근거 신호 |
|---|---|---|---|
| 00:40 | 런 필름 기획, PLAN.md에 MVP·스택·모델·API·순서 정리 | 요청 (6개 항목으로 쪼갬) | 첫 메시지 |
| 00:46 | (중단) "스프링부트를 한다는게 … 어울리는 언어로 하는건 별로인가?" | 거절과 결정 | 작업 중단 직후 |
| 00:49 | "Spring Boot로 진행" | 결정 | ~로 진행 |
| 01:36 | 업로드 API … "마스킹하는 처리도 꼭 넣어 줘" | 요청 + 보안 요구 | 마스킹 |
| 07:53 | "아니 한글로 대답을 해라" | 수정 요청 · 표현 | 아니, 한글로 |
| 08:02 | "클로드 코드 로그로만 되는거야? … 입력창을 좀 둬라 … 장면이라는 말좀 쓰지마 …" + 방향 전환 명세 | 방향 전환 + 수정 요청(UX, 표현) + 검증("면접관이 뭘 판단하라는거야") | 기존:/변경:, 쓰지마, 입력창 |

이 세션은 큰 요청이 많고 세세한 수정은 적다. 필름도 그대로 보여 준다 (부풀리지 않는다).

## 4. 화면 요약 지표

| 지표 | 계산 |
|---|---|
| 요청 수 | 사용자 턴 수 (단순 승인 제외) |
| 수정 요청 수와 유형 분포 | 수정 요청 턴 수, 세부 유형별 막대 |
| 검증 요청 비율 | 검증 라벨이 붙은 턴 / 전체 턴 |
| AI 제안 거절 횟수 | 도구 거부 + 중단 후 다른 지시 + 거절 표현 |
| 처음 요청과 최종 결과의 차이 | 첫 요청 원문 요약 ↔ 마지막 상태(커밋·파일·테스트), 그 사이 방향 전환 목록 |

마지막 항목은 규칙 기반으로는 "의미 비교"를 할 수 없다. 처음 요청과 마지막 상태를 나란히 놓고, 그 사이 방향 전환·결정 목록을 보여 주는 것까지가 규칙으로 할 수 있는 범위다. 한 문장 요약은 LLM 옵션을 켰을 때만 만든다.

## 5. 첫 화면 = 업로드 화면

지금 `localhost:3000`은 서버 상태만 보여 준다. 다음으로 바꾼다.

- 도구 고르기: Claude Code / Cursor / Codex. 고르면 **어떤 파일을 어디서 가져오는지** 안내가 바뀐다.
  - Claude Code: `%USERPROFILE%\.claude\projects\<프로젝트 경로>\*.jsonl`
  - Cursor: `%USERPROFILE%\.cursor\projects\<프로젝트>\agent-transcripts\*\*.jsonl`
  - Codex: `%USERPROFILE%\.codex\sessions\YYYY\MM\DD\rollout-*.jsonl`
- 세션 로그 파일 입력 (여러 개), git bundle 입력 (선택, 만드는 명령 안내), 제목, 설명
- 배포 환경에서는 업로드 토큰 입력칸
- 올리면 진행 상태를 보여 주고, 끝나면 필름 링크로 이동
- 서버 상태는 화면 아래 작은 표시로 줄임

## 6. 용어

화면과 문서에서 "장면"을 쓰지 않는다. 하나하나를 **판단**이라고 부르고, 버튼은 "이전 / 다음", 목록은 "전체 흐름"으로 한다.
(예: "판단 3 / 8", "다음 ▶")

## 7. 작업 순서

각 단계에서 테스트를 통과시키고 커밋한다 (gitmoji).

1. **파서 보강**: Claude Code 사용자 답변·계획 승인, 붙여 넣은 글 분리. `SessionLogParser` 인터페이스와 형식 자동 판별
2. **Cursor 파서** (실제 로그로 검증), **Codex 파서** (공개 형식 기준, 실제 로그 미검증으로 표시)
3. **턴 분할 + 규칙 분류기** + `TurnClassifier` 인터페이스. 이 PC의 실제 로그로 분류 결과 표를 뽑아 확인받음
4. **하이라이트·지표 교체**: V3 마이그레이션, 판단 하이라이트 생성, `HighlightSelector` 점수 변경. 기존 탐지기 정리(삭제 전 확인)
5. **업로드 화면**
6. **필름 화면 재구성**: 3단 카드, 새 요약 지표, 용어
7. **README와 docs**: 서비스 설명, PLAN.md, API.md, log-formats.md, 데모 스크립트(Cursor 로그도 모으게)

## 8. 진행 전에 정할 것

1. 기존 탐지기 5종: (권장) 하이라이트 종류에서 빼고 계산 로직만 근거 배지로 흡수 / 완전 삭제 / 보조 하이라이트로 유지
2. 이미 만든 필름 데이터(로컬 DB): (권장) 지우고 새로 분석 / 옛 형식으로 계속 보이게 유지
3. Codex 파서: 실제 로그 없이 공개 형식으로 넣을지, 로그를 구할 때까지 미룰지
