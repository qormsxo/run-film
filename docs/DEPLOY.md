# 배포: 서버 한 대 + Cloudflare Tunnel

```
방문자 ── HTTPS ──▶ Cloudflare ── Tunnel ──▶ cloudflared ──▶ nginx ──/api──▶ Spring Boot ──▶ PostgreSQL
                                       (서버 안, docker-compose.prod.yml)
```

- 서버는 포트를 하나도 열지 않습니다. `cloudflared`가 서버에서 Cloudflare 쪽으로 먼저 연결을 맺고, 요청은 그 연결로 들어옵니다.
- 도메인, HTTPS 인증서, CDN, DDoS 방어는 Cloudflare가 맡습니다.
- 로컬의 `docker-compose.yml`과 구성이 같고, 배포용 설정(`SPRING_PROFILES_ACTIVE=prod`, 업로드 토큰, 100MB 제한)만 다릅니다.

이 구성을 고른 이유는 [README의 "왜 Cloudflare Pages·Workers만으로 배포하지 않았나"](../README.md#8-왜-cloudflare-pagesworkers만으로-배포하지-않았나)에 있습니다.

## 0. 준비물

- Cloudflare 계정과 Cloudflare DNS에 연결된 도메인
- Docker가 돌아가는 리눅스 서버 한 대: 2 vCPU / 4GB 메모리 이상 권장 (JVM, PostgreSQL, 분석 작업)
  - 예: Oracle Cloud Always Free(Ampere ARM), AWS Lightsail, 그 밖의 VPS. 쓰는 이미지(eclipse-temurin, node, nginx, postgres, cloudflared)는 모두 x86과 ARM을 지원합니다.
  - 데모만 잠깐 보여 줄 거라면 내 PC에서 띄워도 됩니다. 단, PC가 켜져 있을 때만 링크가 열립니다.
- 서버에 코드를 올릴 방법. 보통은 GitHub 저장소에서 `git clone` 합니다.

## 1. 서버 준비

```bash
# Docker 설치 (Ubuntu 기준)
curl -fsSL https://get.docker.com | sh
sudo usermod -aG docker $USER   # 다시 로그인하면 sudo 없이 docker 사용

git clone https://github.com/<계정>/run-film.git
cd run-film
```

방화벽은 SSH(22)만 열어 두면 됩니다. 80·443도 열 필요가 없습니다.

## 2. Cloudflare Tunnel 만들기

1. Cloudflare 대시보드 → **Zero Trust** → **Networks** → **Tunnels** → **Create a tunnel**
2. 종류는 **Cloudflared**, 이름은 `run-film`
3. 설치 방법에서 **Docker**를 고르면 `docker run ... --token <긴 문자열>` 명령이 보입니다. `--token` 뒤의 값을 복사합니다. 이 명령은 실행하지 않습니다 (compose가 대신 띄움).
4. **Public Hostname** 추가
   - Subdomain: `runfilm` (원하는 이름), Domain: 내 도메인
   - Service: **HTTP**, URL: **`frontend:80`**

   `frontend`는 compose 안의 nginx 서비스 이름입니다. cloudflared가 같은 네트워크에 있어서 이 이름으로 찾아갑니다.

## 3. 환경 변수

```bash
cp .env.prod.example .env.prod
```

| 변수 | 값 |
|---|---|
| `POSTGRES_PASSWORD` | 긴 무작위 문자열 (`openssl rand -base64 30`) |
| `PUBLIC_BASE_URL` | `https://runfilm.<내 도메인>` (2단계의 호스트 이름, 끝에 `/` 없이) |
| `RUNFILM_UPLOAD_TOKEN` | 긴 무작위 문자열. 이 값을 아는 사람만 필름을 만들 수 있습니다 |
| `CLOUDFLARE_TUNNEL_TOKEN` | 2단계에서 복사한 값 |

`.env.prod`는 `.gitignore`에 있습니다. 커밋하지 마세요. 값이 비어 있으면 compose가 시작하지 않고 어떤 값이 없는지 알려 줍니다.

### AI 요약 (선택)

1. Cloudflare 대시보드의 Workers AI 화면에서 계정 ID를 확인하고 **Workers AI 권한만** 가진 API 토큰을 만듭니다.
2. `.env.prod`에 `RUNFILM_AI_SUMMARY=true`, `CLOUDFLARE_ACCOUNT_ID`, `CLOUDFLARE_AI_TOKEN`을 넣습니다.

무료 요금제의 하루 한도(10,000뉴런, 2026년 11월 기준)를 넘으면 요약 대신 원문이 나옵니다. Workers Paid 요금제에서는 넘은 만큼 요금이 나옵니다.

## 4. 실행

```bash
docker compose -f docker-compose.prod.yml --env-file .env.prod up -d --build
docker compose -f docker-compose.prod.yml --env-file .env.prod ps
docker compose -f docker-compose.prod.yml --env-file .env.prod logs cloudflared | grep -i "registered tunnel connection"
```

`backend`가 `healthy`이고 cloudflared 로그에 `Registered tunnel connection`이 보이면, `https://runfilm.<내 도메인>`에서 서버 상태 화면이 열립니다.

## 5. 데모 필름 만들기 (내 PC에서)

세션 로그는 내 PC의 `~/.claude/projects/`에 있으므로 스크립트는 **내 PC에서** 실행합니다. (다른 필름은 `https://runfilm.<내 도메인>` 업로드 화면에서 파일을 골라 만들어도 됩니다. Cursor·Codex 로그도 받습니다.)

```powershell
.\scripts\make-demo-film.ps1 -Server https://runfilm.<내 도메인> -UploadToken "<RUNFILM_UPLOAD_TOKEN 값>" -UpdateReadme
```

스크립트는 다음을 차례로 합니다.

1. 세션 로그를 모읍니다 (파일당 50MB, 합계 95MB, 20개까지. 넘으면 오래된 것부터 뺌).
2. 프로젝트가 git 저장소면 bundle을 같이 올립니다. git 기록이 있으면 판단마다 "그 뒤에 바뀐 것"에 커밋과 새 API가 근거로 붙습니다.
3. 분석을 기다립니다.
4. 공개 필름에 내 Windows 사용자 이름, git 이메일, git 이름이 남았는지 검사합니다. 남아 있으면 경고하고 README를 바꾸지 않습니다.
5. README의 `<!-- demo-film:start -->` ~ `<!-- demo-film:end -->` 자리에 링크를 넣습니다.

응답(편집 토큰 포함)은 `.runfilm-demo.json`에 저장됩니다. 이 파일도 `.gitignore`에 있습니다.
공유하기 전에 링크를 한 번 직접 열어 보세요. 마스킹은 패턴으로 알아볼 수 있는 값만 가립니다 ([docs/API.md](API.md#민감-정보-마스킹)).

## 6. Cloudflare 설정 확인

- **업로드 크기**: Free·Pro 요금제는 요청 본문이 100MB까지입니다. 배포 설정이 이 안에 맞춰져 있습니다 (세션 로그 파일당 50MB, 합계 95MB, bundle 90MB).
- **캐시**: `/assets/*`는 파일 이름에 내용 해시가 있어 1년 캐시(`immutable`), `index.html`은 `no-cache`, 공개 필름 JSON은 1분 캐시 헤더를 보냅니다. 기본 설정 그대로 두면 됩니다.
- **봇 차단**: Bot Fight Mode를 켜면 스크립트(curl)의 업로드가 403으로 막힐 수 있습니다. 그러면 WAF에서 `/api/films` 경로와 `X-Upload-Token` 헤더가 있는 요청을 건너뛰는 규칙을 추가하세요.
- **추가 속도 제한**(선택): nginx가 IP당 업로드를 분당 6회로 막고 있습니다. 더 앞에서 막고 싶으면 Cloudflare Rate Limiting 규칙을 `/api/films`에 겁니다.

### 검색 노출 (SEO)

- 홈 화면만 검색에 올립니다. 제목, 설명, 공유 미리보기 글, `robots.txt`, `sitemap.xml`, 대표 주소(canonical)가 `PUBLIC_BASE_URL`을 따릅니다.
- 공유 필름(`/f/...`)은 `X-Robots-Tag: noindex`로 검색 결과에서 뺍니다.
- 배포 후 [Google Search Console](https://search.google.com/search-console)과 네이버 서치어드바이저에 도메인을 등록하고 `sitemap.xml`을 제출하면 수집이 빨라집니다.

## 7. 운영

```bash
# 코드 업데이트
git pull
docker compose -f docker-compose.prod.yml --env-file .env.prod up -d --build

# DB 백업 / 복원
docker compose -f docker-compose.prod.yml --env-file .env.prod exec -T db pg_dump -U runfilm runfilm > backup-$(date +%F).sql
docker compose -f docker-compose.prod.yml --env-file .env.prod exec -T db psql -U runfilm runfilm < backup-YYYY-MM-DD.sql

# 로그
docker compose -f docker-compose.prod.yml --env-file .env.prod logs -f backend
```

- `cloudflared` 이미지는 `latest`로 되어 있습니다. 운영에서는 [cloudflared 릴리스](https://github.com/cloudflare/cloudflared/releases) 중 하나로 태그를 고정하는 편이 안전합니다.
- 분석 중에 서버를 다시 시작해도, 켜질 때 끝나지 못한 작업을 이어서 실행합니다.

## 문제 해결

| 증상 | 원인과 해결 |
|---|---|
| 업로드가 `401` | `X-Upload-Token`이 없거나 `.env.prod`의 `RUNFILM_UPLOAD_TOKEN`과 다릅니다 |
| 업로드가 `413` | 100MB를 넘었습니다. 오래된 세션 로그를 빼거나 나눠서 올리세요 |
| 업로드가 `429` | 같은 IP에서 1분에 6번 넘게 올렸습니다. 잠시 후 다시 하세요 |
| 업로드가 `403` (Cloudflare 페이지) | 봇 차단에 걸렸습니다. 6단계의 WAF 규칙을 추가하세요 |
| 사이트가 `502`/`530` | cloudflared가 연결되지 않았거나 backend가 아직 뜨지 않았습니다. 4단계의 `ps`와 `logs`를 확인하세요 |
| 공유 링크 주소가 `localhost` | `PUBLIC_BASE_URL`이 비었거나 틀렸습니다. 고친 뒤 backend를 다시 시작하세요 (이미 만든 필름의 링크는 `/f/{slug}` 부분이 같으므로 도메인만 바꿔 쓰면 됩니다) |
