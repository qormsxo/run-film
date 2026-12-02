# Run Film

AI 코딩 에이전트(Claude Code)의 세션 로그와 git 커밋 기록을 받아, 면접관이 **링크 하나로 2분 안에** 볼 수 있는 "메이킹 필름"을 만드는 웹앱입니다.
결과물만 봐서는 보이지 않는 과정(어떤 API를 언제 만들었는지, 실패한 테스트를 어떻게 고쳤는지, 언제 구조를 바꿨는지)을 로그에서 골라 트레일러처럼 보여 줍니다.

<!-- demo-film:start -->
**데모**: 준비 중입니다. 배포 후 `scripts/make-demo-film.ps1 -UpdateReadme`를 실행하면 이 자리에 링크가 들어갑니다.
<!-- demo-film:end -->

데모 필름은 **Run Film 자신을 만든 개발 세션**으로 만들었습니다. 이 저장소의 코드를 Claude Code로 작성한 로그가 그대로 입력입니다.

![Run Film 필름 화면: 맨 위에 커밋·API·테스트 수 요약, 아래에 재생 조작과 장면(첫 API: GET /api/health)](docs/images/film-page.jpg)

## 한눈에

| | |
|---|---|
| 입력 | Claude Code 세션 로그(`~/.claude/projects/*/*.jsonl`, 서브에이전트 포함) + git bundle |
| 출력 | 공유 링크 `/f/{slug}`: 프로젝트 요약, 하이라이트 8~12개 자동 재생, 장면별 테스트 결과와 diff |
| 하이라이트 | 첫 API·API 추가, 테스트 실패 → 통과, 큰 리팩터링, 새 모듈, 에러 해결 |
| 스택 | Spring Boot 4.2 (Java 21), PostgreSQL 16, JGit, React 19 + TypeScript + Vite, nginx, Docker Compose, Cloudflare Tunnel |
| 테스트 | 백엔드 200개 (단위 + Testcontainers 통합 테스트) |

## 아키텍처

### 배포 구성

서버 한 대에서 docker compose로 전부 돌리고, Cloudflare Tunnel로만 바깥과 연결합니다. 서버는 포트를 하나도 열지 않습니다.

```mermaid
flowchart LR
    viewer["면접관 브라우저"] -->|HTTPS| cf["Cloudflare<br/>DNS · TLS · CDN · 100MB 본문 제한"]
    author["작성자<br/>make-demo-film.ps1"] -->|"HTTPS + X-Upload-Token"| cf
    cf -->|"Tunnel (서버에서 먼저 연결)"| tunnel["cloudflared"]
    subgraph server["서버 한 대 · docker-compose.prod.yml"]
        tunnel --> nginx["nginx<br/>정적 파일 · /api 프록시<br/>업로드 속도 제한"]
        nginx -->|"/api"| backend["Spring Boot<br/>REST API + 분석 워커(스레드 풀)"]
        backend --> db[("PostgreSQL<br/>필름 · 타임라인 · 하이라이트")]
        backend --> uploads[("업로드 원본<br/>분석 끝나면 삭제")]
    end
```

### 분석 파이프라인

업로드 요청은 파일을 저장하고 작업을 만든 뒤 바로 `202`를 돌려줍니다. 분석은 백그라운드 스레드 풀에서 돕니다.

```mermaid
flowchart LR
    logs["세션 로그<br/>.jsonl"] --> parser["스트리밍 파서<br/>(줄 단위)"]
    bundle["git bundle"] --> git["JGit 리더<br/>커밋 · diff · 라우트 변화"]
    parser --> mask["마스킹<br/>① 규칙으로 가림<br/>② 찾은 값을 전체에서 다시 지움"]
    git --> mask
    mask --> merge["시간순 병합"]
    merge --> detect["탐지기 5종<br/>(규칙 기반)"]
    detect --> select["2분 선정<br/>8~12개"]
    select -.->|선택| llm["HighlightNarrator<br/>(LLM 문구, 꺼져 있음)"]
    select --> save[("한 트랜잭션으로<br/>교체 저장")]
```

