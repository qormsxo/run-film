import { count, t } from '../i18n'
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
      <p className="wordmark">{t('Run Film · AI와 일한 기록', 'Run Film · How I worked with AI')}</p>
      <h1>{film.title}</h1>
      {stats.story?.project && <p className="film-description">{stats.story.project}</p>}
      {film.description && <p className="film-description">{film.description}</p>}
      {when_ && (
        <p className="film-period">
          {when_}
          {stats.sessions
            ? ` · ${tools.length > 0 ? tools.join(', ') : t('AI 코딩', 'AI coding')} ${t(`세션 ${stats.sessions}개`, count(stats.sessions, 'session'))}`
            : ''}
        </p>
      )}
      {j && j.requests > 0 && (
        <>
          <p className="headline">
            <span className="headline-figure">
              {t(
                <>
                  요청 {j.requests}번 중 <strong>{j.judgments}번</strong>
                </>,
                <>
                  <strong>{j.judgments}</strong> of {count(j.requests, 'request')}
                </>,
              )}
            </span>
            {t(
              'AI 결과를 그대로 받지 않고 고치게 하거나, 검증을 요구하거나, 거절하거나, 방향을 바꿨습니다.',
              'did not take the AI result as is: asked for a fix or proof, rejected it, or changed direction.',
            )}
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

/** "3번" · "3" */
function times(n: number): string {
  return t(`${n}번`, String(n))
}

function metrics(j: JudgmentStats, offTopic = 0): Metric[] {
  const kinds = Object.entries(j.correctionKinds)
    .sort((a, b) => b[1] - a[1])
    .map(([k, n]) => `${correctionKindLabel(k)} ${n}`)
  return [
    {
      label: t('요청', 'Requests'),
      value: times(j.requests),
      note: offTopic
        ? t(`프로젝트와 무관한 말 ${offTopic}번 제외`, `${count(offTopic, 'unrelated message')} left out`)
        : j.approvals > 0
          ? t(`"응"처럼 동의만 한 ${j.approvals}번 제외`, `${count(j.approvals, 'bare approval')} left out`)
          : undefined,
    },
    { label: t('수정 요청', 'Corrections'), value: times(j.corrections), note: kinds.length > 0 ? kinds.join(' · ') : t('없음', 'None') },
    {
      label: t('검증 요청', 'Verification'),
      value: percent(j.verificationRatio),
      note: t(`요청 중 ${j.verifications}번`, `${j.verifications} of the requests`),
    },
    {
      label: t('AI 제안 거절', 'AI proposals rejected'),
      value: times(j.rejections),
      note: j.directionChanges > 0 ? t(`방향 전환 ${j.directionChanges}번`, `${j.directionChanges} ${j.directionChanges === 1 ? 'change' : 'changes'} of direction`) : undefined,
    },
  ]
}

/** 처음 요청과 최종 결과 사이: 무엇을 시작했고, 어디서 방향을 틀었고, 어떻게 끝났나 */
function FirstAndLast({ stats }: { stats: JudgmentStats }) {
  return (
    <section className="arc" aria-label={t('처음 요청과 최종 결과', 'First request and final result')}>
      <div className="arc-col">
        <h2>{t('처음 요청', 'First request')}</h2>
        {stats.firstRequest ? <p className="arc-text">{stats.firstRequest.text}</p> : <p className="arc-text">-</p>}
      </div>
      <div className="arc-col">
        <h2>
          {t('중간에 바꾼 것', 'Changes along the way')}{' '}
          {stats.turningPoints.length > 0 && <span>{times(stats.turningPoints.length)}</span>}
        </h2>
        {stats.turningPoints.length === 0 ? (
          <p className="arc-text arc-muted">{t('방향 전환이나 거절 없이 진행했습니다.', 'No change of direction or rejection.')}</p>
        ) : (
          <ol className="arc-points">
            {stats.turningPoints.map((p) => (
              <li key={p.at + p.text}>
                <time dateTime={p.at}>{when(p.at)}</time>
                <span className="arc-kind">{p.type === 'DIRECTION_CHANGE' ? t('방향 전환', 'Change of direction') : t('거절', 'Rejected')}</span>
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
    <section className="arc arc--single" aria-label={t('최종 결과', 'Final result')}>
      <Final stats={stats} />
    </section>
  )
}

function Final({ stats }: { stats: JudgmentStats }) {
  const final = stats.finalState
  return (
      <div className="arc-col">
        <h2>{t('최종 결과', 'Final result')}</h2>
        <ul className="arc-final">
          <li>
            {t(`커밋 ${final.commits}개 · 바뀐 파일 ${final.filesTouched}개`, `${count(final.commits, 'commit')} · ${count(final.filesTouched, 'file')} changed`)}
          </li>
          {final.newRoutes.length > 0 && (
            <li title={final.newRoutes.join('\n')}>
              {t(`새 API ${final.newRoutes.length}개`, count(final.newRoutes.length, 'new API'))}: {final.newRoutes.slice(0, 2).join(', ')}
              {final.newRoutes.length > 2 ? t(' 외', ', …') : ''}
            </li>
          )}
        </ul>
        <TestResultBadge badge={final.lastTest ?? undefined} emptyText={t('테스트 실행 기록 없음', 'No test runs recorded')} />
      </div>
  )
}
