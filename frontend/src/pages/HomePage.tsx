import { useEffect, useId, useRef, useState } from 'react'
import { fetchHealth, type HealthResponse } from '../api/health'
import {
  fetchJob,
  fetchUploadOptions,
  uploadFilm,
  UploadError,
  type CreatedFilm,
  type JobStatus,
  type UploadOptions,
} from '../api/upload'
import { count, filmPath, lang, localizedShareUrl, otherLanguagePath, t } from '../i18n'
import './upload.css'

type Tool = 'claude' | 'cursor' | 'codex'

type Phase =
  | { kind: 'idle' }
  | { kind: 'uploading'; ratio: number }
  | { kind: 'analyzing'; created: CreatedFilm; job: JobStatus | null }
  | { kind: 'done'; created: CreatedFilm }
  | { kind: 'failed'; message: string; created?: CreatedFilm }

const MB = 1024 * 1024
const POLL_MS = 1500
/** 이만큼 지나도 서버가 답하지 않으면 잠든 서버를 깨우는 중이라고 알린다 (무료 호스팅) */
const WAKE_NOTICE_MS = 4000
const OPTIONS_RETRY_MS = 5000
const TITLE_MAX = 100
const DESCRIPTION_MAX = 1000

/** 서버 설정을 못 읽었을 때 쓰는 기본값 (서버 기본 설정과 같다) */
const FALLBACK_OPTIONS: UploadOptions = {
  tokenRequired: false,
  maxSessionFiles: 20,
  maxSessionLogMb: 50,
  maxTotalMb: 250,
  maxBundleMb: 200,
  formats: ['CLAUDE_CODE', 'CURSOR', 'CODEX'],
}

const STEP_LABELS: Record<string, string> = {
  QUEUED: t('차례를 기다리는 중', 'Waiting in line'),
  PARSING_SESSIONS: t('세션 로그 읽는 중', 'Reading session logs'),
  READING_GIT: t('git 기록 읽는 중', 'Reading git history'),
  MASKING: t('민감 정보 가리는 중', 'Masking secrets'),
  MERGING: t('시간순으로 합치는 중', 'Merging by time'),
  DETECTING_HIGHLIGHTS: t('판단 분류하는 중 (AI 요약이 가장 오래 걸립니다)', 'Sorting judgments (AI summary takes the longest)'),
  SAVING: t('저장하는 중', 'Saving'),
  DONE: t('완료', 'Done'),
}

