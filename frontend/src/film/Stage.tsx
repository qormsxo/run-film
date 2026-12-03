import type { ReactNode } from 'react'
import type { Highlight, JudgmentLabel, Saw, Story } from '../api/film'
import { DiffPreview } from './DiffPreview'
import { Scrubber } from './Scrubber'
import { TestResultBadge } from './TestResultBadge'
import { clock, labelText, typeClass, when } from './format'
import type { Player } from './usePlayer'

type Props = {
  highlights: Highlight[]
  totalSeconds: number
  story?: Story
  player: Player
}

const SAW_LABELS: Record<Saw['kind'], string> = {
  AI_MESSAGE: 'AI의 답',
  FAILURE: '실패한 실행',
  PROPOSAL: 'AI의 제안·질문',
  REJECTED_TOOL: '사용자가 막은 실행',
}

/** 재생 화면: 지금 보여 주는 판단 하나 + 재생 조작 */
export function Stage({ highlights, totalSeconds, story, player }: Props) {
  const current = highlights[player.index]
  const position = current.offsetSeconds + player.elapsed
  const stage = story?.stages[current.details.stage ?? -1]
  const isFirst = player.index === 0
  const isLast = player.index === highlights.length - 1

  // 조작부를 위에 둔다: 내용 길이가 달라도 버튼 위치가 움직이지 않아 연달아 누를 수 있다
  return (
    <section className="stage" aria-label="판단 재생">
      <div className="controls">
        <Scrubber highlights={highlights} index={player.index} elapsed={player.elapsed} onJump={player.goTo} />
        <div className="control-row">
          <button type="button" className="control" onClick={player.prev} disabled={isFirst && player.elapsed < 2}>
            이전
          </button>
          <button
            type="button"
            className="control control--primary"
            onClick={player.toggle}
            aria-keyshortcuts="Space"
          >
            {player.ended ? '처음부터 다시' : player.playing ? '일시정지' : '재생'}
          </button>
          <button type="button" className="control" onClick={player.next} disabled={isLast}>
            다음
          </button>
          <span className="clock" aria-label={`${clock(position)} / ${clock(totalSeconds)}`}>
            {clock(position)} / {clock(totalSeconds)}
          </span>
        </div>
      </div>

      <article className={`moment ${typeClass(current.kind)}`} key={player.index}>
        <p className="moment-meta">
          <span className="moment-count">
            판단 {player.index + 1} / {highlights.length}
          </span>
          <time dateTime={current.occurredAt}>{when(current.occurredAt)}</time>
        </p>

        {stage && (
          <div className="moment-stage">
            <h2>
              {(current.details.stage ?? 0) + 1}단계. {stage.title}
            </h2>
            {stage.summary && <p>{stage.summary}</p>}
          </div>
        )}
        {stage ? (
          <StoryBlocks highlight={current} />
        ) : (
          <>
            <SawBlock saw={current.details.saw ?? []} summary={current.details.summary?.saw} />
            <AskedBlock highlight={current} />
          </>
        )}
        <ChangedBlock highlight={current} />

        {current.authorNote && <p className="moment-note">작성자 메모: {current.authorNote}</p>}
        <p className="shortcut-hint">
          <kbd>Space</kbd> 재생·일시정지 · <kbd>←</kbd> <kbd>→</kbd> 이전·다음
        </p>
      </article>
    </section>
  )
}

/** 대화 원문 없이 AI가 요약한 것만 */
function StoryBlocks({ highlight }: { highlight: Highlight }) {
  const { summary } = highlight.details
  return (
    <>
      {summary?.saw && (
        <section className="step step--saw" aria-label="그때 상황">
          <h3 className="step-label">그때 상황</h3>
          <p className="saw-summary">{summary.saw}</p>
        </section>
      )}
      <section className={`step step--asked${summary?.saw ? '' : ' step--first'}`} aria-label="개발자의 판단">
        <h3 className="step-label">개발자의 판단</h3>
        <Types highlight={highlight} />
        <p className="asked-text">{summary?.asked}</p>
      </section>
    </>
  )
}

