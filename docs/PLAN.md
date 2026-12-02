# Run Film — 프로젝트 계획서

> AI 코딩 에이전트 세션 로그와 git 커밋 기록을 받아, 면접관이 **2분 안에** 훑어볼 수 있는 "메이킹 필름" 타임라인으로 보여 주는 웹앱.

- 작성일: 2026-12-02
- 상태: 1~8단계 구현 완료 후 **방향 전환** (아래 안내)

> **방향 전환 (2026-12-02)**: 처음 계획은 "AI 에이전트가 코드를 짠 과정"(첫 API, 테스트 통과, 리팩터링)을 트레일러처럼 보여 주는 것이었다.
> 이를 **"개발자가 AI를 어떻게 다뤘나"**(무엇을 요청하고, 무엇을 고치게 하고, 무엇을 검증하게 하고, 무엇을 거절했나)로 바꿨다.
> 면접관이 알고 싶은 것은 에이전트가 한 일이 아니라 사람의 판단이기 때문이다. AI 출력은 맥락과 근거로만 쓴다.
> 이 문서는 처음 계획을 기록으로 남겨 둔 것이고, 바뀐 설계와 진행 기록은 [PIVOT-PLAN.md](PIVOT-PLAN.md)에 있다.

---

## 1. 문제와 목표

AI 에이전트로 개발한 프로젝트는 결과물만 봐서는 "이 사람이 무엇을 판단했는지"가 드러나지 않는다. 세션 로그에는 그 과정이 다 남아 있지만 수천 줄짜리 JSONL이라 면접관이 읽을 수 없다.

Run Film은 이 로그를 **핵심 순간(하이라이트) 8~12개**로 압축해서 보여 준다.

| 대상 | 원하는 것 |
|---|---|
| 지원자(작성자) | 로그 파일을 올리면 공유 링크 하나가 나온다. 하이라이트를 고르거나 숨기고 한 줄 설명을 붙일 수 있다. |
| 면접관(열람자) | 링크를 열고 2분 안에 "무엇을, 어떤 순서로, 어떻게 검증하며 만들었는지" 파악한다. 궁금한 순간은 원본 대화·diff까지 들어가 볼 수 있다. |

### 성공 기준
- 실제 프로젝트 하나(Run Film 자신)의 로그로 필름을 만들었을 때, 하이라이트가 사람 손을 거의 안 대도 그럴듯하게 뽑힌다.
- 업로드부터 공유 링크까지 1분 이내(로그 50MB 기준).
- 공개 페이지에서 첫 화면만 봐도 프로젝트 흐름이 보인다.

---

## 2. MVP 범위

### 포함 (MVP)
1. **입력**
   - Claude Code 세션 로그(`~/.claude/projects/<프로젝트>/*.jsonl`) 업로드. 파일 여러 개 가능.
   - git 기록: JGit으로 커밋 목록과 diff를 직접 읽는다. 입력은 두 가지.
     - **bundle 업로드** (기본): `git bundle create repo.bundle --all` 로 만든 파일 하나. 서버는 임시 bare 저장소로 풀어서 읽고 바로 지운다.
     - **로컬 저장소 경로**: 설정(`runfilm.git.allowed-roots`)으로 허용한 디렉터리 아래만 연다. 서버 파일을 마음대로 읽을 수 있으므로 배포 환경에서는 끈다.
     - 원격 URL로 clone하지 않는다 (인증·용량·SSRF 문제).
     - 커밋마다 바뀐 파일, 추가·삭제 줄 수, patch(길이 제한), **새로 생긴/사라진 API 라우트**를 뽑는다.