export function HomePage() {
  const [options, setOptions] = useState<UploadOptions>(FALLBACK_OPTIONS)
  const [tool, setTool] = useState<Tool>('claude')
  const [logs, setLogs] = useState<File[]>([])
  const [bundle, setBundle] = useState<File | null>(null)
  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [token, setToken] = useState('')
  const [aiSummary, setAiSummary] = useState(false)
  const [phase, setPhase] = useState<Phase>({ kind: 'idle' })
  const [touched, setTouched] = useState(false)
  const [serverReady, setServerReady] = useState(false)
  const waking = useSlow(!serverReady, WAKE_NOTICE_MS)

  useEffect(() => {
    document.title = t('Run Film · AI와 일한 기록을 2분 필름으로', 'Run Film · Your work with AI as a 2-minute film')
    const controller = new AbortController()
    let timer: number | undefined
    const load = () => {
      fetchUploadOptions(controller.signal)
        .then((loaded) => {
          setOptions(loaded)
          setServerReady(true)
        })
        .catch(() => {
          // 그동안은 기본값을 쓴다. 서버가 깨어나면 토큰 칸과 AI 요약 칸이 나타나야 하므로 다시 묻는다
          if (!controller.signal.aborted) timer = window.setTimeout(load, OPTIONS_RETRY_MS)
        })
    }
    load()
    return () => {
      controller.abort()
      window.clearTimeout(timer)
    }
  }, [])

  // 분석 진행 상황을 따라간다
  const analyzingFilm = phase.kind === 'analyzing' ? phase.created : null
  useEffect(() => {
    if (!analyzingFilm) return
    const controller = new AbortController()
    let timer: number | undefined
    const poll = () => {
      fetchJob(analyzingFilm, controller.signal)
        .then((job) => {
          if (job.status === 'SUCCEEDED') setPhase({ kind: 'done', created: analyzingFilm })
          else if (job.status === 'FAILED')
            setPhase({ kind: 'failed', message: (lang === 'ko' && job.error) || t('분석에 실패했습니다.', 'The analysis failed.'), created: analyzingFilm })
          else {
            setPhase({ kind: 'analyzing', created: analyzingFilm, job })
            timer = window.setTimeout(poll, POLL_MS)
          }
        })
        .catch(() => {
          if (!controller.signal.aborted) timer = window.setTimeout(poll, POLL_MS * 2)
        })
    }
    timer = window.setTimeout(poll, POLL_MS)
    return () => {
      controller.abort()
      window.clearTimeout(timer)
    }
  }, [analyzingFilm])

  const problems = validate(logs, bundle, title, token, options)
  const busy = phase.kind === 'uploading' || phase.kind === 'analyzing'

  const submit = async (e: React.FormEvent) => {
    e.preventDefault()
    setTouched(true)
    if (Object.keys(problems).length > 0 || busy) return
    setPhase({ kind: 'uploading', ratio: 0 })
    try {
      const created = await uploadFilm(
        { title: title.trim(), description: description.trim(), sessionLogs: logs, repoBundle: bundle, uploadToken: token.trim(), aiSummary },
        (ratio) => setPhase({ kind: 'uploading', ratio }),
      )
      setPhase({ kind: 'analyzing', created, job: null })
    } catch (err) {
      setPhase({ kind: 'failed', message: err instanceof UploadError ? err.message : t('업로드에 실패했습니다.', 'Upload failed.') })
    }
  }

  const reset = () => {
    setLogs([])
    setBundle(null)
    setTitle('')
    setDescription('')
    setAiSummary(false)
    setTouched(false)
    setPhase({ kind: 'idle' })
  }

  const totalBytes = logs.reduce((sum, f) => sum + f.size, 0) + (bundle?.size ?? 0)

  return (
    <div className="home">
      <a className="skip-link" href="#make">
        {t('필름 만들기로 건너뛰기', 'Skip to making a film')}
      </a>
      <header className="top">
        <div className="wrap top-row">
          <p className="brand">
            Run Film
          </p>
          <nav aria-label={t('이 화면 안에서 이동', 'On this page')}>
            <a href="#contents">{t('필름에 담기는 것', 'What is in a film')}</a>
            <a href="#make">{t('만들기', 'Make')}</a>
            <a href={otherLanguagePath()} lang={t('en', 'ko')}>
              {t('English', '한국어')}
            </a>
          </nav>
        </div>
      </header>

      <main>
        <section className="wrap intro" aria-labelledby="hero-title">
          <h1 id="hero-title">{t('AI와 어떻게 일했는지, 2분 안에 보여 주세요', 'Show how you work with AI, in 2 minutes')}</h1>
          <p className="intro-lead">
            {t(
              'AI 코딩 세션 로그를 올리면 무엇을 요청했고, 무엇을 고치게 했고, 어디서 방향을 바꿨는지 골라 링크 하나로 만듭니다.',
              'Upload your AI coding session logs. We pick out what you asked for, what you made the AI fix and where you changed direction, and give you one link.',
            )}
          </p>
          <ExampleFilm />
        </section>

        <section className="make" id="make" aria-labelledby="make-title">
          <div className="wrap">
            <h2 id="make-title">{t('필름 만들기', 'Make a film')}</h2>
            {phase.kind === 'done' ? (
              <Done created={phase.created} onReset={reset} />
            ) : (
              <form className="upload-form" onSubmit={submit} noValidate>
                <div className="fields">
          <fieldset className="field" disabled={busy}>
            <legend>{t('1. 어떤 도구의 로그인가요?', '1. Which tool made the logs?')}</legend>
            <div className="tool-tabs" role="radiogroup" aria-label={t('AI 코딩 도구', 'AI coding tool')}>
              {(
                [
                  ['claude', 'Claude Code'],
                  ['cursor', 'Cursor'],
                  ['codex', 'Codex'],
                ] as const
              ).map(([value, label]) => (
                <label key={value} className="tool-tab">
                  <input
                    type="radio"
                    name="tool"
                    value={value}
                    checked={tool === value}
                    onChange={() => setTool(value)}
                  />
                  <span>{label}</span>
                </label>
              ))}
            </div>
            <ToolGuide tool={tool} />
            <p className="hint">{t('파일 내용으로 형식을 알아보므로 여러 도구의 로그를 섞어 올려도 됩니다.', 'The format is detected from the content, so you can mix logs from several tools.')}</p>
          </fieldset>

          <fieldset className="field" disabled={busy}>
            <legend>{t('2. 세션 로그 파일 (.jsonl)', '2. Session log files (.jsonl)')}</legend>
            <FilePicker
              accept=".jsonl"
              multiple
              files={logs}
              onChange={setLogs}
              label={t('세션 로그 고르기', 'Choose session logs')}
              dropLabel={t('또는 .jsonl 파일을 여기로 끌어다 놓으세요', 'or drop .jsonl files here')}
            />
            <p className="hint">
              {t(
                `최대 ${options.maxSessionFiles}개, 파일 하나 ${options.maxSessionLogMb}MB, 합계 ${options.maxTotalMb}MB.`,
                `Up to ${options.maxSessionFiles} files, ${options.maxSessionLogMb}MB each, ${options.maxTotalMb}MB in total.`,
              )}
            </p>
            {touched && problems.logs && <p className="field-error" role="alert">{problems.logs}</p>}
          </fieldset>

          <fieldset className="field" disabled={busy}>
            <legend>
              {t('3. git 기록', '3. Git history')} <span className="optional">{t('선택', 'optional')}</span>
            </legend>
            <p className="field-help">
              {t(
                '커밋과 새로 생긴 API가 “바뀐 것”의 근거로 붙습니다. 프로젝트 폴더에서 이 명령으로 만듭니다.',
                'Commits and new APIs are attached as evidence of what changed. Create the file with this command in your project folder.',
              )}
            </p>
            <CopyLine text="git bundle create repo.bundle --all" />
            <FilePicker
              accept=".bundle"
              files={bundle ? [bundle] : []}
              onChange={(files) => setBundle(files[0] ?? null)}
              label={t('repo.bundle 고르기', 'Choose repo.bundle')}
            />
            {touched && problems.bundle && <p className="field-error" role="alert">{problems.bundle}</p>}
          </fieldset>

          <fieldset className="field" disabled={busy}>
            <legend>{t('4. 필름 정보', '4. About the film')}</legend>
            <TextField label={t('제목', 'Title')} value={title} onChange={setTitle} max={TITLE_MAX} required
              error={touched ? problems.title : undefined} placeholder={t('예: 주문 API 리팩터링', 'e.g. Refactoring the order API')} />
            <TextField label={t('설명', 'Description')} value={description} onChange={setDescription} max={DESCRIPTION_MAX} multiline
              placeholder={t('면접관이 먼저 읽을 한두 문장 (선택)', 'A sentence or two the interviewer reads first (optional)')} />
            {options.tokenRequired && (
              <TextField label={t('업로드 토큰', 'Upload token')} value={token} onChange={setToken} secret required
                error={touched ? problems.token : undefined}
                help={t('이 서버는 토큰을 아는 사람만 필름을 만들 수 있습니다.', 'Only people with the token can make films on this server.')} />
            )}
          </fieldset>

          {options.aiProvider && (
            <fieldset className="field" disabled={busy}>
              <legend>
                {t('5. AI 요약', '5. AI summary')} <span className="optional">{t('선택', 'optional')}</span>
              </legend>
              <label className="check">
                <input type="checkbox" checked={aiSummary} onChange={(e) => setAiSummary(e.target.checked)} />
                <span>{t('AI로 대화를 단계별로 요약하기', 'Summarize the conversation into stages with AI')}</span>
              </label>
              <p className="hint">
                {options.aiProvider === 'cloudflare'
                  ? t(
                      '켜면 필름에 뽑힌 대화를 Cloudflare AI로 보냅니다. 비밀번호 같은 값은 먼저 가리지만 다 가리지 못할 수 있습니다.',
                      'When on, the selected messages are sent to Cloudflare AI. Passwords and similar values are masked first, but some may slip through.',
                    )
                  : t(
                      '켜면 이 서버 안에서 도는 AI가 요약합니다. 대화를 다른 회사로 보내지 않습니다.',
                      'When on, an AI running on this server writes the summary. Nothing is sent to another company.',
                    )}{' '}
                {t(
                  '프로젝트와 상관없는 말은 빼고 중요한 판단만 남기며, 대화 원문은 보여 주지 않습니다. 켜지 않거나 AI가 실패하면 대화 원문이 나옵니다.',
                  'Unrelated chatter is dropped, only key judgments remain and the raw conversation is hidden. If it is off, or the AI fails, the raw conversation is shown.',
                )}
              </p>
            </fieldset>
          )}

                </div>

                <aside className="order" aria-label={t('올릴 내용', 'Your upload')}>
                  <h3>{t('올릴 내용', 'Your upload')}</h3>
                  <dl>
                    <div>
                      <dt>{t('세션 로그', 'Session logs')}</dt>
                      <dd>{logs.length > 0 ? t(`${logs.length}개`, count(logs.length, 'file')) : t('아직 없음', 'None yet')}</dd>
                    </div>
                    <div>
                      <dt>{t('git 기록', 'Git history')}</dt>
                      <dd>{bundle ? t('있음', 'Added') : t('없음', 'None')}</dd>
                    </div>
                    <div>
                      <dt>{t('합계 크기', 'Total size')}</dt>
                      <dd>{totalBytes > 0 ? formatSize(totalBytes) : '0KB'}</dd>
                    </div>
                    {options.aiProvider && (
                      <div>
                        <dt>{t('AI 요약', 'AI summary')}</dt>
                        <dd>{aiSummary ? t('켬 (원문 비공개)', 'On (raw text hidden)') : t('끔 (원문 공개)', 'Off (raw text shown)')}</dd>
                      </div>
                    )}
                  </dl>
                  {waking && (
                    <p className="order-wake" role="status">
                      {t('잠든 서버를 깨우는 중입니다. 1분 넘게 걸릴 수 있습니다.', 'Waking the sleeping server. This can take over a minute.')}
                    </p>
                  )}
                  <button type="submit" className="submit" disabled={busy}>
                    {phase.kind === 'uploading'
                      ? t('올리는 중…', 'Uploading…')
                      : phase.kind === 'analyzing'
                        ? t('분석하는 중…', 'Analyzing…')
                        : t('필름 만들기', 'Make film')}
                  </button>
                  <Progress phase={phase} />
                  {touched && Object.keys(problems).length > 0 && (
                    <p className="order-error" role="alert">
                      {Object.values(problems)[0]}
                    </p>
                  )}
                  {phase.kind === 'failed' && (
                    <p className="order-error" role="alert">
                      {phase.message}
                    </p>
                  )}
                  <p className="order-note">
                    {t(
                      'API 키와 비밀번호처럼 형식으로 알아볼 수 있는 값은 가립니다. 올린 원본 파일은 분석이 끝나면 지웁니다. 만든 링크를 아는 사람은 누구나 볼 수 있습니다.',
                      'API keys, passwords and other recognizable values are masked. Uploaded files are deleted after analysis. Anyone with the link can view the film.',
                    )}
                  </p>
                </aside>
              </form>
            )}
          </div>
        </section>

        <section className="wrap contents" id="contents" aria-labelledby="contents-title">
          <h2 id="contents-title">{t('필름에 담기는 것', 'What is in a film')}</h2>
          <dl>
            <div>
              <dt>{t('단계별 흐름', 'Story in stages')}</dt>
              <dd>
                {t(
                  'AI 요약을 켜면 프로젝트와 상관없는 말을 빼고, 대화 전체를 몇 단계로 나눠 중요한 판단만 남깁니다. 이때 대화 원문은 공개하지 않습니다.',
                  'With AI summary on, unrelated chatter is dropped, the conversation is split into stages and only key judgments remain. The raw conversation is not published.',
                )}
              </dd>
            </div>
            <div>
              <dt>{t('판단의 종류', 'Kinds of judgment')}</dt>
              <dd>
                {t(
                  '요청, 수정 요청, 검증 요청, 거절과 결정, 방향 전환으로 나눠 몇 번씩이었는지 셉니다.',
                  'Requests, corrections, verification, rejections and decisions, and changes of direction, each counted.',
                )}
              </dd>
            </div>
            <div>
              <dt>{t('바뀐 결과', 'What changed')}</dt>
              <dd>
                {t('판단 뒤에 바뀐 파일, 테스트 결과, 커밋을 로그와 git 기록에서 가져와 붙입니다.', 'Changed files, test results and commits after each judgment, taken from the logs and git history.')}
              </dd>
            </div>
          </dl>
        </section>
      </main>

      <footer className="wrap bottom">
        <p className="brand">
          Run Film
        </p>
        <ServerStatus />
      </footer>
    </div>
  )
}

