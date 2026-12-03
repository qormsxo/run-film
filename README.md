# Run Film

AI 코딩 도구(Claude Code, Cursor, Codex)의 세션 로그를 받아, **개발자가 AI를 어떻게 다뤘는지**를 면접관이 링크 하나로 2분 안에 보게 해 주는 웹앱입니다.
AI가 짠 코드가 아니라 사람의 판단이 주인공입니다. 무엇을 요청했고, AI 결과에서 무엇을 문제로 잡아 고치라고 했고, 무엇을 검증하라고 했고, 어떤 제안을 거절했는지를 로그에서 골라 보여 줍니다.

<!-- demo-film:start -->
**데모**: 준비 중입니다. 배포 후 `scripts/make-demo-film.ps1 -UpdateReadme`를 실행하면 이 자리에 링크가 들어갑니다.
<!-- demo-film:end -->

데모 필름은 **Run Film 자신을 만든 개발 세션**으로 만들었습니다. 이 저장소를 Claude Code로 만든 로그가 그대로 입력입니다. 중간에 서비스 방향을 "AI가 한 일"에서 "사람의 판단"으로 바꾼 순간도 필름에 나옵니다.

![Run Film 필름 화면: 위에 메시지 종류별 색 필름 칸, 아래에 AI가 내놓은 것 → 요구한 것 순서의 판단 하나](docs/images/film-page.jpg)

## 한눈에

| | |
|---|---|
| 질문 | 이 사람은 AI 결과를 그대로 받아쓰나, 리뷰어처럼 판단하나 |
| 입력 | 세션 로그 `.jsonl` (Claude Code, Cursor, Codex. 형식은 파일 내용으로 자동 판별) + 선택으로 git bundle |
| 판단 하나 | **AI가 내놓은 것 → 사용자가 요구한 것 → 그 뒤에 바뀐 것**(코드, 테스트 전후, 커밋) |
| 판단 유형 | 요청, 수정 요청(버그·성능·설계·보안·표현·화면), 검증 요청(테스트·엣지 케이스·직접 실행), 거절과 결정, 방향 전환 |
| 요약 지표 | 요청 수, 수정 요청 수와 유형 분포, 검증 요청 비율, AI 제안 거절 수, 처음 요청 → 중간에 바꾼 것 → 최종 결과 |
| 만드는 방식 | 규칙 기반 분류. 분류마다 근거가 된 표현을 화면에 함께 보여 줌. 올린 사람이 동의하면 Cloudflare Workers AI가 프로젝트와 상관없는 말을 빼고 단계별로 요약하며, 이때 대화 원문은 공개하지 않음. LLM 분류는 인터페이스만 열어 둠 |
| 스택 | Spring Boot 4.2 (Java 21), PostgreSQL 16, JGit, React 19 + TypeScript + Vite, nginx, Docker Compose, Cloudflare Tunnel |
| 테스트 | 백엔드 239개 (단위 + Testcontainers 통합 테스트) |

## 아키텍처

### 배포 구성

서버 한 대에서 docker compose로 전부 돌리고, Cloudflare Tunnel로만 바깥과 연결합니다. 서버는 포트를 하나도 열지 않습니다.

```mermaid
flowchart LR
    viewer["면접관 브라우저"] -->|HTTPS| cf["Cloudflare<br/>DNS · TLS · CDN · 100MB 본문 제한"]
    author["작성자<br/>업로드 화면 또는 make-demo-film.ps1"] -->|"HTTPS + X-Upload-Token"| cf
    cf -->|"Tunnel (서버에서 먼저 연결)"| tunnel["cloudflared"]
    subgraph server["서버 한 대 · docker-compose.prod.yml"]
        tunnel --> nginx["nginx<br/>정적 파일 · /api 프록시<br/>업로드 속도 제한"]
        nginx -->|"/api"| backend["Spring Boot<br/>REST API + 분석 워커(스레드 풀)"]
        backend --> db[("PostgreSQL<br/>필름 · 타임라인 · 사용자 턴 · 하이라이트")]
        backend --> uploads[("업로드 원본<br/>분석 끝나면 삭제")]
    end
```

### 분석 파이프라인

업로드 요청은 파일을 저장하고 작업을 만든 뒤 바로 `202`를 돌려줍니다. 분석은 백그라운드 스레드 풀에서 돕니다.

