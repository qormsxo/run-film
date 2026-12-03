import type { JudgmentStats, PublicFilm } from '../api/film'
import { correctionKindLabel, percent, period, when } from './format'
import { TestResultBadge } from './TestResultBadge'

type Metric = { label: string; value: string; note?: string }

const FORMAT_NAMES: Record<string, string> = { CLAUDE_CODE: 'Claude Code', CURSOR: 'Cursor', CODEX: 'Codex' }

/**
 * 재생보다 먼저 읽히는 요약. 면접관이 "이 사람이 AI 결과를 그대로 받아쓰는지, 리뷰어처럼 판단하는지"를
 * 숫자로 먼저 보게 한다. 분석에서 나온 숫자만 쓴다.
 */
export function FilmSummary({ film }: { film: PublicFilm }) {
  const { stats } = film
  const j = stats.judgment
  const when_ = period(film.startedAt, film.endedAt)
  const tools = Object.keys(stats.sessionFormats ?? {}).map((f) => FORMAT_NAMES[f] ?? f)

  return (
    <header className="film-header">
      <p className="wordmark">Run Film · AI와 일한 기록</p>
      <h1>{film.title}</h1>
      {stats.story?.project && <p className="film-description">{stats.story.project}</p>}
      {film.description && <p className="film-description">{film.description}</p>}
      {when_ && (
        <p className="film-period">
          {when_}
          {stats.sessions ? ` · ${tools.length > 0 ? tools.join(', ') : 'AI 코딩'} 세션 ${stats.sessions}개` : ''}
        </p>
      )}
      {j && j.requests > 0 && (
        <>
          <p className="headline">
            <span className="headline-figure">
              요청 {j.requests}번 중 <strong>{j.judgments}번</strong>
            </span>
            AI 결과를 그대로 받지 않고 고치게 하거나, 검증을 요구하거나, 거절하거나, 방향을 바꿨습니다.
          </p>
          <dl className="metrics">
            {metrics(j, stats.story?.offTopic).map((m) => (
              <div className="metric" key={m.label}>
                <dt>{m.label}</dt>
                <dd>
                  <span className="metric-value">{m.value}</span>
                  {m.note && <span className="metric-note">{m.note}</span>}
                </dd>
              </div>
            ))}
          </dl>
          {stats.story ? <Outcome stats={j} /> : <FirstAndLast stats={j} />}
        </>
      )}
    </header>
  )
}

function metrics(j: JudgmentStats, offTopic = 0): Metric[] {
  const kinds = Object.entries(j.correctionKinds)
    .sort((a, b) => b[1] - a[1])
    .map(([k, n]) => `${correctionKindLabel(k)} ${n}`)
  return [
    {
      label: '요청',
      value: `${j.requests}번`,
      note: offTopic
        ? `프로젝트와 무관한 말 ${offTopic}번 제외`
        : j.approvals > 0
          ? `"응"처럼 동의만 한 ${j.approvals}번 제외`
          : undefined,
    },
    { label: '수정 요청', value: `${j.corrections}번`, note: kinds.length > 0 ? kinds.join(' · ') : '없음' },
    { label: '검증 요청', value: percent(j.verificationRatio), note: `요청 중 ${j.verifications}번` },
    {
      label: 'AI 제안 거절',
      value: `${j.rejections}번`,
      note: j.directionChanges > 0 ? `방향 전환 ${j.directionChanges}번` : undefined,
    },
  ]
}

/** 처음 요청과 최종 결과 사이: 무엇을 시작했고, 어디서 방향을 틀었고, 어떻게 끝났나 */
function FirstAndLast({ stats }: { stats: JudgmentStats }) {
  return (
    <section className="arc" aria-label="처음 요청과 최종 결과">
      <div className="arc-col">
        <h2>처음 요청</h2>
        {stats.firstRequest ? <p className="arc-text">{stats.firstRequest.text}</p> : <p className="arc-text">-</p>}
      </div>
      <div className="arc-col">
        <h2>중간에 바꾼 것 {stats.turningPoints.length > 0 && <span>{stats.turningPoints.length}번</span>}</h2>
        {stats.turningPoints.length === 0 ? (
          <p className="arc-text arc-muted">방향 전환이나 거절 없이 진행했습니다.</p>
        ) : (
          <ol className="arc-points">
            {stats.turningPoints.map((p) => (
              <li key={p.at + p.text}>
                <time dateTime={p.at}>{when(p.at)}</time>
                <span className="arc-kind">{p.type === 'DIRECTION_CHANGE' ? '방향 전환' : '거절'}</span>
                <span className="arc-point-text">{p.text}</span>
              </li>
            ))}
          </ol>
        )}
      </div>
      <Final stats={stats} />
    </section>
  )
}

/** 대화 원문 없이 최종 결과만 */
function Outcome({ stats }: { stats: JudgmentStats }) {
  return (
    <section className="arc arc--single" aria-label="최종 결과">
      <Final stats={stats} />
    </section>
  )
}

function Final({ stats }: { stats: JudgmentStats }) {
  const final = stats.finalState
  return (
      <div className="arc-col">
        <h2>최종 결과</h2>
        <ul className="arc-final">
          <li>커밋 {final.commits}개 · 바뀐 파일 {final.filesTouched}개</li>
          {final.newRoutes.length > 0 && (
            <li title={final.newRoutes.join('\n')}>
              새 API {final.newRoutes.length}개: {final.newRoutes.slice(0, 2).join(', ')}
              {final.newRoutes.length > 2 ? ' 외' : ''}
            </li>
          )}
        </ul>
        <TestResultBadge badge={final.lastTest ?? undefined} emptyText="테스트 실행 기록 없음" />
      </div>
  )
}
