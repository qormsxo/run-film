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
  QUEUED: '차례를 기다리는 중',
  PARSING_SESSIONS: '세션 로그 읽는 중',
  READING_GIT: 'git 기록 읽는 중',
  MASKING: '민감 정보 가리는 중',
  MERGING: '시간순으로 합치는 중',
  DETECTING_HIGHLIGHTS: '판단 분류하는 중',
  SAVING: '저장하는 중',
  DONE: '완료',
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
    document.title = 'Run Film · AI와 일한 기록을 2분 필름으로'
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
            setPhase({ kind: 'failed', message: job.error ?? '분석에 실패했습니다.', created: analyzingFilm })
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
      setPhase({ kind: 'failed', message: err instanceof UploadError ? err.message : '업로드에 실패했습니다.' })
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
        필름 만들기로 건너뛰기
      </a>
      <header className="top">
        <div className="wrap top-row">
          <p className="brand">
            Run Film
          </p>
          <nav aria-label="이 화면 안에서 이동">
            <a href="#contents">필름에 담기는 것</a>
            <a href="#make">만들기</a>
          </nav>
        </div>
      </header>

      <main>
        <section className="hero" aria-labelledby="hero-title">
          <div className="wrap hero-grid">
            <div>
              <h1 id="hero-title">AI와 어떻게 일했는지, 2분 안에 보여 주세요</h1>
              <p className="hero-lead">
                AI 코딩 세션 로그를 올리면 무엇을 요청했고, 무엇을 고치게 했고, 어디서 방향을 바꿨는지 골라 링크 하나로
                만듭니다.
              </p>
              <a className="cta" href="#make">
                내 로그로 필름 만들기
              </a>
            </div>
            <ExampleFilm />
          </div>
        </section>

        <section className="wrap contents" id="contents" aria-labelledby="contents-title">
          <h2 id="contents-title">필름에 담기는 것</h2>
          <dl>
            <div>
              <dt>단계별 흐름</dt>
              <dd>
                AI 요약을 켜면 프로젝트와 상관없는 말을 빼고, 대화 전체를 몇 단계로 나눠 중요한 판단만 남깁니다. 이때 대화
                원문은 공개하지 않습니다.
              </dd>
            </div>
            <div>
              <dt>판단의 종류</dt>
              <dd>요청, 수정 요청, 검증 요청, 거절과 결정, 방향 전환으로 나눠 몇 번씩이었는지 셉니다.</dd>
            </div>
            <div>
              <dt>바뀐 결과</dt>
              <dd>판단 뒤에 바뀐 파일, 테스트 결과, 커밋을 로그와 git 기록에서 가져와 붙입니다.</dd>
            </div>
          </dl>
        </section>

        <section className="make" id="make" aria-labelledby="make-title">
          <div className="wrap">
            <h2 id="make-title">필름 만들기</h2>
            {phase.kind === 'done' ? (
              <Done created={phase.created} onReset={reset} />
            ) : (
              <form className="upload-form" onSubmit={submit} noValidate>
                <div className="fields">
          <fieldset className="field" disabled={busy}>
            <legend>1. 어떤 도구의 로그인가요?</legend>
            <div className="tool-tabs" role="radiogroup" aria-label="AI 코딩 도구">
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
            <p className="hint">파일 내용으로 형식을 알아보므로 여러 도구의 로그를 섞어 올려도 됩니다.</p>
          </fieldset>

          <fieldset className="field" disabled={busy}>
            <legend>2. 세션 로그 파일 (.jsonl)</legend>
            <FilePicker
              accept=".jsonl"
              multiple
              files={logs}
              onChange={setLogs}
              label="세션 로그 고르기"
              dropLabel="또는 .jsonl 파일을 여기로 끌어다 놓으세요"
            />
            <p className="hint">
              최대 {options.maxSessionFiles}개, 파일 하나 {options.maxSessionLogMb}MB, 합계 {options.maxTotalMb}MB.
            </p>
            {touched && problems.logs && <p className="field-error" role="alert">{problems.logs}</p>}
          </fieldset>

          <fieldset className="field" disabled={busy}>
            <legend>
              3. git 기록 <span className="optional">선택</span>
            </legend>
            <p className="field-help">
              커밋과 새로 생긴 API가 &ldquo;바뀐 것&rdquo;의 근거로 붙습니다. 프로젝트 폴더에서 이 명령으로 만듭니다.
            </p>
            <CopyLine text="git bundle create repo.bundle --all" />
            <FilePicker
              accept=".bundle"
              files={bundle ? [bundle] : []}
              onChange={(files) => setBundle(files[0] ?? null)}
              label="repo.bundle 고르기"
            />
            {touched && problems.bundle && <p className="field-error" role="alert">{problems.bundle}</p>}
          </fieldset>

          <fieldset className="field" disabled={busy}>
            <legend>4. 필름 정보</legend>
            <TextField label="제목" value={title} onChange={setTitle} max={TITLE_MAX} required
              error={touched ? problems.title : undefined} placeholder="예: 주문 API 리팩터링" />
            <TextField label="설명" value={description} onChange={setDescription} max={DESCRIPTION_MAX} multiline
              placeholder="면접관이 먼저 읽을 한두 문장 (선택)" />
            {options.tokenRequired && (
              <TextField label="업로드 토큰" value={token} onChange={setToken} secret required
                error={touched ? problems.token : undefined}
                help="이 서버는 토큰을 아는 사람만 필름을 만들 수 있습니다." />
            )}
          </fieldset>

          {options.aiProvider && (
            <fieldset className="field" disabled={busy}>
              <legend>
                5. AI 요약 <span className="optional">선택</span>
              </legend>
              <label className="check">
                <input type="checkbox" checked={aiSummary} onChange={(e) => setAiSummary(e.target.checked)} />
                <span>AI로 대화를 단계별로 요약하기</span>
              </label>
              <p className="hint">
                {options.aiProvider === 'cloudflare'
                  ? '켜면 필름에 뽑힌 대화를 Cloudflare AI로 보냅니다. 비밀번호 같은 값은 먼저 가리지만 다 가리지 못할 수 있습니다.'
                  : '켜면 이 서버 안에서 도는 AI가 요약합니다. 대화를 다른 회사로 보내지 않습니다.'}{' '}
                프로젝트와 상관없는 말은 빼고 중요한 판단만 남기며, 대화 원문은 보여 주지 않습니다. 켜지 않거나 AI가 실패하면 대화 원문이 나옵니다.
              </p>
            </fieldset>
          )}

                </div>

                <aside className="order" aria-label="올릴 내용">
                  <h3>올릴 내용</h3>
                  <dl>
                    <div>
                      <dt>세션 로그</dt>
                      <dd>{logs.length > 0 ? `${logs.length}개` : '아직 없음'}</dd>
                    </div>
                    <div>
                      <dt>git 기록</dt>
                      <dd>{bundle ? '있음' : '없음'}</dd>
                    </div>
                    <div>
                      <dt>합계 크기</dt>
                      <dd>{totalBytes > 0 ? formatSize(totalBytes) : '0KB'}</dd>
                    </div>
                    {options.aiProvider && (
                      <div>
                        <dt>AI 요약</dt>
                        <dd>{aiSummary ? '켬 (원문 비공개)' : '끔 (원문 공개)'}</dd>
                      </div>
                    )}
                  </dl>
                  {waking && (
                    <p className="order-wake" role="status">
                      잠든 서버를 깨우는 중입니다. 1분 넘게 걸릴 수 있습니다.
                    </p>
                  )}
                  <button type="submit" className="submit" disabled={busy}>
                    {phase.kind === 'uploading'
                      ? '올리는 중…'
                      : phase.kind === 'analyzing'
                        ? '분석하는 중…'
                        : '필름 만들기'}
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
                    API 키와 비밀번호처럼 형식으로 알아볼 수 있는 값은 가립니다. 올린 원본 파일은 분석이 끝나면 지웁니다.
                    만든 링크를 아는 사람은 누구나 볼 수 있습니다.
                  </p>
                </aside>
              </form>
            )}
          </div>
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

