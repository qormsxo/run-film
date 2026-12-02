import type { PublicFilm } from '../api/film'
import { clock, period } from './format'

type Metric = { label: string; value: string; note?: string; noteTitle?: string }

/** 영상보다 먼저 읽히는 한 줄 요약. 분석에서 나온 숫자만 쓰고, 모르는 값은 모른다고 쓴다. */
export function FilmSummary({ film }: { film: PublicFilm }) {
  const { stats } = film
  const metrics: Metric[] = []

  if (stats.commits && stats.commits > 0) {
    metrics.push({ label: '커밋', value: `${stats.commits}개` })
  } else {
    metrics.push({ label: '커밋', value: '없음', note: '세션 로그만으로 만든 필름' })
  }

  const apiCount = stats.apis ?? film.highlights.filter((h) => h.kind === 'API_CREATED').length
  const routes = stats.apiRoutes ?? []
  metrics.push({
    label: '만든 API',
    value: `${apiCount}개`,
    note: routes.length > 0 ? `${routes[0]}${routes.length > 1 ? ` 외 ${routes.length - 1}개` : ''}` : undefined,
    noteTitle: routes.join('\n'),
  })

  const tests = stats.tests
  if (tests && tests.runs > 0) {
    const last = tests.latest ? (tests.latest.status === 'PASSED' ? '마지막 통과' : '마지막 실패') : undefined
    if (tests.largestCount) {
      metrics.push({ label: '테스트', value: `${tests.largestCount}개`, note: [`${tests.runs}회 실행`, last].filter(Boolean).join(' · ') })
    } else {
      metrics.push({ label: '테스트 실행', value: `${tests.runs}회`, note: last })
    }
  } else {
    metrics.push({ label: '테스트', value: '기록 없음' })
  }

  metrics.push({ label: '필름 길이', value: clock(film.totalSeconds), note: `장면 ${film.highlights.length}개` })

  const when = period(film.startedAt, film.endedAt)

  return (
    <header className="film-header">
      <p className="wordmark">Run Film · 메이킹 필름</p>
      <h1>{film.title}</h1>
      {film.description && <p className="film-description">{film.description}</p>}
      {when && (
        <p className="film-period">
          {when}
          {stats.sessions ? ` · AI 코딩 세션 ${stats.sessions}개` : ''}
        </p>
      )}
      <dl className="metrics">
        {metrics.map((m) => (
          <div className="metric" key={m.label}>
            <dt>{m.label}</dt>
            <dd>
              <span className="metric-value">{m.value}</span>
              {m.note && (
                <span className="metric-note" title={m.noteTitle}>
                  {m.note}
                </span>
              )}
            </dd>
          </div>
        ))}
      </dl>
    </header>
  )
}