/** 올리면 무엇이 남는지 보여 주는 예시. 필름의 판단 하나를 기록 세 줄로 적었다. */
function ExampleFilm() {
  const rows = [
    { time: '14:02', who: 'AI', text: t('조회가 느리니 캐시를 넣자고 제안함', 'Suggested adding a cache because reads were slow') },
    {
      time: '14:03',
      who: t('개발자', 'Developer'),
      text: t('캐시를 넣기 전에 N+1 쿼리부터 고치라고 함', 'Told it to fix the N+1 query before adding any cache'),
      decision: true,
    },
    { time: '14:21', who: t('결과', 'Result'), text: t('파일 3개 수정, 테스트 실패에서 통과로', '3 files edited, tests went from failing to passing') },
  ]
  return (
    <figure className="record">
      <figcaption>{t('예시 · 성능 개선 단계의 판단 하나', 'Example · one judgment from a performance stage')}</figcaption>
      <ol>
        {rows.map((row) => (
          <li key={row.time} className={row.decision ? 'record-decision' : undefined}>
            <time>{row.time}</time>
            <span className="record-who">{row.who}</span>
            <span className="record-text">{row.text}</span>
          </li>
        ))}
      </ol>
    </figure>
  )
}

function validate(logs: File[], bundle: File | null, title: string, token: string, o: UploadOptions) {
  const problems: Partial<Record<'logs' | 'bundle' | 'title' | 'token', string>> = {}
  if (logs.length === 0) problems.logs = t('세션 로그를 하나 이상 고르세요.', 'Choose at least one session log.')
  else if (logs.length > o.maxSessionFiles) problems.logs = t(`세션 로그는 ${o.maxSessionFiles}개까지 올릴 수 있습니다.`, `You can upload up to ${o.maxSessionFiles} session logs.`)
  else {
    const wrong = logs.find((f) => !f.name.toLowerCase().endsWith('.jsonl'))
    const big = logs.find((f) => f.size > o.maxSessionLogMb * MB)
    const total = logs.reduce((sum, f) => sum + f.size, 0) + (bundle?.size ?? 0)
    if (wrong) problems.logs = t(`${wrong.name}: .jsonl 파일이 아닙니다.`, `${wrong.name}: not a .jsonl file.`)
    else if (big) problems.logs = t(`${big.name}: 파일 하나는 ${o.maxSessionLogMb}MB까지입니다.`, `${big.name}: each file can be up to ${o.maxSessionLogMb}MB.`)
    else if (total > o.maxTotalMb * MB) problems.logs = t(`합계가 ${o.maxTotalMb}MB를 넘습니다. 오래된 로그를 빼 주세요.`, `The total is over ${o.maxTotalMb}MB. Remove older logs.`)
  }
  if (bundle && bundle.size > o.maxBundleMb * MB) problems.bundle = t(`git bundle은 ${o.maxBundleMb}MB까지입니다.`, `A git bundle can be up to ${o.maxBundleMb}MB.`)
  if (!title.trim()) problems.title = t('제목을 적어 주세요.', 'Enter a title.')
  if (o.tokenRequired && !token.trim()) problems.token = t('업로드 토큰을 적어 주세요.', 'Enter the upload token.')
  return problems
}