/** 올리면 무엇이 나오는지 보여 주는 예시. 실제 필름의 판단 하나와 같은 순서다. */
function ExampleFilm() {
  return (
    <figure className="sample">
      <figcaption>
        <span>예시 필름</span>
        <span>2단계 · 성능 개선</span>
      </figcaption>
      <div className="sample-reel" aria-hidden="true">
        <i />
        <i />
        <i className="on" />
        <i />
        <i />
        <i />
        <i />
      </div>
      <dl>
        <div>
          <dt>그때 상황</dt>
          <dd>AI가 조회가 느리니 캐시를 넣자고 제안함</dd>
        </div>
        <div className="sample-decision">
          <dt>개발자의 판단</dt>
          <dd>캐시를 넣기 전에 N+1 쿼리부터 고치라고 함</dd>
        </div>
        <div>
          <dt>그 뒤에 바뀐 것</dt>
          <dd>파일 3개 수정, 테스트 실패에서 통과로</dd>
        </div>
      </dl>
    </figure>
  )
}

function validate(logs: File[], bundle: File | null, title: string, token: string, o: UploadOptions) {
  const problems: Partial<Record<'logs' | 'bundle' | 'title' | 'token', string>> = {}
  if (logs.length === 0) problems.logs = '세션 로그를 하나 이상 고르세요.'
  else if (logs.length > o.maxSessionFiles) problems.logs = `세션 로그는 ${o.maxSessionFiles}개까지 올릴 수 있습니다.`
  else {
    const wrong = logs.find((f) => !f.name.toLowerCase().endsWith('.jsonl'))
    const big = logs.find((f) => f.size > o.maxSessionLogMb * MB)
    const total = logs.reduce((sum, f) => sum + f.size, 0) + (bundle?.size ?? 0)
    if (wrong) problems.logs = `${wrong.name}: .jsonl 파일이 아닙니다.`
    else if (big) problems.logs = `${big.name}: 파일 하나는 ${o.maxSessionLogMb}MB까지입니다.`
    else if (total > o.maxTotalMb * MB) problems.logs = `합계가 ${o.maxTotalMb}MB를 넘습니다. 오래된 로그를 빼 주세요.`
  }
  if (bundle && bundle.size > o.maxBundleMb * MB) problems.bundle = `git bundle은 ${o.maxBundleMb}MB까지입니다.`
  if (!title.trim()) problems.title = '제목을 적어 주세요.'
  if (o.tokenRequired && !token.trim()) problems.token = '업로드 토큰을 적어 주세요.'
  return problems
}