2. **파싱·정규화**: 두 소스를 시간순 단일 이벤트 스트림으로 합친다.
3. **하이라이트 탐지 (규칙 기반, LLM은 옵션)** ✅ `highlight/`
   - `API_CREATED` — API 라우트가 처음 생긴 순간. 프로젝트의 첫 API는 따로 표시 (커밋의 새 라우트 + 세션의 파일 쓰기)
   - `TEST_RED_TO_GREEN` — 실패하던 테스트 명령이 파일 수정 후 통과 (gradle/maven/pytest/npm/vitest/go/cargo/dotnet)
   - `LARGE_REFACTOR` — 변경 줄 수가 큰 커밋 중 삭제 비율이 높거나, 이름 변경이 많거나, 메시지가 리팩터링인 것
   - `NEW_MODULE` — 이전에 없던 디렉터리에 파일이 여러 개 생긴 커밋
   - `ERROR_RESOLVED` — 실패하던 빌드·실행 명령이 파일 수정 후 같은 명령으로 성공
   - 각 하이라이트: 제목, 한 줄 설명, diff 요약(파일 수, ±줄 수, 상위 파일, 짧은 diff 조각), 근거 이벤트
   - 보류: 의존성 추가, 사용자의 방향 전환 프롬프트 (세션 로그에 거부·중단 정보는 이미 있음)
4. **하이라이트 선정** ✅: 점수 순으로 2분(120초) 예산 안에서 8~12개. 한 종류가 도배하지 않게 1차 선정은 종류별 최대 4개. 시간순으로 배치하고 시작 시점(offset) 부여.
   - LLM 요약은 `HighlightNarrator` 인터페이스만 열어 둠. 구현 빈 등록 + `runfilm.highlight.llm-narration=true`. 선정된 것에만 호출, 제목·설명만 바꿀 수 있고 실패하면 규칙 문구 유지.
5. **작성자 편집**: 하이라이트 고정/숨김, 제목·한 줄 코멘트 수정, 공개/비공개 전환.
6. **열람 페이지**
   - 상단 요약 카드: 기간, 세션 수, 커밋 수, 엔드포인트 수, 테스트 통과 횟수
   - 가로 타임라인 + 하이라이트 카드 (자동 재생 모드: 카드당 약 10초 → 약 2분)
   - 카드 클릭 시 상세: 관련 프롬프트, 에이전트 응답 요약, diff 일부, 테스트 출력 일부
   - 해당 시점의 파일 트리
7. **보안**: 업로드 즉시 비밀값 마스킹(API 키, 토큰, `.env` 내용, 이메일 등). 원본 파일은 파싱 후 삭제 옵션(기본: 삭제).
8. **인증 없이 동작**: 필름 생성 시 발급되는 편집 토큰으로 작성자 권한 확인. 공개 링크는 추측 불가능한 slug.

### 제외 (MVP 이후)
- Cursor 로그 지원 (로컬 SQLite `state.vscdb`에 저장돼 구조가 자주 바뀜 → 2차)
- GitHub 저장소 URL로 직접 가져오기 / GitHub OAuth 로그인
- LLM 기반 요약·하이라이트 제목 생성
- 영상(mp4) 내보내기, 임베드 위젯
- 여러 사용자, 댓글, 조회 통계

> **범위를 이렇게 자른 이유**: 이 프로젝트의 차별점은 "로그 → 의미 있는 순간" 변환 파이프라인이다. 로그인·OAuth·LLM 연동은 흔한 기능이라 시간 대비 포트폴리오 가치가 낮고, 파싱·탐지 품질을 먼저 확보해야 한다.

---

## 3. 기술 스택 추천

### 백엔드: **Spring Boot 4.2 (Java 21)** — 결정

후보는 Spring Boot, NestJS, FastAPI였다.

| 기준 | Spring Boot | NestJS | FastAPI |
|---|---|---|---|
| 작성자의 실무 경력 | 있음 (주력) | 있음 (Express 포함) | 없음 |
| 공개 GitHub에 남은 증거 | **거의 없음** | 많음 | 없음 |
| 지원 공고와의 연결 | Spring 공고 | NestJS 공고 | 해당 없음 |
| 이 프로젝트와의 궁합 | 보통 (Jackson 스트리밍으로 충분) | 좋음 (프론트와 타입 공유) | 좋음 (텍스트 처리, LLM) |