| 패키지 | 하는 일 |
|---|---|
| `ingest/claudecode` | 세션 로그 JSONL → 정규화 이벤트 (프롬프트, 파일 쓰기·수정, 명령과 종료 코드, 거부·중단) |
| `ingest/git` | JGit으로 bundle·저장소 읽기, 커밋별 파일 변경·줄 수·새 API 라우트 |
| `ingest/masking` | 비밀값·개인 정보 가리기 |
| `ingest/timeline` | 세션 이벤트 + 커밋 시간순 병합 |
| `highlight` | 탐지기, 2분 선정, 프로젝트 요약, LLM 확장 지점 |
| `analysis` | 비동기 작업 실행, 재시작 복구 |
| `film` | 업로드·작업 상태·공개 API, 저장소(JdbcClient) |
| `frontend/src/film` | 트레일러 플레이어 |

## 기술적으로 고민한 점

### 1. 로그는 크고 지저분하다 → 줄 단위 스트리밍, 실제 로그로 검증

Claude Code 로그는 한 줄에 JSON 하나지만, 대부분이 앱 내부 기록이고 한 줄이 수백 KB인 경우도 있습니다.
파일 전체를 메모리에 올리지 않고 줄 단위로 읽으며, 사용자·응답 줄이 아니면 JSON 파싱 없이 건너뜁니다.
테스트용 데이터만 믿지 않고 이 PC의 실제 로그 80개(339MB, 65,000줄)로 돌려 **깨진 줄 0개, 약 16초, 힙 70MB 안팎**을 확인했습니다.
이 과정에서 테스트로는 못 잡은 버그도 찾았습니다. 세션 중에 `cd backend`를 하면 로그의 작업 디렉터리가 바뀌어 파일 경로가 git 경로와 어긋났습니다. 그래서 세션의 첫 디렉터리를 기준으로 삼도록 바꿨습니다.

### 2. 공개 링크로 나가는 데이터다 → 마스킹을 파이프라인 맨 앞에, 두 번 훑기

마스킹은 파싱 바로 다음에 합니다. 그래서 하이라이트 탐지, DB 저장, 앞으로 붙일 LLM은 모두 가린 데이터만 봅니다. 원본 업로드는 분석이 끝나면 성공·실패와 상관없이 지웁니다.

- 1차: 형식이 정해진 토큰(GitHub, Anthropic, OpenAI, AWS 등), `password`·`token` 같은 이름의 값, `.env` 파일은 이름과 상관없이 모든 값, 이메일, 홈 경로의 사용자 이름을 가립니다.
- 2차: 1차에서 찾은 값과 사용자 이름이 **다른 곳에 그대로 나오면** 다시 지웁니다.

2차는 실제 로그로 확인하다가 생겼습니다. `.env` 값이 `exit 0 · DB_PASSWORD=...` 같은 명령 결과 요약 문장 중간에 남았고, 사용자 이름이 `ls -l` 출력의 소유자 열과 Git Bash 경로(`/c/Users/이름`)에 남아 있었습니다.
규칙을 하나씩 덧붙이는 대신 "한 번 찾은 값은 어디서나 지운다"로 이런 종류의 누출을 함께 막았습니다.
반대로 `request.password()` 같은 코드나 `${DB_PASSWORD}` 같은 자리표시자, `max-tokens: 4000` 같은 설정은 남기도록 테스트로 고정했습니다.

### 3. 분석은 오래 걸리고 서버는 재시작된다 → 작업 테이블 + 조건부 UPDATE

- 업로드는 바로 `202`를 주고, 분석은 크기와 대기열이 정해진 전용 스레드 풀에서 돕니다. 대기열이 차면 `503 + Retry-After`를 보냅니다. Redis나 Kafka 없이 DB의 작업 테이블로 상태를 관리합니다.
- 같은 작업이 두 번 실행되지 않도록 `UPDATE ... SET status='RUNNING' WHERE id=? AND status='QUEUED'`가 성공한 쪽만 실행합니다.
- 결과는 "이전 결과 삭제 → 새 결과 저장 → 필름 READY → 작업 SUCCEEDED"를 한 트랜잭션으로 처리합니다. 그래서 반쯤 저장된 필름이 보이지 않고, 같은 작업을 다시 돌려도 안전합니다.
- 서버가 켜지면 QUEUED·RUNNING에 멈춘 작업을 이어서 실행합니다. (서버를 여러 대 띄우면 소유자 확인이 더 필요합니다. 지금은 한 대 구성입니다.)