const GUIDES: Record<Tool, { paths: [string, string][]; steps: React.ReactNode[]; note?: string }> = {
  claude: {
    paths: [
      ['Windows', '%USERPROFILE%\\.claude\\projects\\'],
      ['macOS · Linux', '~/.claude/projects/'],
    ],
    steps: [
      <>
        프로젝트 폴더 경로에서 영문·숫자가 아닌 글자를 <code>-</code>로 바꾼 이름의 폴더를 엽니다. 예:{' '}
        <code>C:\work\shop</code> → <code>C--work-shop</code>
      </>,
      '그 안의 .jsonl 파일 하나가 대화 하나입니다. 하위 폴더(서브에이전트) 파일도 함께 올려도 됩니다.',
    ],
    note: 'AI 질문에 고른 답, 계획 승인·반려, 도구 실행 거부까지 읽습니다.',
  },
  cursor: {
    paths: [
      ['Windows', '%USERPROFILE%\\.cursor\\projects\\'],
      ['macOS · Linux', '~/.cursor/projects/'],
    ],
    steps: [
      '프로젝트 이름의 폴더 안 agent-transcripts 폴더를 엽니다.',
      '대화마다 폴더가 하나 있고, 그 안의 .jsonl 파일을 올립니다.',
    ],
    note: 'Cursor 기록에는 시각이 사용자 메시지에만 분 단위로 남고, 명령 실행 결과와 AI 질문에 고른 답이 없습니다. 그래서 테스트 결과 같은 근거가 적게 나옵니다.',
  },
  codex: {
    paths: [
      ['Windows', '%USERPROFILE%\\.codex\\sessions\\'],
      ['macOS · Linux', '~/.codex/sessions/'],
    ],
    steps: ['연/월/일 폴더 아래 rollout-로 시작하는 .jsonl 파일이 대화 하나입니다.'],
    note: '공개된 형식을 기준으로 만들었고 실제 Codex 로그로는 아직 확인하지 못했습니다. 필름이 비어 있으면 형식이 달라진 것일 수 있습니다.',
  },
}

function ToolGuide({ tool }: { tool: Tool }) {
  const guide = GUIDES[tool]
  return (
    <div className="guide">
      <p className="guide-title">로그가 있는 곳</p>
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
        {copied ? '복사됨' : '복사'}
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
                aria-label={`${f.name} 빼기`}
                onClick={() => onChange(files.filter((_, j) => j !== i))}
              >
                빼기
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
        {!required && <span className="optional">선택</span>}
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
    label = `파일 올리는 중 ${Math.round(phase.ratio * 100)}%`
  } else if (phase.kind === 'analyzing') {
    const progress = phase.job?.progress ?? 0
    ratio = 0.3 + (progress / 100) * 0.7
    label = STEP_LABELS[phase.job?.step ?? 'QUEUED'] ?? '분석하는 중'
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
  const path = `/f/${created.slug}`
  return (
    <section className="done" aria-labelledby="done-title">
      <h2 id="done-title">필름이 준비됐습니다</h2>
      <p>이 링크를 면접관에게 보내면 됩니다. 링크를 아는 사람은 누구나 볼 수 있습니다.</p>
      <CopyLine text={created.shareUrl} />
      <div className="done-actions">
        <a className="submit" href={path}>
          필름 열기
        </a>
        <button type="button" className="secondary" onClick={onReset}>
          다른 필름 만들기
        </button>
      </div>
      <p className="hint">
        공유하기 전에 한 번 열어 보세요. API 키나 비밀번호처럼 형식으로 알아볼 수 있는 값은 가렸지만, 회사 이름 같은
        단어는 그대로 남습니다.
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
        ? '서버 연결됨'
        : health === 'error'
          ? '서버에 연결할 수 없습니다. 잠시 후 다시 시도하세요.'
          : '서버의 데이터베이스에 문제가 있습니다. 잠시 후 다시 시도하세요.'}
    </p>
  )
}

function formatSize(bytes: number): string {
  if (bytes >= MB) return `${(bytes / MB).toFixed(1)}MB`
  return `${Math.max(1, Math.round(bytes / 1024))}KB`
}