const GUIDES: Record<Tool, { paths: [string, string][]; steps: React.ReactNode[]; note?: string }> = {
  claude: {
    paths: [
      ['Windows', '%USERPROFILE%\\.claude\\projects\\'],
      ['macOS · Linux', '~/.claude/projects/'],
    ],
    steps: [
      t(
        <>
          프로젝트 폴더 경로에서 영문·숫자가 아닌 글자를 <code>-</code>로 바꾼 이름의 폴더를 엽니다. 예:{' '}
          <code>C:\work\shop</code> → <code>C--work-shop</code>
        </>,
        <>
          Open the folder named after your project path with every non-alphanumeric character replaced by <code>-</code>.
          Example: <code>C:\work\shop</code> → <code>C--work-shop</code>
        </>,
      ),
      t(
        '그 안의 .jsonl 파일 하나가 대화 하나입니다. 하위 폴더(서브에이전트) 파일도 함께 올려도 됩니다.',
        'Each .jsonl file is one conversation. You can also upload files from subfolders (subagents).',
      ),
    ],
    note: t('AI 질문에 고른 답, 계획 승인·반려, 도구 실행 거부까지 읽습니다.', 'Also reads your answers to AI questions, plan approvals or rejections and blocked tool runs.'),
  },
  cursor: {
    paths: [
      ['Windows', '%USERPROFILE%\\.cursor\\projects\\'],
      ['macOS · Linux', '~/.cursor/projects/'],
    ],
    steps: [
      t('프로젝트 이름의 폴더 안 agent-transcripts 폴더를 엽니다.', 'Open the agent-transcripts folder inside your project folder.'),
      t('대화마다 폴더가 하나 있고, 그 안의 .jsonl 파일을 올립니다.', 'There is one folder per conversation; upload the .jsonl file inside.'),
    ],
    note: t(
      'Cursor 기록에는 시각이 사용자 메시지에만 분 단위로 남고, 명령 실행 결과와 AI 질문에 고른 답이 없습니다. 그래서 테스트 결과 같은 근거가 적게 나옵니다.',
      'Cursor logs keep times only on user messages, to the minute, and omit command output and your answers to AI questions, so there is less evidence such as test results.',
    ),
  },
  codex: {
    paths: [
      ['Windows', '%USERPROFILE%\\.codex\\sessions\\'],
      ['macOS · Linux', '~/.codex/sessions/'],
    ],
    steps: [t('연/월/일 폴더 아래 rollout-로 시작하는 .jsonl 파일이 대화 하나입니다.', 'Under the year/month/day folders, each .jsonl file starting with rollout- is one conversation.')],
    note: t(
      '공개된 형식을 기준으로 만들었고 실제 Codex 로그로는 아직 확인하지 못했습니다. 필름이 비어 있으면 형식이 달라진 것일 수 있습니다.',
      'Built from the published format and not yet checked against real Codex logs. An empty film may mean the format differs.',
    ),
  },
}