**선택 이유**
1. **GitHub에 비어 있는 증거를 채운다.** Spring Boot 실무 경력은 이력서에만 있고 공개 코드가 없다. NestJS는 이미 GitHub에 충분하다. 이 프로젝트를 Spring으로 만들면 Spring·NestJS 공고 양쪽 모두에 "실무 + 공개 코드" 근거가 생긴다.
2. 이 프로젝트의 작업(스트리밍 파싱, 비동기 작업, CRUD)은 어느 스택으로도 비슷하게 구현된다. 궁합 때문에 잃는 것은 크지 않다.
3. 이 프로젝트에는 면접에서 설명하기 좋은 백엔드 주제가 자연스럽게 들어 있다.
   - 대용량 JSONL **스트리밍 파싱** (메모리에 전부 올리지 않기)
   - **비동기 작업** 처리와 상태 관리 (업로드 → 분석 → 완료)
   - 이벤트 수만 건 **배치 insert** 성능 (JPA saveAll vs JDBC batch 비교)
   - **전략 패턴**으로 구성한 하이라이트 탐지기 (탐지기 추가가 쉬운 구조)
   - 파서 **골든 파일 테스트**, Testcontainers 통합 테스트
4. NestJS가 개발 속도는 더 빠르겠지만, 1번의 이점을 넘지 않는다.

### 전체 스택

| 영역 | 선택 | 이유 |
|---|---|---|
| 언어/프레임워크 | Java 21, Spring Boot 4.2, Gradle (Kotlin DSL) | 위 참고. 가상 스레드로 비동기 작업 단순화 |
| DB | PostgreSQL 16 | 이벤트 원본 payload를 `jsonb`로 저장하고 필요하면 조회까지 가능 |
| 마이그레이션 | Flyway | 스키마 변경 이력을 코드로 관리 |
| 데이터 접근 | Spring Data JPA + 대량 insert는 JdbcTemplate batch | 일반 CRUD는 편하게, 병목 구간만 최적화 |
| 비동기 작업 | `@Async` + DB의 job 테이블 (상태 저장) | MVP에서 Redis/Kafka는 과함. 서버 재시작 시 job 재개 가능 |
| 파일 저장 | 로컬 디스크(개발) → S3 호환 스토리지(배포) | `StorageService` 인터페이스로 분리 |
| API 문서 | springdoc-openapi (Swagger UI) | 면접관이 API를 바로 확인 가능 |
| 테스트 | JUnit 5, AssertJ, Testcontainers(PostgreSQL), MockMvc | 실제 DB로 통합 테스트 |
| 프론트엔드 | React + TypeScript + Vite, TanStack Query, Tailwind CSS | 백엔드 지원자이므로 프론트는 익숙하고 빠른 조합으로 최소한만 |
| 인프라 | Docker Compose (app + postgres), GitHub Actions CI | 로컬과 배포 환경 일치 |
| 배포 | 단일 VM(예: AWS Lightsail / Oracle Cloud 무료 티어) + Nginx | 비용 최소화. 공개 링크는 상시 접속 가능해야 함 |

---

## 4. 데이터 모델

```
film 1 ── * source_file 1 ── * event
  │                              ▲
  ├── * analysis_job              │
  ├── * commit 1 ── * commit_file │
  └── * highlight ── * highlight_event (N:M)
```

### film
| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| slug | varchar(16) unique | 공개 URL용, 무작위 생성 |
| title | varchar(100) | |
| description | text | |
| edit_token_hash | char(64) | 편집 토큰의 SHA-256 해시. 토큰이 256비트 난수라 느린 해시(BCrypt)가 필요 없다. 원문은 생성 시 1회만 반환 |
| visibility | enum(PRIVATE, UNLISTED) | UNLISTED = 링크를 아는 사람만 |
| status | enum(DRAFT, ANALYZING, READY, FAILED) | |
| started_at / ended_at | timestamptz | 첫/마지막 이벤트 시각 (분석 후 채움) |
| stats | jsonb | 세션 수, 커밋 수, 엔드포인트 수 등 요약 캐시 |
| created_at / updated_at | timestamptz | |

