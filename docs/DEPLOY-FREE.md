# 무료 배포: Cloudflare(화면) + Render(백엔드) + Supabase(DB)

```
방문자 ── HTTPS ──▶ Cloudflare Workers ──/api──▶ Render (Spring Boot) ──▶ Supabase (PostgreSQL)
                    (화면 파일과 중계)
```

도메인 없이 `https://run-film.<계정>.workers.dev` 주소로 열립니다. 서버 한 대로 직접 운영하는 방법은 [DEPLOY.md](DEPLOY.md)입니다.

## 영어 화면과 검색

`/en/`이 영어 화면입니다. 영어 화면에서 만든 필름은 AI 요약도 영어로 씁니다. 검색에는 `/`와 `/en/`만 올리고 서로를 `hreflang`으로 알려 줍니다.

## 무료의 한계

| 무엇 | 내용 |
|---|---|
| Render 무료 서버 | 메모리 512MB. 15분 동안 접속이 없으면 잠듭니다. 한국 시간 오전 8시부터 오후 6시까지는 Worker가 14분마다 상태 확인을 보내 깨워 둡니다. 그 밖의 시간에 처음 들어오면 1분 안팎을 기다리며 "잠든 서버를 깨우는 중" 안내가 나옵니다 |
| Supabase 무료 DB | 일주일 동안 사용이 적으면 프로젝트가 일시 정지됩니다. 경고 메일이 오며, 대시보드에서 다시 켭니다 |
| 큰 로그 | 512MB에서 50MB 로그를 분석할 수 있는지는 아직 확인하지 않았습니다 |
| 누구나 업로드 | 토큰 없이 필름을 만들 수 있습니다. Worker가 IP마다 1분에 6번으로 제한하지만, Render 주소로 직접 보내는 요청은 막지 못합니다. 막으려면 Render에 `RUNFILM_UPLOAD_TOKEN`을 설정합니다 |

## 1. Supabase

1. 기존 프로젝트를 같이 써도 됩니다. 새로 만든다면 [supabase.com](https://supabase.com/dashboard)에서 **Southeast Asia (Singapore)** 지역(Render와 같은 지역)을 고릅니다.
2. **SQL Editor**에서 Run Film 전용 계정과 공간을 만듭니다. 비밀번호는 긴 것으로 직접 정해 보관합니다. 다른 앱이 쓰는 `postgres` 비밀번호는 건드리지 않습니다.

```sql
create role runfilm_app login;
grant runfilm_app to postgres;
create schema runfilm authorization runfilm_app;
alter role runfilm_app password '여기에-긴-비밀번호';
```

3. 위쪽 **Connect** → **Session pooler**의 접속 주소를 확인합니다. 직접 연결(Direct connection)은 IPv6라서 Render에서 접속되지 않습니다. Render에는 세 값으로 나눠 넣습니다.

| Render 환경 변수 | 값 |
|---|---|
| `DB_URL` | `jdbc:postgresql://<pooler 주소>:5432/postgres?sslmode=require&reWriteBatchedInserts=true` |
| `DB_USERNAME` | `runfilm_app.<프로젝트ID>` |
| `DB_PASSWORD` | 정한 비밀번호 |

테이블은 서버가 처음 켜질 때 `runfilm` 스키마에 만듭니다. `public` 스키마는 Supabase Data API로 바깥에 열릴 수 있어 쓰지 않습니다. Supabase 설정에서 `runfilm`을 노출 스키마(Exposed schemas)에 추가하지 마세요.

## 2. Render

1. 코드를 GitHub에 푸시합니다.
2. [Render](https://dashboard.render.com)에서 **New** → **Blueprint** → 이 저장소를 고릅니다. [`render.yaml`](../render.yaml)을 읽어 `run-film-api` 서비스를 만듭니다.
3. 물어보는 값을 넣습니다.
   - `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`: 1단계의 값
   - `PUBLIC_BASE_URL`: 아직 모르면 `https://run-film.example.workers.dev`를 넣고 4단계에서 고칩니다
   - `CLOUDFLARE_ACCOUNT_ID`, `CLOUDFLARE_AI_TOKEN`: Workers AI 권한만 가진 토큰
4. 배포가 끝나면 `https://<서비스 주소>.onrender.com/actuator/health`가 `UP`인지 확인합니다.

## 3. Cloudflare Workers

1. [`frontend/wrangler.jsonc`](../frontend/wrangler.jsonc)의 `BACKEND_URL`을 2단계의 Render 주소로 바꿉니다.
2. `frontend` 폴더에서 실행합니다. 첫 명령은 브라우저에서 Cloudflare 로그인을 엽니다.

```powershell
npx wrangler login
```

```powershell
npm run build; if ($?) { npx wrangler deploy }
```

출력에 나오는 `https://run-film.<계정>.workers.dev`가 사이트 주소입니다.

## 4. 마무리

1. Render의 `PUBLIC_BASE_URL`을 3단계의 주소로 바꿉니다 (끝에 `/` 없이). 저장하면 다시 배포됩니다.
2. 사이트를 열어 작은 로그로 필름을 하나 만들고, 공유 링크가 열리는지 확인합니다.

## 문제 해결

| 증상 | 원인과 해결 |
|---|---|
| 화면은 뜨는데 `502` | `BACKEND_URL`이 틀렸거나 Render 배포가 실패했습니다 |
| Render 로그에 DB 접속 실패 | 직접 연결 주소를 넣었는지, 사용자 이름에 `.<프로젝트ID>`가 붙었는지, Supabase가 일시 정지됐는지 확인합니다 |
| 분석 중 서버가 다시 시작됨 | 메모리가 모자랍니다. 로그를 줄여 올리세요 |
| 업로드가 `401` | Render에 `RUNFILM_UPLOAD_TOKEN`이 설정돼 있습니다. 누구나 올리게 하려면 지웁니다 |
| 업로드가 `429` | 같은 IP에서 1분에 6번을 넘겼습니다 |
