# API

모든 요청은 같은 도메인의 `/api` 아래로 갑니다 (nginx가 백엔드로 넘김). 오류는 RFC 9457 `application/problem+json`입니다.
공개 서버에서는 업로드에 `X-Upload-Token` 헤더가 필요합니다 (`RUNFILM_UPLOAD_TOKEN`).


## 1. 업로드 → 분석 시작 (`POST /api/films`, multipart)

| 필드 | 필수 | 설명 |
|---|---|---|
| `title` | ✅ | 최대 100자 |
| `description` | | 최대 1000자 |
| `sessionLogs` | ✅ | Claude Code 세션 로그 `.jsonl`, 여러 개 가능 (최대 20개, 파일당 50MB) |
| `repoBundle` | | `git bundle create repo.bundle --all` 로 만든 파일 (최대 200MB) |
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

`status`: `QUEUED` → `RUNNING` → `SUCCEEDED` / `FAILED`. `step`과 `progress`(0~100)로 진행 단계를 보여 주고, 실패하면 `error`에 이유가 들어갑니다. 토큰이 틀리면 404입니다.

## 3. 공개 필름 (`GET /api/public/films/{slug}`, 누구나)

제목, 통계(이벤트 수, 가린 민감 정보 수 등), 2분 분량 하이라이트(시작 시점, 제목, 한 줄 설명, diff 요약)를 돌려줍니다. 편집 토큰·원본 파일 이름·내부 id는 내보내지 않습니다.

## 4. 트레일러 화면 (`/f/{slug}`)

공유 링크를 열면 바로 재생됩니다.

- **맨 위 요약**: 커밋 수, 만든 API 수, 테스트 수(출력에서 읽은 테스트 개수 중 최대값과 실행 횟수, 마지막 결과), 필름 길이. 알 수 없는 값은 숫자를 지어내지 않고 "기록 없음" 등으로 씁니다.
- **장면**: 하이라이트 종류와 시각, 제목, 한 줄 설명, 그 시점의 테스트 결과 배지, diff 미리보기(파일 목록 + 최대 12줄 코드)
- **조작**: 재생·일시정지, 이전·다음 장면, 장면 길이에 비례한 칸을 눌러 이동, 아래 "전체 장면" 목록에서 이동. 키보드 `Space`, `←` `→`, `Home`
- 분석 중이면 3초마다 다시 확인해 끝나면 자동으로 열리고, 없는 링크·분석 실패·서버 오류는 각각 안내 문구를 보여 줍니다.

## 오류

모든 오류는 RFC 9457 `application/problem+json`입니다. 형식이 틀린 업로드는 400, 업로드 토큰이 없거나 틀리면 401, 크기 초과는 413, 업로드를 너무 자주 하면 429, 분석 대기열이 가득 차면 503(`Retry-After`)입니다.

## 민감 정보 마스킹

분석은 파싱 바로 다음에 마스킹을 합니다. 그래서 그 뒤의 하이라이트 탐지, DB 저장, LLM narrator는 가린 데이터만 봅니다.

- **형식이 정해진 토큰**: GitHub, Anthropic, OpenAI, AWS, Stripe, Slack, Google, npm 토큰, JWT, 개인키 블록, Bearer 토큰
- **키 이름으로 찾는 값**: `password`, `secret`, `token`, `api_key` 등이 들어간 이름에 대입된 리터럴·설정값, URL·쿼리·명령행의 비밀번호. `request.password()` 같은 코드와 `${DB_PASSWORD}` 같은 자리표시자는 남깁니다.
- **.env 파일**: 키 이름과 상관없이 모든 값. `.env`를 쓴 Write/Edit, 커밋 patch, `cat .env`나 Read로 읽은 출력이 해당합니다.
- **개인 정보**: 이메일, 홈 디렉터리의 사용자 이름(Windows, macOS, Linux, Git Bash, WSL 경로, `ls -l` 출력)
- **한 번 찾은 값은 어디서나**: 한 곳에서 가린 비밀값과 사용자 이름은 다른 곳(요약, 다른 명령, 커밋 메시지)에 그대로 나와도 지웁니다.
- 원본 업로드 파일은 분석이 끝나면 성공·실패와 상관없이 지웁니다 (`runfilm.storage.keep-raw=false`).

패턴으로 알아볼 수 없는 값(평문 속 회사 이름, 맨 단어로만 나온 비밀번호 등)은 가려지지 않을 수 있습니다. 공유하기 전에 공개 화면을 한 번 확인하세요.