### source_file
| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| film_id | FK | |
| kind | enum(CLAUDE_CODE_JSONL, GIT_BUNDLE) | 확장 시 CURSOR 추가 |
| original_name | varchar | |
| size_bytes | bigint | |
| sha256 | char(64) | 같은 파일 중복 업로드 방지 |
| storage_key | varchar nullable | 파싱 후 원본 삭제 시 null |
| parse_status | enum(PENDING, PARSED, FAILED) | |
| parse_error | text | |

### event — 정규화된 단일 타임라인의 한 칸 (구현: `timeline_event` 테이블, `V2__films_and_analysis.sql`)
| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| film_id | FK, index | |
| source_file_id | FK | |
| seq | int | 같은 시각 이벤트의 순서 보장 |
| occurred_at | timestamptz, index | |
| type | enum | USER_PROMPT, ASSISTANT_MESSAGE, TOOL_CALL, TOOL_RESULT, FILE_WRITE, FILE_EDIT, COMMAND_RUN, COMMIT |
| session_id | varchar | 에이전트 세션 구분 |
| summary | varchar(300) | 목록 표시용 한 줄 (마스킹 완료) |
| file_path | varchar nullable | 파일 관련 이벤트일 때 |
| payload | jsonb | 원본에서 필요한 부분만 추린 상세 (마스킹 완료, 길이 제한) |

인덱스: `(film_id, occurred_at, seq)`, `(film_id, type)`

### commit / commit_file
| commit | | commit_file | |
|---|---|---|---|
| id | bigint PK | id | bigint PK |
| film_id | FK | commit_id | FK |
| sha | char(40) | path | varchar |
| author_name | varchar | change_type | enum(ADDED, MODIFIED, DELETED, RENAMED, COPIED) |
| committed_at | timestamptz | old_path | varchar nullable |
| message | text | insertions / deletions | int |
| new_routes / removed_routes | jsonb | binary | boolean |
| | | patch | text nullable (길이 제한) |
| insertions / deletions / files_changed | int | | |

`commit_file`은 특정 시점의 파일 트리를 재구성하는 데 쓴다(커밋을 순서대로 누적 적용).

### highlight
| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| film_id | FK | |
| kind | enum | API_CREATED, TEST_RED_TO_GREEN, LARGE_REFACTOR, NEW_MODULE, ERROR_RESOLVED |
| occurred_at | timestamptz | |
| title | varchar(100) | 자동 생성 (예: `POST /api/films 추가`) |
| author_note | varchar(300) | 작성자 코멘트 |
| score | numeric | 탐지기가 매긴 중요도 |
| detail | jsonb | 종류별 상세 (엔드포인트 메서드·경로, 테스트 개수, 새 디렉터리 목록 등) |
| pinned / hidden | boolean | 작성자 편집 |
| display_order | int nullable | 수동 정렬 시 |

### highlight_event (N:M)
`highlight_id`, `event_id`, `role` (TRIGGER / CONTEXT) — 상세 화면에서 근거 이벤트를 보여 줄 때 사용.

### analysis_job
| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| film_id | FK | |
| status | enum(QUEUED, RUNNING, SUCCEEDED, FAILED) | |
| step | varchar | PARSING / MERGING / DETECTING / SCORING |
| progress | int | 0~100 |
| error | text | |
| started_at / finished_at | timestamptz | |

---

## 5. API 목록

공통: JSON, 에러는 RFC 9457 `ProblemDetail` 형식. 편집 API는 `X-Edit-Token` 헤더 필요.