### 4. "새 API"를 diff 줄로 찾으면 틀린다 → 커밋 전·후 파일 전체를 비교

추가된 줄에서 `@GetMapping`만 찾으면 클래스에 붙은 `@RequestMapping("/api/users")` 경로를 놓칩니다. 그리고 컨트롤러 파일을 옮기기만 해도 "새 API"로 잡힙니다.
그래서 바뀐 파일마다 커밋 전·후 전체 내용에서 라우트를 뽑아 `(메서드, 경로)` 집합으로 비교합니다. 주석·문자열 속 어노테이션, 여러 줄 어노테이션, Kotlin, FastAPI(`APIRouter(prefix=)`)도 다룹니다.

### 5. 시간을 맞추는 문제 → 초 단위 커밋과 밀리초 단위 로그

git 커밋 시각은 초 단위, 세션 로그는 밀리초 단위입니다. 그냥 정렬하면 `10:00:05`에 기록된 커밋이 `10:00:05.300`에 실행된 `git commit` 명령보다 먼저 나옵니다.
그래서 초 단위로 자른 시각으로 먼저 비교하고, 같은 초 안에서는 세션 이벤트를 먼저 놓습니다.

### 6. 하이라이트는 "진짜 순간"이어야 한다

- 테스트 실패 → 통과와 에러 해결은 그 사이에 **실제 파일 수정이 있어야** 인정합니다. 다시 돌리기만 해서 통과한 flaky 테스트와 거부된 수정은 빼고, `ls`·`grep` 같은 조회 명령의 실패도 세지 않습니다.
- 큰 리팩터링은 줄 수만 보지 않습니다. 삭제 비율, 이름 변경 수, 커밋 메시지 중 하나를 함께 봐서 기능 추가 커밋과 구분합니다. 잠금 파일과 빌드 산출물은 줄 수에서 뺍니다.
- 2분 압축: 장면마다 재생 시간(8~12초)이 있고, 점수 순으로 120초 안에 담습니다. 한 종류가 자리를 다 차지하지 않도록 1차 선정은 종류별 4개까지만 뽑습니다. 후보가 적으면 억지로 채우지 않습니다.
- 화면의 숫자는 지어내지 않습니다. 테스트 개수는 테스트 출력의 요약 줄(Gradle, Maven, pytest, Jest, Vitest)에서 읽은 경우만 보여 주고, 못 읽으면 "실행 N회"로 씁니다.
- LLM 요약은 `HighlightNarrator` 인터페이스로만 열어 두었습니다. 선정된 12개 이하에만 호출하고, 제목·설명만 바꿀 수 있으며, 실패하면 규칙 기반 문구를 그대로 씁니다.

### 7. 업로드를 받는 공개 서버 → 여러 겹의 방어

| 단계 | 막는 것 |
|---|---|
| Cloudflare | 본문 100MB 초과 (요금제 상한) |
| nginx | 본문 크기, 방문자 IP(`CF-Connecting-IP`)당 업로드 분당 6회 |
| 업로드 토큰 필터 | 토큰 없는 업로드. multipart를 파싱하기 **전에** 거절해 디스크·CPU를 쓰지 않음 |
| Spring multipart | 파일·요청 크기 |
| 업로드 서비스 | 파일 수, 확장자, 내용 앞부분(JSON Lines인지, git bundle 헤더가 있는지), 저장하면서 실제로 읽은 바이트 수 |
| 공개 API | 편집 토큰(256비트, SHA-256 해시만 저장), 원본 파일 이름, 이벤트 원문은 내보내지 않음 |

### 8. 왜 Cloudflare Pages·Workers만으로 배포하지 않았나

백엔드가 JVM(Spring Boot)과 PostgreSQL이라 Pages·Workers에서는 돌릴 수 없습니다.
Cloudflare Containers는 Docker 이미지를 돌릴 수 있지만, 쉴 때 컨테이너가 잠들고 디스크가 유지되지 않습니다. 오래 걸리는 분석 작업과 업로드 원본을 두기 불편하고, DB는 따로 구해야 합니다.
그래서 **서버 한 대 + docker compose + Cloudflare Tunnel**을 택했습니다. 로컬과 배포 구성이 같고, 도메인·HTTPS·CDN·DDoS 방어는 Cloudflare가 맡습니다.
프론트를 Pages로 나누는 방법도 있지만, 지금 규모에서는 배포할 곳이 둘로 늘어나는 비용이 더 큽니다.