function ToolGuide({ tool }: { tool: Tool }) {
  const guide = GUIDES[tool]
  return (
    <div className="guide">
      <p className="guide-title">{t('로그가 있는 곳', 'Where the logs are')}</p>
      <dl className="guide-paths">
        {guide.paths.map(([os, path]) => (
          <div key={os}>
            <dt>{os}</dt>
            <dd>
              <CopyLine text={path} />
            </dd>
          </div>
        ))}
      </dl>
      <ol className="guide-steps">
        {guide.steps.map((step, i) => (
          <li key={i}>{step}</li>
        ))}
      </ol>
      {guide.note && <p className="guide-note">{guide.note}</p>}
    </div>
  )
}

function CopyLine({ text }: { text: string }) {
  const [copied, setCopied] = useState(false)
  const copy = () => {
    navigator.clipboard
      .writeText(text)
      .then(() => {
        setCopied(true)
        window.setTimeout(() => setCopied(false), 1500)
      })
      .catch(() => {
        // 클립보드 권한이 없으면 사용자가 직접 선택해서 복사한다
      })
  }
  return (
    <span className="copy-line">
      <code>{text}</code>
      <button type="button" className="copy-button" onClick={copy}>
        {copied ? t('복사됨', 'Copied') : t('복사', 'Copy')}
      </button>
    </span>
  )
}