```mermaid
flowchart LR
    logs["세션 로그 .jsonl<br/>Claude Code · Cursor · Codex"] --> detect["형식 판별"] --> parser["형식별 스트리밍 파서"]
    bundle["git bundle"] --> git["JGit 리더<br/>커밋 · diff · 라우트 변화"]
    parser --> mask["마스킹<br/>① 규칙으로 가림<br/>② 찾은 값을 전체에서 다시 지움"]
    git --> mask
    mask --> merge["시간순 병합"]
    merge --> turns["사용자 턴으로 나누기<br/>본 것 · 요구한 것 · 바뀐 것"]
    turns --> classify["판단 분류<br/>구조 신호 → 표현 규칙"]
    classify -.->|선택| llm["LlmTurnClassifier<br/>(꺼져 있음)"]
    classify --> evidence["근거 붙이기<br/>파일 변경 · 테스트 전후 · 커밋"]
    evidence --> select["2분 선정<br/>8~12개"]
    select --> save[("한 트랜잭션으로<br/>교체 저장")]
```

| 패키지 | 하는 일 |
|---|---|
| `ingest/session` | 형식 판별, 파서 공통 인터페이스, 직접 쓴 글과 붙여 넣은 글 나누기 |
| `ingest/claudecode` · `ingest/cursor` · `ingest/codex` | 형식별 로그 → 정규화 이벤트 (사용자 메시지, AI 질문에 고른 답·계획 승인, 파일 쓰기·수정, 명령과 종료 코드, 거부·중단) |
| `ingest/git` | JGit으로 bundle·저장소 읽기, 커밋별 파일 변경·줄 수·새 API 라우트 |
| `ingest/masking` | 비밀값·개인 정보 가리기 |
| `ingest/timeline` | 세션 이벤트 + 커밋 시간순 병합 |
| `judgment` | 사용자 턴 나누기, 규칙 기반 판단 분류, 턴별 근거, 판단 요약 지표 |
| `highlight` | 턴 → 하이라이트, 2분 선정, 테스트 결과·diff 계산 도구, LLM 문구 확장 지점 |
| `analysis` | 비동기 작업 실행, 재시작 복구 |
| `film` | 업로드·작업 상태·공개 API, 저장소(JdbcClient) |
| `frontend/src/pages` | 업로드 화면, 필름 화면 |

## 기술적으로 고민한 점

### 1. 판단을 어떻게 알아보나 → 키워드보다 로그 구조를 먼저

"아니", "고쳐" 같은 표현만 보면 틀리기 쉽습니다. 그래서 로그 구조에서 확실히 알 수 있는 신호를 먼저 봅니다.

| 구조 신호 | 분류 |
|---|---|
| AI가 낸 계획을 승인·반려, AI 질문의 선택지를 고름 | 거절과 결정 |
| AI의 파일 쓰기·명령 실행을 사용자가 거부함 | 거절과 결정 |
| AI 작업을 멈춘 직후의 메시지 | 글에서 수정·방향 전환이 읽히면 그 유형, 되묻는 질문이면 거절과 결정 |
| 직전 AI 응답이 "~할까요?"로 끝나고 "응", "Yes, set up git"처럼 동의만 함 | 승인. 요청 수와 하이라이트에서 뺌 |
| 세션의 첫 메시지 | 요청. 고칠 결과가 아직 없으므로 수정 요청은 붙이지 않음 |

그다음에 사용자가 **직접 쓴 글**의 표현을 봅니다. 붙여 넣은 명세는 "버그, 성능, 설계" 같은 단어가 목록으로 들어 있는 일이 많아서 방향 전환만 봅니다.
"말고", "빼고"는 AI가 제안한 직후일 때만 거절로 보고, 그 밖에는 요청의 조건("코드는 아직 쓰지 말고")으로 봅니다.

규칙은 틀릴 수 있습니다. 그래서 화면에 **분류 근거가 된 표현**(예: `"아니"`, `"AI의 도구 실행을 거부함"`)과 확신이 낮다는 표시를 그대로 보여 줍니다. 면접관이 분류를 믿지 않고 원문으로 판단할 수 있게 하려는 것입니다.

### 2. 규칙을 실제 로그로 다듬었다

테스트용 문장만 믿지 않고 이 PC의 실제 로그(Claude Code 583턴, Cursor 1,800턴)에 돌려 유형별 표본을 읽고 오분류를 고쳤습니다.