> **구현됨 (✅)**: 업로드를 세 번의 호출(생성 → 업로드 → 분석 시작)로 나누지 않고 한 번의 multipart 요청으로 받는다.
> 사용자가 할 일이 "파일 올리기" 하나뿐이고, 중간 상태(파일 없는 필름)가 생기지 않는다.
>
> | 메서드 | 경로 | 설명 |
> |---|---|---|
> | POST ✅ | `/api/films` (multipart) | `title`, `description`, `sessionLogs[]`, `repoBundle` 또는 `repoPath` → 필름·작업 생성, 비동기 분석 시작 → `202` + `{filmId, slug, editToken, jobId, statusUrl, shareUrl}` |
> | GET ✅ | `/api/films/{id}/jobs/{jobId}` | 작업 상태 (`X-Edit-Token`). 토큰이 틀리면 404 |
> | GET ✅ | `/api/public/films/{slug}` | 공개 필름: 요약·통계·하이라이트 |

### 작성자용 (편집 토큰 필요) — 원래 계획, 나머지는 이후 단계
| 메서드 | 경로 | 설명 |
|---|---|---|
| POST | `/api/films` | 필름 생성 `{title, description}` → `{id, slug, editToken}` (토큰 원문은 이때만 반환) |
| GET | `/api/films/{id}` | 편집 화면용 상세 (숨긴 하이라이트 포함) |
| PATCH | `/api/films/{id}` | 제목·설명·공개 여부 수정 |
| DELETE | `/api/films/{id}` | 필름과 모든 데이터 삭제 |
| POST | `/api/films/{id}/sources` | 로그 파일 업로드 (multipart, 여러 개). 형식 자동 판별, 업로드 시 마스킹 |
| GET | `/api/films/{id}/sources` | 업로드한 파일 목록과 파싱 상태 |
| DELETE | `/api/films/{id}/sources/{sourceId}` | 파일 제거 (재분석 필요 표시) |
| POST | `/api/films/{id}/analyses` | 분석 시작 → `202 Accepted` + `Location: .../analyses/{jobId}` |
| GET | `/api/films/{id}/analyses/{jobId}` | 진행 상태 조회 (프론트가 폴링) |
| GET | `/api/films/{id}/highlights?includeHidden=true` | 하이라이트 전체 |
| PATCH | `/api/films/{id}/highlights/{hid}` | `{pinned, hidden, title, authorNote, displayOrder}` |

### 열람자용 (공개)
| 메서드 | 경로 | 설명 |
|---|---|---|
| GET | `/api/public/films/{slug}` | 요약 카드 정보 + 통계 |
| GET | `/api/public/films/{slug}/highlights` | 메인 타임라인용 하이라이트 (숨김 제외, 정렬 완료) |
| GET | `/api/public/films/{slug}/highlights/{hid}` | 하이라이트 상세 + 근거 이벤트 |
| GET | `/api/public/films/{slug}/events?type=&from=&to=&cursor=&size=` | 전체 이벤트 (커서 페이지네이션) |
| GET | `/api/public/films/{slug}/tree?at=<ISO시각>` | 해당 시점의 파일 트리 |
| GET | `/api/public/films/{slug}/commits` | 커밋 목록 |

### 운영
| 메서드 | 경로 | 설명 |
|---|---|---|
| GET | `/actuator/health` | 헬스 체크 |
| GET | `/swagger-ui.html` | API 문서 |

---

## 6. 디렉터리 구조

모노레포. 백엔드는 **기능(도메인) 단위 패키지**로 나눈다.