/** 판단 유형 이름표 */
function Types({ highlight }: { highlight: Highlight }) {
  const { labels, primary } = highlight.details
  const others = labels.filter((l) => !(l.type === primary.type && l.subtype === primary.subtype))
  return (
    <p className="asked-type">
      <span className="asked-primary">{labelText(primary)}</span>
      {others.map((l) => (
        <span key={`${l.type}/${l.subtype}`} className={`asked-secondary ${typeClass(l.type)}`}>
          {labelText(l)}
        </span>
      ))}
    </p>
  )
}

/** 1. 사용자가 이 메시지를 보내기 직전에 본 AI 출력 (맥락) */
function SawBlock({ saw, summary }: { saw: Saw[]; summary?: string }) {
  const original = (
    <ul className="saw-list">
      {saw.map((s, i) => (
        <li key={i} className={`saw saw--${s.kind.toLowerCase()}`}>
          <span className="saw-kind">{SAW_LABELS[s.kind]}</span>
          <p className="saw-text">{s.text || s.summary}</p>
        </li>
      ))}
    </ul>
  )
  return (
    <section className="step step--saw" aria-label="AI가 내놓은 것">
      <h3 className="step-label">AI가 내놓은 것</h3>
      {saw.length === 0 ? (
        <p className="saw-empty">대화를 시작하는 메시지입니다.</p>
      ) : summary ? (
        <>
          <p className="saw-summary">{summary}</p>
          <Original>{original}</Original>
        </>
      ) : (
        original
      )}
    </section>
  )
}

/** 2. 사용자가 요구한 것: 필름의 주인공 */
function AskedBlock({ highlight }: { highlight: Highlight }) {
  const { asked, primary, summary } = highlight.details
  if (!asked) return null
  const original = (
    <>
      {asked.text ? (
        <blockquote className={summary?.asked ? 'original-text' : 'asked-text'}>{asked.text}</blockquote>
      ) : (
        <p className="asked-text asked-text--empty">직접 쓴 글 없이 아래 글을 붙여 넣었습니다.</p>
      )}
      {asked.pasted && (
        <details className="asked-pasted">
          <summary>붙여 넣은 글 {asked.pastedLength.toLocaleString()}자</summary>
          <p>{asked.pasted}</p>
        </details>
      )}
    </>
  )
  return (
    <section className="step step--asked" aria-label="요구한 것">
      <h3 className="step-label">
        {asked.kind === 'ANSWER' ? 'AI의 질문에 답한 것' : '요구한 것'}
      </h3>
      <Types highlight={highlight} />
      {summary?.asked ? (
        <>
          <p className="asked-text">{summary.asked}</p>
          <Original>{original}</Original>
        </>
      ) : (
        original
      )}
      <Evidence label={primary} />
    </section>
  )
}

/** 요약이 맞는지 확인할 수 있게 원문을 접어 둔다 */
function Original({ children }: { children: ReactNode }) {
  return (
    <details className="original">
      <summary>AI가 요약함 · 원문 보기</summary>
      {children}
    </details>
  )
}

/** 왜 이 유형으로 분류했나. 규칙이 틀릴 수 있으니 근거를 숨기지 않는다. */
function Evidence({ label }: { label: JudgmentLabel }) {
  return (
    <p className="evidence">
      분류 근거: <q>{label.phrase}</q>
      {label.confidence < 0.6 && <span className="evidence-weak"> · 확신 낮음</span>}
    </p>
  )
}

/** 3. 그 뒤에 바뀐 것: 코드, 테스트, 커밋 (근거) */
function ChangedBlock({ highlight }: { highlight: Highlight }) {
  const { changed } = highlight.details
  const tested = changed.testBefore || changed.testAfter
  return (
    <section className="step step--changed" aria-label="그 뒤에 바뀐 것">
      <h3 className="step-label">그 뒤에 바뀐 것</h3>
      {changed.aiReply && <p className="changed-reply">AI: {changed.aiReply}</p>}
      {tested ? (
        <div className="changed-tests">
          <TestResultBadge badge={changed.testBefore ?? undefined} prefix="전" />
          <TestResultBadge badge={changed.testAfter ?? undefined} prefix="후" emptyText="이 뒤로 테스트를 돌리지 않음" />
        </div>
      ) : null}
      <DiffPreview diff={highlight.diff} />
      {changed.commits.length > 0 && (
        <ul className="changed-commits" aria-label="이 사이의 커밋">
          {changed.commits.map((c) => (
            <li key={c}>
              <code>{c.slice(0, 7)}</code> {c.slice(8)}
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}
