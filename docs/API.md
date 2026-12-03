# API

모든 요청은 같은 도메인의 `/api` 아래로 갑니다 (nginx가 백엔드로 넘김). 오류는 RFC 9457 `application/problem+json`입니다.
업로드의 `lang`(`ko` 기본, `en`)은 AI가 쓰는 문장의 언어입니다.

공개 서버에서는 업로드에 `X-Upload-Token` 헤더가 필요합니다 (`RUNFILM_UPLOAD_TOKEN`).


## 0. 업로드 화면용 설정 (`GET /api/films/options`, 누구나)

```json
{ "tokenRequired": false, "maxSessionFiles": 20, "maxSessionLogMb": 50, "maxTotalMb": 250, "maxBundleMb": 200,
  "formats": ["CLAUDE_CODE", "CURSOR", "CODEX"], "aiProvider": "cloudflare" }
```

업로드 화면은 이 값으로 토큰 입력칸을 보일지 정하고 파일 크기를 미리 검사합니다. 토큰 값은 내보내지 않습니다.

## 1. 업로드 → 분석 시작 (`POST /api/films`, multipart)

| 필드 | 필수 | 설명 |
|---|---|---|
| `title` | ✅ | 최대 100자 |
| `description` | | 최대 1000자 |
| `sessionLogs` | ✅ | 세션 로그 `.jsonl`, 여러 개 가능 (최대 20개, 파일당 50MB). Claude Code·Cursor·Codex 중 어느 것인지 파일 앞부분으로 판별하고, 알 수 없으면 400 |
| `repoBundle` | | `git bundle create repo.bundle --all` 로 만든 파일 (최대 200MB) |
| `aiSummary` | | `true`면 대화를 AI로 단계별 요약하는 데 동의. 요약한 필름은 대화 원문을 공개하지 않음. 기본 `false`. `GET /api/films/options`의 `aiProvider`가 있을 때만 요약됨 |
| `repoPath` | | 서버의 저장소 경로. `GIT_ALLOWED_ROOTS`로 허용한 경우만. `repoBundle`과 함께 쓸 수 없음 |

```powershell
curl.exe -X POST http://localhost:3000/api/films -H "X-Upload-Token: <토큰, 설정한 경우>" -F "title=내 프로젝트" -F "sessionLogs=@session.jsonl" -F "repoBundle=@repo.bundle"
```

응답 `202 Accepted` (편집 토큰은 이때 한 번만 보여 줍니다):

```json
{ "filmId": 1, "slug": "4teoxDDBjy", "editToken": "…", "jobId": 1,
  "statusUrl": "/api/films/1/jobs/1",
  "shareUrl": "http://localhost:3000/f/4teoxDDBjy",
  "apiUrl": "/api/public/films/4teoxDDBjy" }
```

`shareUrl`이 면접관에게 보내는 링크입니다. 앞부분은 `PUBLIC_BASE_URL` 환경 변수(기본 `http://localhost:3000`)로 바꿉니다.

## 2. 작업 상태 (`GET /api/films/{filmId}/jobs/{jobId}`, 헤더 `X-Edit-Token` 필요)

`status`: `QUEUED` → `RUNNING` → `SUCCEEDED` / `FAILED`. `step`(`PARSING_SESSIONS`, `READING_GIT`, `MASKING`, `MERGING`, `DETECTING_HIGHLIGHTS`, `SAVING`)과 `progress`(0~100)로 진행 단계를 보여 주고, 실패하면 `error`에 이유가 들어갑니다. 토큰이 틀리면 404입니다.

## 3. 공개 필름 (`GET /api/public/films/{slug}`, 누구나)

편집 토큰·원본 파일 이름·내부 id는 내보내지 않습니다.