- 작업을 멈춘 뒤 "아니 노션에다 하라고"처럼 고치라고 한 말이 전부 "거절과 결정"으로 잡혔습니다 → 멈춘 뒤의 글에서 수정이 읽히면 수정 요청으로, 되묻는 질문일 때만 거절로 바꿨습니다.
- `파일별로`의 "별로", 명세 속 "정합성 검증 파이프라인"의 "검증"이 걸렸습니다 → 단어 경계와 명령형("검증해 봐", "테스트한 거 맞아?")으로 좁혔습니다.
- `/compact` 같은 앱 조작 명령이 요청으로 세어졌습니다 → 턴에서 뺐습니다.

이런 사례는 모두 테스트로 고정했습니다.

### 3. 도구마다 로그가 다르다 → 형식 자동 판별, 못 읽는 것은 못 읽는다고 쓰기

| | Claude Code | Cursor | Codex |
|---|---|---|---|
| 위치 | `~/.claude/projects/<경로>/*.jsonl` | `~/.cursor/projects/<프로젝트>/agent-transcripts/*/*.jsonl` | `~/.codex/sessions/YYYY/MM/DD/rollout-*.jsonl` |
| 시각 | 이벤트마다 ms | 사용자 메시지에만 분 단위 | 이벤트마다 ms |
| 명령 결과·테스트 결과 | 있음 | 없음 | 있음 |
| AI 질문에 고른 답·계획 승인 | 있음 | 없음 | 없음 |
| 검증 | 실제 로그 24개 | 실제 로그 81개 (깨진 줄 0) | 공개 형식 기준, 실제 로그 미검증 |

업로드 화면은 도구를 고르면 로그 위치를 안내하지만, 서버는 파일 앞부분 몇 줄의 키로 형식을 알아봅니다. 여러 도구의 로그를 섞어 올려도 됩니다.
Cursor는 AI 출력에 시각이 없어서 직전 사용자 메시지 시각에서 1ms씩 더해 순서만 지키고, 경로 기준 폴더가 없어서 명령의 작업 폴더(없으면 Cursor 앱 폴더를 뺀 파일들의 공통 폴더)를 씁니다. 이 보정으로 실제 로그의 절대 경로가 649개에서 75개로 줄었습니다.

### 4. 로그는 크고 지저분하다 → 줄 단위 스트리밍

Claude Code 로그는 대부분이 앱 내부 기록이고 한 줄이 수백 KB인 경우도 있습니다. 파일 전체를 메모리에 올리지 않고 줄 단위로 읽으며, 필요 없는 줄은 JSON 파싱 없이 건너뜁니다.
실제 로그 80개(339MB, 65,000줄)로 **깨진 줄 0개, 약 16초, 힙 70MB 안팎**을 확인했습니다. 세션 중 `cd backend`로 작업 폴더가 바뀌면 파일 경로가 git 경로와 어긋나는 버그도 이때 찾아, 세션의 첫 폴더를 기준으로 삼게 고쳤습니다.

### 5. 사용자의 글이 그대로 공개된다 → 마스킹을 맨 앞에, 두 번 훑기

이제 사용자의 프롬프트가 화면의 주인공이라 마스킹이 더 중요해졌습니다. 마스킹은 파싱 바로 다음에 해서 분류, DB 저장, AI 요약이 모두 가린 데이터만 봅니다. 원본 업로드는 분석이 끝나면 지웁니다.

- 1차: 형식이 정해진 토큰(GitHub, Anthropic, OpenAI, AWS 등), `password`·`token` 같은 이름의 값, `.env` 파일의 모든 값, 이메일, 홈 경로의 사용자 이름
- 2차: 1차에서 찾은 값과 사용자 이름이 **다른 곳에 그대로 나오면** 다시 지움

2차는 실제 로그에서 `.env` 값이 명령 결과 요약 문장 중간에, 사용자 이름이 `ls -l` 출력과 Git Bash 경로에 남은 것을 보고 만들었습니다. 통합 테스트는 프롬프트에 심어 둔 가짜 비밀값이 사용자 턴 테이블을 포함한 DB 어디에도 남지 않는지 확인합니다.

### 6. 분석은 오래 걸리고 서버는 재시작된다 → 작업 테이블 + 조건부 UPDATE