### 9. 기술 스택 선택

실무 경력은 Spring Boot 위주인데 공개 GitHub에는 NestJS 프로젝트가 대부분이라, Spring 쪽 공개 코드를 채우려고 Spring Boot를 택했습니다.
대량 저장은 JPA 대신 `JdbcClient`와 JDBC 배치(`reWriteBatchedInserts`)를 씁니다. 결과가 jsonb와 대량 INSERT 위주라서입니다. 부모 id가 필요한 자식 행(커밋 → 파일, 하이라이트 → 근거 이벤트)은 시퀀스에서 id를 먼저 받아 함께 배치로 넣습니다.

## 실행하기 (로컬)

필요한 것: Docker Desktop

```powershell
docker compose up --build -d
```

- 화면: http://localhost:3000 (서버 상태), 필름은 `http://localhost:3000/f/{slug}`
- 이 프로젝트의 세션 로그로 필름 만들기:

```powershell
.\scripts\make-demo-film.ps1 -Server http://localhost:3000
```

포트가 겹치면 `.env.example`을 `.env`로 복사해 `DB_PORT`(기본 5433), `BACKEND_PORT`(8080), `FRONTEND_PORT`(3000)를 바꿉니다.
컨테이너 없이 개발하려면 `docker compose up -d db` 후 `backend`에서 `.\gradlew.bat bootRun`(JDK 21 필요), `frontend`에서 `npm run dev`(http://localhost:5173)를 실행합니다.

## 배포 (Cloudflare)

[docs/DEPLOY.md](docs/DEPLOY.md)에 순서대로 정리했습니다. 요약:

1. Docker가 되는 리눅스 서버 한 대 (2 vCPU / 4GB 이상 권장)
2. Cloudflare Zero Trust에서 Tunnel을 만들고, 공개 호스트 이름을 `http://frontend:80`으로 연결
3. `.env.prod` 작성 (DB 비밀번호, 도메인, 업로드 토큰, 터널 토큰)
4. `docker compose -f docker-compose.prod.yml --env-file .env.prod up -d --build`
5. `.\scripts\make-demo-film.ps1 -Server https://<도메인> -UploadToken <토큰> -UpdateReadme`로 데모 필름을 만들고 README 링크를 채움

## API

업로드, 작업 상태, 공개 필름 API와 마스킹 규칙은 [docs/API.md](docs/API.md)에 있습니다.

## 테스트

```powershell
docker run --rm -v "${PWD}/backend:/workspace" -v runfilm-gradle-cache:/root/.gradle -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -w /workspace eclipse-temurin:21-jdk sh ./gradlew test
```

JDK 21이 있으면 `backend`에서 `.\gradlew.bat test`로도 됩니다. 통합 테스트는 Testcontainers로 PostgreSQL을 띄우므로 Docker가 필요합니다.

- 골든 파일 테스트: 실제 로그 구조를 본뜬 가짜 세션 로그로 파서 결과를 고정
- 통합 테스트: 업로드 → 비동기 분석 → 공개 조회 전체 흐름, 심어 둔 가짜 비밀값이 DB 어디에도 남지 않는지, 재시작 복구, 중복 실행 방지, 실제 톰캣으로 크기 제한(413)

## 디렉터리

```
run-film/
├─ backend/                 Spring Boot (dev.runfilm.*)
├─ frontend/                React 앱 + nginx 설정 템플릿
├─ scripts/make-demo-film.ps1   이 프로젝트의 세션 로그로 데모 필름 만들기
├─ docs/
│  ├─ PLAN.md               기획: MVP 범위, 데이터 모델, 단계별 계획
│  ├─ API.md                API와 마스킹 규칙
│  ├─ DEPLOY.md             Cloudflare 배포 순서
│  └─ log-formats.md        Claude Code 로그 포맷 분석
├─ docker-compose.yml       로컬 실행
├─ docker-compose.prod.yml  배포 (Cloudflare Tunnel 포함)
├─ .env.example
└─ .env.prod.example
```