```
run-film/
├─ backend/
│  ├─ build.gradle.kts
│  └─ src/
│     ├─ main/java/dev/runfilm/
│     │  ├─ RunFilmApplication.java
│     │  ├─ film/                 # 필름 CRUD, 편집 토큰 검증
│     │  │  ├─ api/               # Controller, 요청/응답 DTO
│     │  │  ├─ application/       # Service
│     │  │  └─ domain/            # Entity, Repository
│     │  ├─ source/               # 업로드, 형식 판별, 저장소 추상화(StorageService)
│     │  ├─ ingest/               # 파싱 → 정규화 이벤트
│     │  │  ├─ claudecode/        # Claude Code JSONL 스트리밍 파서
│     │  │  ├─ git/               # JGit: 저장소·bundle 열기, 커밋·diff 읽기
│     │  │  │  └─ route/          # Spring·FastAPI 라우트 추출
│     │  │  ├─ masking/           # 비밀값 마스킹 규칙
│     │  │  └─ timeline/          # TimelineEvent, TimelineMerger (세션 + 커밋 병합)
│     │  ├─ analysis/             # analysis_job, 비동기 실행, 진행률
│     │  ├─ highlight/
│     │  │  ├─ detector/          # HighlightDetector 인터페이스 + 종류별 구현
│     │  │  │  ├─ ApiCreatedDetector.java
│     │  │  │  ├─ TestRedToGreenDetector.java
│     │  │  │  ├─ LargeRefactorDetector.java
│     │  │  │  ├─ NewModuleDetector.java
│     │  │  │  └─ ErrorResolvedDetector.java
│     │  │  ├─ selection/         # 2분 예산 안에서 8~12개 선정, 시간순 배치
│     │  │  ├─ narration/         # HighlightNarrator (LLM 요약 확장 지점)
│     │  │  └─ HighlightEngine    # 탐지 → 선정 → (선택) 문구
│     │  ├─ timeline/             # 공개 조회 API, 파일 트리 재구성
│     │  └─ common/               # 예외 처리, 설정, 공통 유틸
│     ├─ main/resources/
│     │  ├─ application.yml
│     │  └─ db/migration/         # Flyway V1__init.sql ...
│     └─ test/
│        ├─ java/dev/runfilm/...  # 단위·통합 테스트
│        └─ resources/fixtures/   # 골든 파일: 샘플 JSONL, git log, 기대 결과 JSON
├─ frontend/
│  ├─ package.json
│  └─ src/
│     ├─ pages/                   # CreatePage, EditPage, FilmPage(공개)
│     ├─ components/              # Timeline, HighlightCard, FileTree, DiffView
│     ├─ api/                     # API 클라이언트, 타입
│     └─ main.tsx
├─ samples/                       # 데모용 마스킹된 로그 (Run Film 자신의 개발 로그)
├─ docs/
│  ├─ PLAN.md                     # 이 문서
│  ├─ log-formats.md              # 입력 포맷 분석 노트
│  └─ adr/                        # 주요 결정 기록 (예: 0001-spring-boot.md)
├─ docker-compose.yml
├─ .github/workflows/ci.yml
└─ README.md
```

---

## 7. 단계별 작업 순서

각 단계는 "완료 조건"을 만족해야 다음으로 넘어간다. 기간은 하루 4~5시간 기준 대략치.

### 0단계 — 입력 포맷 조사 (2~3일)
- 실제 Claude Code JSONL 여러 개를 열어 메시지 타입(user, assistant, tool_use, tool_result 등)과 필드를 정리 → `docs/log-formats.md`
- 테스트 실행 출력(gradle, pytest, jest)의 성공/실패 문자열 수집
- 마스킹이 필요한 패턴 목록 작성
- **완료 조건**: 골든 파일용 샘플 로그 3개 이상 확보, 포맷 문서 작성

### 1단계 — 프로젝트 뼈대 (2일)
- Spring Boot 프로젝트 생성, Docker Compose(PostgreSQL), Flyway `V1__init.sql`
- GitHub Actions에서 빌드 + 테스트 실행
- **완료 조건**: `docker compose up` 후 `/actuator/health` 200, CI 초록불

### 2단계 — 필름 생성·업로드 (3일)
- ✅ `POST /api/films` (multipart 한 번에), 편집 토큰 발급·검증
- ✅ 확장자·내용 앞부분 확인(JSON Lines, git bundle 헤더), sha256 중복 제거, 크기 제한(multipart 1차 + 저장하며 실제 바이트 수 2차 + nginx)
- **완료 조건**: MockMvc 통합 테스트로 생성 → 업로드 → 목록 조회 통과