- 업로드는 바로 `202`를 주고, 분석은 크기와 대기열이 정해진 스레드 풀에서 돕니다. 대기열이 차면 `503 + Retry-After`. Redis나 Kafka 없이 DB의 작업 테이블로 상태를 관리합니다.
- `UPDATE ... SET status='RUNNING' WHERE id=? AND status='QUEUED'`가 성공한 쪽만 실행해 같은 작업이 두 번 돌지 않습니다.
- "이전 결과 삭제 → 새 결과 저장 → 필름 READY → 작업 SUCCEEDED"를 한 트랜잭션으로 처리합니다.
- 서버가 켜지면 멈춘 작업을 이어서 실행합니다.

### 7. 근거는 지어내지 않는다

- "바뀐 것"은 그 턴 동안 **실제로 반영된** 파일 변경(거부·오류 난 쓰기는 뺌), 턴 전후의 테스트 결과, 그 사이 커밋과 새 API입니다.
- 테스트 개수는 테스트 출력의 요약 줄(Gradle, Maven, pytest, Jest, Vitest)에서 읽은 경우만 보여 줍니다.
- 새 API는 diff 줄이 아니라 커밋 전·후 파일 전체에서 라우트를 뽑아 비교합니다. 클래스의 `@RequestMapping` 경로를 놓치거나, 파일을 옮기기만 해도 "새 API"로 잡히는 문제를 피하려는 것입니다.
- 커밋 시각은 초 단위, 로그는 밀리초 단위라 초 단위로 자른 시각으로 먼저 비교합니다.
- "처음 요청과 최종 결과의 차이"는 규칙으로 의미를 비교할 수 없습니다. 그래서 처음 요청, 중간의 방향 전환·거절 목록, 최종 상태(커밋·파일·마지막 테스트)를 나란히 놓는 데까지만 하고, 한 문장 요약은 LLM을 붙였을 때의 몫으로 남겼습니다.

### 8. AI 요약은 틀릴 수 있다 → 문장만 맡기고 사실은 로그에서

- 올린 사람이 동의하면 AI가 대화 전체를 읽고 2~6단계로 나눕니다. "넣었어", "한글로 답해"처럼 프로젝트와 상관없는 말은 화면과 지표에서 뺍니다.
- 이렇게 만든 필름은 공개 API에도 대화 원문을 내보내지 않습니다.
- 판단 문장은 그 메시지만 따로 보여 주고 쓰게 합니다. 한꺼번에 쓰게 했더니 AI가 고른 기술을 개발자가 정한 것처럼 썼습니다.
- 글에 없는 이름·숫자가 있거나 "구현함"처럼 AI가 한 일을 개발자가 한 일로 쓴 판단 문장은 버립니다. 뜻을 잘못 옮긴 것까지 잡지는 못해서, 화면에 AI 요약이라고 밝힙니다.
- 판단 종류는 규칙으로 나누고, 바뀐 파일·테스트·커밋은 로그와 git에서 가져옵니다.
- 동의하지 않았거나 무료 한도를 넘거나 AI가 실패하면 원문이 나오는 기존 화면을 씁니다.

### 9. 업로드를 받는 공개 서버 → 여러 겹의 방어

| 단계 | 막는 것 |
|---|---|
| Cloudflare | 본문 100MB 초과 (요금제 상한) |
| nginx | 본문 크기, 방문자 IP(`CF-Connecting-IP`)당 업로드 분당 6회 |
| 업로드 토큰 필터 | 토큰 없는 업로드. multipart를 파싱하기 **전에** 거절 |
| Spring multipart | 파일·요청 크기 |
| 업로드 서비스 | 파일 수, 확장자, 내용(어느 도구의 로그인지, git bundle 헤더), 저장하면서 실제로 읽은 바이트 수 |
| 공개 API | 편집 토큰(256비트, SHA-256 해시만 저장), 원본 파일 이름, 이벤트 원문은 내보내지 않음 |

### 10. 왜 Cloudflare Pages·Workers만으로 배포하지 않았나

백엔드가 JVM(Spring Boot)과 PostgreSQL이라 Pages·Workers에서는 돌릴 수 없습니다. Cloudflare Containers는 쉴 때 컨테이너가 잠들고 디스크가 유지되지 않아, 오래 걸리는 분석과 업로드 원본을 두기 불편합니다.
그래서 **서버 한 대 + docker compose + Cloudflare Tunnel**을 택했습니다. 로컬과 배포 구성이 같고, 도메인·HTTPS·CDN·DDoS 방어는 Cloudflare가 맡습니다.

### 11. 기술 스택 선택