type FilePickerProps = {
  accept: string
  multiple?: boolean
  files: File[]
  onChange: (files: File[]) => void
  label: string
  dropLabel?: string
}

function FilePicker({ accept, multiple, files, onChange, label, dropLabel }: FilePickerProps) {
  const inputRef = useRef<HTMLInputElement>(null)
  const [dragging, setDragging] = useState(false)
  const id = useId()

  const add = (picked: FileList | null) => {
    if (!picked || picked.length === 0) return
    const list = Array.from(picked)
    if (!multiple) {
      onChange(list.slice(0, 1))
      return
    }
    // 같은 이름·크기의 파일은 한 번만
    const seen = new Set(files.map((f) => `${f.name}:${f.size}`))
    onChange([...files, ...list.filter((f) => !seen.has(`${f.name}:${f.size}`))])
  }

  return (
    <div
      className={`picker${dragging ? ' picker--dragging' : ''}`}
      onDragOver={(e) => {
        e.preventDefault()
        setDragging(true)
      }}
      onDragLeave={() => setDragging(false)}
      onDrop={(e) => {
        e.preventDefault()
        setDragging(false)
        add(e.dataTransfer.files)
      }}
    >
      <input
        ref={inputRef}
        id={id}
        className="picker-input"
        type="file"
        accept={accept}
        multiple={multiple}
        onChange={(e) => {
          add(e.target.files)
          e.target.value = '' // 같은 파일을 지웠다가 다시 고를 수 있게
        }}
      />
      <label htmlFor={id} className="picker-button">
        {label}
      </label>
      {dropLabel && <span className="picker-drop">{dropLabel}</span>}
      {files.length > 0 && (
        <ul className="picker-files">
          {files.map((f, i) => (
            <li key={`${f.name}:${f.size}:${i}`}>
              <span className="picker-name" title={f.name}>
                {f.name}
              </span>
              <span className="picker-size">{formatSize(f.size)}</span>
              <button
                type="button"
                className="picker-remove"
                aria-label={t(`${f.name} 빼기`, `Remove ${f.name}`)}
                onClick={() => onChange(files.filter((_, j) => j !== i))}
              >
                {t('빼기', 'Remove')}
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}

type TextFieldProps = {
  label: string
  value: string
  onChange: (value: string) => void
  max?: number
  required?: boolean
  multiline?: boolean
  secret?: boolean
  placeholder?: string
  help?: string
  error?: string
}

function TextField({ label, value, onChange, max, required, multiline, secret, placeholder, help, error }: TextFieldProps) {
  const id = useId()
  const describedBy = [help ? `${id}-help` : null, error ? `${id}-error` : null].filter(Boolean).join(' ') || undefined
  const common = {
    id,
    value,
    maxLength: max,
    placeholder,
    required,
    'aria-invalid': error ? true : undefined,
    'aria-describedby': describedBy,
  }
  return (
    <div className="text-field">
      <label htmlFor={id}>
        {label}
        {!required && <span className="optional">{t('선택', 'optional')}</span>}
      </label>
      {multiline ? (
        <textarea {...common} rows={3} onChange={(e) => onChange(e.target.value)} />
      ) : (
        <input
          {...common}
          type={secret ? 'password' : 'text'}
          autoComplete={secret ? 'off' : undefined}
          onChange={(e) => onChange(e.target.value)}
        />
      )}
      {help && (
        <p id={`${id}-help`} className="hint">
          {help}
        </p>
      )}
      {error && (
        <p id={`${id}-error`} className="field-error" role="alert">
          {error}
        </p>
      )}
    </div>
  )
}

function Progress({ phase }: { phase: Phase }) {
  let ratio: number | null = null
  let label = ''
  if (phase.kind === 'uploading') {
    ratio = phase.ratio * 0.3
    label = t(`파일 올리는 중 ${Math.round(phase.ratio * 100)}%`, `Uploading ${Math.round(phase.ratio * 100)}%`)
  } else if (phase.kind === 'analyzing') {
    const progress = phase.job?.progress ?? 0
    ratio = 0.3 + (progress / 100) * 0.7
    label = STEP_LABELS[phase.job?.step ?? 'QUEUED'] ?? t('분석하는 중', 'Analyzing')
  }
  if (ratio === null) return null
  return (
    <div className="progress" role="status" aria-live="polite">
      <span className="progress-track">
        <span className="progress-fill" style={{ transform: `scaleX(${ratio})` }} />
      </span>
      <span className="progress-label">{label}</span>
    </div>
  )
}

function Done({ created, onReset }: { created: CreatedFilm; onReset: () => void }) {
  const path = filmPath(created.slug)
  return (
    <section className="done" aria-labelledby="done-title">
      <h2 id="done-title">{t('필름이 준비됐습니다', 'Your film is ready')}</h2>
      <p>{t('이 링크를 면접관에게 보내면 됩니다. 링크를 아는 사람은 누구나 볼 수 있습니다.', 'Send this link to the interviewer. Anyone with the link can view it.')}</p>
      <CopyLine text={localizedShareUrl(created.shareUrl)} />
      <div className="done-actions">
        <a className="submit" href={path}>
          {t('필름 열기', 'Open film')}
        </a>
        <button type="button" className="secondary" onClick={onReset}>
          {t('다른 필름 만들기', 'Make another film')}
        </button>
      </div>
      <p className="hint">
        {t(
          '공유하기 전에 한 번 열어 보세요. API 키나 비밀번호처럼 형식으로 알아볼 수 있는 값은 가렸지만, 회사 이름 같은 단어는 그대로 남습니다.',
          'Open it once before sharing. API keys and passwords are masked, but words such as company names remain.',
        )}
      </p>
    </section>
  )
}

/** active 상태가 ms 넘게 이어지면 true */
function useSlow(active: boolean, ms: number) {
  const [slow, setSlow] = useState(false)
  useEffect(() => {
    if (!active) return
    const timer = window.setTimeout(() => setSlow(true), ms)
    return () => window.clearTimeout(timer)
  }, [active, ms])
  return active && slow
}

function ServerStatus() {
  const [health, setHealth] = useState<HealthResponse | 'error' | null>(null)
  useEffect(() => {
    const controller = new AbortController()
    fetchHealth(controller.signal)
      .then(setHealth)
      .catch(() => {
        if (!controller.signal.aborted) setHealth('error')
      })
    return () => controller.abort()
  }, [])
  if (health === null) return null
  const ok = health !== 'error' && health.status === 'UP' && health.database === 'UP'
  return (
    <p className={`server-status ${ok ? 'up' : 'down'}`}>
      {ok
        ? t('서버 연결됨', 'Server connected')
        : health === 'error'
          ? t('서버에 연결할 수 없습니다. 잠시 후 다시 시도하세요.', 'Cannot reach the server. Try again shortly.')
          : t('서버의 데이터베이스에 문제가 있습니다. 잠시 후 다시 시도하세요.', 'The server database has a problem. Try again shortly.')}
    </p>
  )
}

function formatSize(bytes: number): string {
  if (bytes >= MB) return `${(bytes / MB).toFixed(1)}MB`
  return `${Math.max(1, Math.round(bytes / 1024))}KB`
}
