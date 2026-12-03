export type FilmStatus = 'ANALYZING' | 'READY' | 'FAILED'

/** 사용자 판단 유형. 하이라이트 종류와 같다. */
export type JudgmentType = 'REQUEST' | 'CORRECTION' | 'VERIFICATION' | 'DECISION' | 'DIRECTION_CHANGE'

export type TestBadge = {
  status: 'PASSED' | 'FAILED'
  command: string
  finishedAt: string
  total?: number
  failed?: number
}

export type FileStat = {
  path: string
  change: string
  insertions: number
  deletions: number
}

export type DiffSummary = {
  text: string
  filesChanged: number
  insertions: number
  deletions: number
  approximate: boolean
  topFiles: FileStat[]
  excerpt: string | null
}

/** 분류 하나와 그 근거 */
export type JudgmentLabel = {
  type: JudgmentType
  typeLabel?: string
  subtype: string | null
  subtypeLabel?: string | null
  phrase: string
  confidence: number
}

/** 사용자가 이 메시지 직전에 본 AI 출력 */
export type Saw = {
  kind: 'AI_MESSAGE' | 'FAILURE' | 'PROPOSAL' | 'REJECTED_TOOL'
  summary: string
  text: string
}

export type Asked = {
  kind: 'PROMPT' | 'ANSWER'
  text: string
  pasted: string | null
  pastedLength: number
}

export type Changed = {
  files: string[]
  fileCount: number
  linesAdded: number
  linesDeleted: number
  commands: number
  commits: string[]
  newRoutes: string[]
  testBefore: TestBadge | null
  testAfter: TestBadge | null
  aiReply: string | null
}

export type JudgmentDetails = {
  turn: number
  primary: JudgmentLabel
  labels: JudgmentLabel[]
  signals: string[]
  saw: Saw[]
  asked: Asked
  changed: Changed
  /** AI 요약. 요약을 껐거나 실패한 부분은 없다 */
  summary?: { saw?: string; asked?: string }
  testBadge?: TestBadge
}

export type Highlight = {
  kind: JudgmentType
  occurredAt: string
  title: string
  description: string
  authorNote: string | null
  offsetSeconds: number
  durationSeconds: number
  diff: DiffSummary
  details: JudgmentDetails
}

export type Moment = { at: string; type: string; text: string }

export type JudgmentStats = {
  requests: number
  approvals: number
  corrections: number
  correctionKinds: Record<string, number>
  verifications: number
  verificationRatio: number
  rejections: number
  decisions: number
  directionChanges: number
  judgments: number
  judgmentRatio: number
  firstRequest: Moment | null
  turningPoints: Moment[]
  finalState: {
    commits: number
    filesTouched: number
    newRoutes: string[]
    lastTest: TestBadge | null
  }
}

/** 분석 버전에 따라 없는 값이 있을 수 있어 선택 항목으로 둔다 */
export type FilmStats = {
  sessions?: number
  events?: number
  commits?: number
  turns?: number
  judgment?: JudgmentStats
  sessionFormats?: Record<string, number>
  maskedSecrets?: number
}

/** "전체 흐름" 목록의 한 줄 */
export type Turn = {
  index: number
  occurredAt: string
  kind: 'PROMPT' | 'ANSWER'
  primaryType: JudgmentType
  primarySubtype: string | null
  approval: boolean
  text: string
  pasted: boolean
  labels: JudgmentLabel[]
  highlighted: boolean
}

export type PublicFilm = {
  slug: string
  title: string
  description: string | null
  status: FilmStatus
  startedAt: string | null
  endedAt: string | null
  stats: FilmStats
  totalSeconds: number
  highlights: Highlight[]
  turns: Turn[]
}

export class FilmNotFoundError extends Error {}

export async function fetchFilm(slug: string, signal?: AbortSignal): Promise<PublicFilm> {
  const res = await fetch(`/api/public/films/${encodeURIComponent(slug)}`, { signal })
  if (res.status === 404) {
    throw new FilmNotFoundError(slug)
  }
  if (!res.ok) {
    throw new Error(`HTTP ${res.status}`)
  }
  return res.json()
}