| 항목 | 내용 |
|---|---|
| `stats.judgment` | 요청 수(`requests`, 동의만 한 메시지 제외), `approvals`, `corrections`와 `correctionKinds`(BUG, PERFORMANCE, DESIGN, SECURITY, NAMING, UX, OTHER), `verifications`·`verificationRatio`, `rejections`, `decisions`, `directionChanges`, `judgments`·`judgmentRatio`(수정·검증·거절·방향 전환이 하나라도 붙은 요청), `firstRequest`, `turningPoints`(방향 전환·거절, 시간순 최대 8개), `finalState`(커밋 수, 바뀐 파일 수, 새 API, 마지막 테스트) |
| `stats` 그 밖 | `sessions`, `sessionFormats`(형식별 파일 수), `commits`, `turns`, `maskedSecrets` 등 |
| `highlights[]` | 2분 분량의 판단. `kind`(REQUEST, CORRECTION, VERIFICATION, DECISION, DIRECTION_CHANGE), `title`("수정 요청 · 버그"), `description`(사용자가 쓴 글), `offsetSeconds`, `durationSeconds`, `diff`, `details` |
| `highlights[].details` | `saw`(사용자가 직전에 본 AI 출력: AI_MESSAGE, FAILURE, PROPOSAL, REJECTED_TOOL), `asked`(직접 쓴 글, 붙여 넣은 글), `labels`·`primary`(유형, 세부 유형, 근거 표현 `phrase`, 확신도 `confidence`), `signals`(INTERRUPTED_BEFORE, TOOL_REJECTED 등), `changed`(바뀐 파일, 줄 수, 명령 수, 테스트 전후, 커밋, 새 API, AI의 첫 답), `testBadge`, `summary`(AI 요약 `saw`·`asked`. 요약한 것만). 단계별로 요약한 필름(`stats.story`가 있음)은 `stage`(단계 번호, 0부터)가 있고 `saw`, `asked`, `signals`, `phrase`, AI의 첫 답이 없음. `turns`도 빈 목록 |
| `turns[]` | 하이라이트로 뽑히지 않은 것까지 모든 사용자 메시지: 시각, 대표 유형, 동의만 했는지, 글 앞부분(280자), 분류, 하이라이트 여부 |

## 4. 필름 화면 (`/f/{slug}`)

공유 링크를 열면 바로 재생됩니다.

- **맨 위 요약**: "요청 N번 중 M번은 AI 결과를 그대로 받지 않았다"는 한 문장, 요청·수정 요청(유형 분포)·검증 요청 비율·AI 제안 거절 수, 처음 요청 → 중간에 바꾼 것 → 최종 결과
- **판단 하나**: AI가 내놓은 것(작고 흐리게) → 요구한 것(가장 크게, 유형과 분류 근거) → 그 뒤에 바뀐 것(테스트 전후 배지, diff 미리보기, 커밋)
- **조작**: 재생·일시정지, 이전·다음, 길이에 비례한 칸을 눌러 이동. 키보드 `Space`, `←` `→`, `Home`
- **전체 흐름**: 모든 사용자 메시지를 시간순으로. 하이라이트로 뽑힌 줄을 누르면 그 판단으로 이동
- 분석 중이면 3초마다 다시 확인해 끝나면 자동으로 열리고, 없는 링크·분석 실패·서버 오류는 각각 안내 문구를 보여 줍니다.

## 오류

모든 오류는 RFC 9457 `application/problem+json`입니다. 형식이 틀린 업로드는 400, 업로드 토큰이 없거나 틀리면 401, 크기 초과는 413, 업로드를 너무 자주 하면 429, 분석 대기열이 가득 차면 503(`Retry-After`)입니다.

## 민감 정보 마스킹

분석은 파싱 바로 다음에 마스킹을 합니다. 그래서 그 뒤의 판단 분류, DB 저장, LLM 확장 지점은 가린 데이터만 봅니다. 사용자 메시지(직접 쓴 글과 붙여 넣은 글)도 같은 규칙으로 가립니다.

- **형식이 정해진 토큰**: GitHub, Anthropic, OpenAI, AWS, Stripe, Slack, Google, npm 토큰, JWT, 개인키 블록, Bearer 토큰
- **키 이름으로 찾는 값**: `password`, `secret`, `token`, `api_key` 등이 들어간 이름에 대입된 리터럴·설정값, URL·쿼리·명령행의 비밀번호. `request.password()` 같은 코드와 `${DB_PASSWORD}` 같은 자리표시자는 남깁니다.
- **.env 파일**: 키 이름과 상관없이 모든 값. `.env`를 쓴 Write/Edit, 커밋 patch, `cat .env`나 Read로 읽은 출력이 해당합니다.
- **개인 정보**: 이메일, 홈 디렉터리의 사용자 이름(Windows, macOS, Linux, Git Bash, WSL 경로, `ls -l` 출력)
- **한 번 찾은 값은 어디서나**: 한 곳에서 가린 비밀값과 사용자 이름은 다른 곳(요약, 다른 명령, 커밋 메시지)에 그대로 나와도 지웁니다.
- 원본 업로드 파일은 분석이 끝나면 성공·실패와 상관없이 지웁니다 (`runfilm.storage.keep-raw=false`).

패턴으로 알아볼 수 없는 값(평문 속 회사 이름, 맨 단어로만 나온 비밀번호 등)은 가려지지 않을 수 있습니다. 공유하기 전에 공개 화면을 한 번 확인하세요.