실무 경력은 Spring Boot 위주인데 공개 GitHub에는 NestJS 프로젝트가 대부분이라, Spring 쪽 공개 코드를 채우려고 Spring Boot를 택했습니다.
대량 저장은 JPA 대신 `JdbcClient`와 JDBC 배치(`reWriteBatchedInserts`)를 씁니다. 결과가 jsonb와 대량 INSERT 위주라서입니다.

## 실행하기 (로컬)

필요한 것: Docker Desktop

```powershell
docker compose up --build -d
```

http://localhost:3000 을 열면 업로드 화면이 나옵니다. 도구를 고르면 로그 위치가 안내되고, 세션 로그(`.jsonl`)와 선택으로 git bundle을 올리면 분석이 끝난 뒤 필름 링크(`/f/{slug}`)를 줍니다.

이 프로젝트 자신의 세션 로그로 바로 만들어 보려면:

```powershell
.\scripts\make-demo-film.ps1 -Server http://localhost:3000
```

포트가 겹치면 `.env.example`을 `.env`로 복사해 `DB_PORT`(기본 5433), `BACKEND_PORT`(8080), `FRONTEND_PORT`(3000)를 바꿉니다.
컨테이너 없이 개발하려면 `docker compose up -d db` 후 `backend`에서 `.\gradlew.bat bootRun`(JDK 21 필요), `frontend`에서 `npm run dev`(http://localhost:5173)를 실행합니다.

## 배포 (Cloudflare)

[docs/DEPLOY.md](docs/DEPLOY.md)에 순서대로 정리했습니다. 요약:
n도메인 없이 무료로 올리는 방법(Cloudflare + Render + Supabase)은 [docs/DEPLOY-FREE.md](docs/DEPLOY-FREE.md)에 있습니다.

1. Docker가 되는 리눅스 서버 한 대 (2 vCPU / 4GB 이상 권장)
2. Cloudflare Zero Trust에서 Tunnel을 만들고, 공개 호스트 이름을 `http://frontend:80`으로 연결
3. `.env.prod` 작성 (DB 비밀번호, 도메인, 업로드 토큰, 터널 토큰)
4. `docker compose -f docker-compose.prod.yml --env-file .env.prod up -d --build`
5. `.\scripts\make-demo-film.ps1 -Server https://<도메인> -UploadToken <토큰> -UpdateReadme`로 데모 필름을 만들고 README 링크를 채움

## API

업로드, 작업 상태, 공개 필름 API와 마스킹 규칙은 [docs/API.md](docs/API.md)에, 세 도구의 로그 형식은 [docs/log-formats.md](docs/log-formats.md)에 있습니다.

## 테스트

```powershell
docker run --rm -v "${PWD}/backend:/workspace" -v runfilm-gradle-cache:/root/.gradle -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -w /workspace eclipse-temurin:21-jdk sh ./gradlew test
```

JDK 21이 있으면 `backend`에서 `.\gradlew.bat test`로도 됩니다. 통합 테스트는 Testcontainers로 PostgreSQL을 띄우므로 Docker가 필요합니다.

- 골든 파일 테스트: 세 도구의 로그 구조를 본뜬 가짜 로그로 파서 결과를 고정
- 분류 테스트: 실제 로그에서 찾은 오분류 사례를 문장 단위로 고정
- 통합 테스트: 업로드 → 비동기 분석 → 공개 조회 전체 흐름, 심어 둔 가짜 비밀값이 DB 어디에도 남지 않는지, 재시작 복구, 중복 실행 방지, 실제 톰캣으로 크기 제한(413)

## 디렉터리

```
run-film/
├─ backend/                 Spring Boot (dev.runfilm.*)
├─ frontend/                React 앱 + nginx 설정 템플릿
├─ scripts/make-demo-film.ps1   이 프로젝트의 세션 로그로 데모 필름 만들기
├─ docs/
│  ├─ PLAN.md               기획: MVP 범위, 데이터 모델, 단계별 계획
│  ├─ PIVOT-PLAN.md         방향 전환("AI가 한 일" → "사람의 판단") 계획과 결정
│  ├─ API.md                API와 마스킹 규칙
│  ├─ DEPLOY.md             Cloudflare 배포 순서
│  └─ log-formats.md        Claude Code · Cursor · Codex 로그 형식
├─ docker-compose.yml       로컬 실행
├─ docker-compose.ai.yml    (선택) 내 컴퓨터의 Ollama로 요약
├─ docker-compose.prod.yml  배포 (Cloudflare Tunnel 포함)
├─ .env.example
└─ .env.prod.example
```