### 3단계 — 파서와 마스킹 (5~6일) ★ 핵심
- ✅ Claude Code JSONL 스트리밍 파서 → `TimelineEvent` (`ingest/claudecode`, 포맷은 `docs/log-formats.md`)
- ✅ git 리더(JGit, bundle·로컬 경로) → 커밋·파일 변경·라우트 변화 (`ingest/git`)
- ✅ 세션 이벤트 + 커밋 시간순 병합 (`ingest/timeline/TimelineMerger`)
- ✅ `git_commit`, `commit_file`, `timeline_event` 테이블 저장 (JDBC 배치 + `reWriteBatchedInserts`)
- ✅ 마스킹 모듈 (`ingest/masking`): 토큰 형식, 키 이름, .env 전체, 이메일·사용자 이름. 한 곳에서 찾은 값은 전체에서 다시 지움
- ✅ 실제 로그로 확인: 처음 버전에서 `ls -l` 소유자 열, Git Bash 경로, 요약 문장 속 .env 값이 새는 것을 찾아 고침
- **완료 조건**: 골든 파일 테스트 통과, 50MB 로그를 힙 256MB에서 처리, 마스킹 누락 0건(테스트 케이스 기준)

### 4단계 — 비동기 분석 작업 (2일)
- ✅ `analysis_job` 생성 → 전용 스레드 풀(크기·대기열 제한, 가득 차면 503) → 단계별 진행률 갱신
- ✅ 조건부 UPDATE로 작업을 한 번만 가져감(claim), 결과는 한 트랜잭션으로 교체 저장
- ✅ 재시작 시 끝나지 못한 작업(QUEUED/RUNNING) 이어서 실행
- 실패한 작업 재시도 API (원본을 지우므로 재업로드 필요)
- **완료 조건**: 분석 시작 → 폴링으로 SUCCEEDED 확인하는 통합 테스트

### 5단계 — 하이라이트 탐지 (5일) ★ 핵심
- ✅ `HighlightDetector` 인터페이스 + 탐지기 5종, 점수화, 2분 분량 선정, `HighlightNarrator` 확장 지점
- ✅ 실제 세션 로그로 확인: 첫 API(`GET /api/health`)와 테스트 실패 → 통과(컴파일 오류 수정)를 찾음
- `highlight`, `highlight_event` 테이블 저장, 작성자 편집(pin/hide) 반영
- **완료 조건**: 샘플 로그별 "기대 하이라이트" 목록과 비교하는 테스트 통과, 자기 프로젝트 로그로 돌렸을 때 결과가 납득 가능

### 6단계 — 공개 조회 API (3일)
- ✅ slug 공개 링크: 요약, 통계, 하이라이트 목록 (READY면 1분 캐시, 그 외 no-store)
- 하이라이트 상세(근거 이벤트), 이벤트 커서 페이지네이션, 시점별 파일 트리
- 편집 API (pin/hide/코멘트)
- **완료 조건**: 모든 API Swagger 문서화, 통합 테스트 통과

### 7단계 — 프론트엔드 (6~7일)
- ✅ 공개 열람 화면(`/f/{slug}`): 프로젝트 요약, 트레일러 재생(자동 재생·일시정지·장면 이동·키보드), 장면별 테스트 배지와 diff 미리보기, 전체 장면 목록, 분석 중·실패·없음 안내
- ✅ 실제 세션 로그로 만든 필름으로 브라우저에서 확인 (데스크톱, 모바일 375px)
- 생성·업로드 화면 → 분석 진행 화면 → 편집 화면
- 타임라인, 하이라이트 카드, 자동 재생(약 2분), 상세 패널(diff, 테스트 출력), 파일 트리
- **완료 조건**: 처음 보는 사람이 링크를 받고 2분 안에 흐름을 설명할 수 있음 (지인 2~3명에게 테스트)

