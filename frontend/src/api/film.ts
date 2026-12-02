export type FilmStatus = 'ANALYZING' | 'READY' | 'FAILED'

export type HighlightKind =
  | 'API_CREATED'
  | 'TEST_RED_TO_GREEN'
  | 'LARGE_REFACTOR'
  | 'NEW_MODULE'
  | 'ERROR_RESOLVED'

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

export type Highlight = {
  kind: HighlightKind
  occurredAt: string
  title: string
  description: string
  authorNote: string | null
  offsetSeconds: number
  durationSeconds: number
  diff: DiffSummary
  details: {
    first?: boolean
    testBadge?: TestBadge
    [key: string]: unknown
  }
}

/** 분석 버전에 따라 없는 값이 있을 수 있어 모두 선택 항목으로 둔다 */
export type FilmStats = {
  sessions?: number
  events?: number
  commits?: number
  apis?: number
  apiRoutes?: string[]
  tests?: {
    runs: number
    passedRuns: number
    failedRuns: number
    largestCount?: number
    latest?: TestBadge
  }
  maskedSecrets?: number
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