### 8단계 — 배포와 마무리 (3일)
- ✅ 배포 구성: 서버 한 대 + docker compose + Cloudflare Tunnel (`docker-compose.prod.yml`, `docs/DEPLOY.md`). 서버 포트를 열지 않음
- ✅ 배포 설정(`prod` 프로필): Cloudflare 100MB 본문 상한에 맞춘 업로드 제한, 업로드 토큰(multipart 파싱 전 필터에서 거절), nginx IP별 업로드 속도 제한, 정적 파일 캐시·보안 헤더
- ✅ 로컬에서 배포 구성 확인: 토큰 401/202, 100MB 초과 413, 업로드 속도 제한 429, 공유 링크가 배포 도메인으로 나옴
- ✅ `scripts/make-demo-film.ps1`: 이 프로젝트의 세션 로그로 데모 필름 생성, 공개 필름에 사용자 이름·이메일이 남았는지 검사, README 링크 갱신
- ✅ README: 아키텍처 다이어그램(mermaid), 기술적으로 고민한 점
- 실제 서버에 배포하고 데모 링크 채우기 (작성자가 Cloudflare 계정에서 진행)

### 9단계 — 방향 전환: 사람의 판단 중심 ([PIVOT-PLAN.md](PIVOT-PLAN.md))
- ✅ 파서 공통 인터페이스와 형식 자동 판별, AI 질문에 고른 답·계획 승인·도구 거부 이유, 붙여 넣은 글 분리
- ✅ Cursor 파서(실제 기록 81개로 확인), Codex 파서(공개 형식 기준, 미검증)
- ✅ 사용자 턴 나누기 + 규칙 기반 판단 분류 (실제 로그 2,400여 턴으로 오분류를 고침)
- ✅ 하이라이트·요약 지표 교체, `user_turn` 테이블, 공개 API의 전체 흐름
- ✅ 업로드 화면, 판단 중심 필름 화면
- ✅ 1~8단계의 탐지기 다섯 개(첫 API, 테스트 통과, 리팩터링, 새 모듈, 에러 해결)는 하이라이트에서 빠졌다. 테스트 결과·diff 계산은 근거로 다시 쓴다

### 이후
1. 작성자가 분류를 고치거나 숨기는 편집 API (`highlight.hidden`, `author_note` 컬럼은 있음)
2. LLM 재분류(`LlmTurnClassifier`)와 "처음 요청과 최종 결과의 차이" 한 문장 요약
3. 실제 Codex 로그로 파서 검증
4. GitHub OAuth 로그인 + 내 필름 목록

---

## 8. 리스크와 대응

| 리스크 | 대응 |
|---|---|
| Claude Code 로그 포맷이 버전마다 바뀜 | 파서를 포맷 버전별로 분리, 모르는 필드는 무시하고 경고만 기록, 골든 파일 테스트로 회귀 감지 |
| 로그에 비밀값·개인정보 포함 | 업로드 직후 마스킹, 원본 기본 삭제, 공개 기본값은 UNLISTED, 업로드 화면에 경고 문구 |
| 규칙 기반 하이라이트 품질이 낮음 | 작성자 편집 기능으로 보완, 탐지기별 점수 가중치를 설정값으로 분리해 조정 |
| 로그가 너무 큼 | 스트리밍 파싱, payload 길이 제한, 업로드 크기 상한(예: 200MB) |
| 시간대 불일치 (로그 UTC vs git 로컬 시각) | 모든 시각을 UTC로 정규화, 표시할 때만 열람자 시간대로 변환 |

---

## 9. 면접에서 이야기할 포인트 (기록해 둘 것)

개발하면서 아래 항목은 수치와 함께 `docs/`에 남겨 둔다.
- 스트리밍 파싱 전후 메모리 사용량
- JPA `saveAll` vs JDBC batch insert 처리 시간 비교
- 탐지기 추가가 기존 코드 수정 없이 가능한 구조(전략 패턴)인 이유
- 비동기 작업 중 서버가 재시작되면 어떻게 되는지, 어떻게 처리했는지
- 마스킹 규칙을 어떻게 테스트했는지
