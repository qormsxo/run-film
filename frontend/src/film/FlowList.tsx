import { count, t } from '../i18n'
import { useState } from 'react'
import type { Highlight, Turn } from '../api/film'
import { labelText, typeClass, when } from './format'

type Props = {
  turns: Turn[]
  highlights: Highlight[]
  index: number
  onSelect: (index: number) => void
}

const INITIAL_ROWS = 40

/**
 * 전체 흐름: 하이라이트로 뽑히지 않은 메시지까지 사용자가 보낸 모든 메시지를 시간순으로.
 * 하이라이트로 뽑힌 줄은 누르면 위 재생 화면이 그 판단으로 간다.
 */
export function FlowList({ turns, highlights, index, onSelect }: Props) {
  const [expanded, setExpanded] = useState(false)
  const highlightOf = new Map(highlights.map((h, i) => [h.details.turn, i]))
  const shown = expanded ? turns : turns.slice(0, INITIAL_ROWS)

  return (
    <section className="flow" aria-labelledby="flow-title">
      <h2 id="flow-title">{t('전체 흐름', 'Full story')}</h2>
      <p className="flow-lead">
        {t(
          `사용자가 보낸 메시지 ${turns.length}개입니다. 굵은 줄이 위에서 재생하는 판단이고, 누르면 그 판단으로 갑니다.`,
          `${count(turns.length, 'message')} from the developer. Bold rows are the judgments played above; select one to jump to it.`,
        )}
      </p>
      <ol>
        {shown.map((turn) => {
          const target = highlightOf.get(turn.index)
          const body = (
            <>
              <time className="flow-time" dateTime={turn.occurredAt}>
                {when(turn.occurredAt)}
              </time>
              <span className="flow-body">
                <span className={`flow-kind ${turn.approval ? 't-approval' : typeClass(turn.primaryType)}`}>
                  {turn.approval ? t('동의', 'Approval') : labelText({ type: turn.primaryType, subtype: turn.primarySubtype })}
                  {turn.kind === 'ANSWER' ? t(' · AI 질문에 답함', ' · answered the AI') : ''}
                </span>
                <span className="flow-text">
                  {turn.text || (turn.pasted ? t('(붙여 넣은 글)', '(pasted text)') : '')}
                </span>
              </span>
            </>
          )
          return (
            <li key={turn.index}>
              {target === undefined ? (
                <div className={`flow-row${turn.approval ? ' flow-row--quiet' : ''}`}>{body}</div>
              ) : (
                <button
                  type="button"
                  className="flow-row flow-row--highlight"
                  aria-current={target === index ? 'true' : undefined}
                  onClick={() => onSelect(target)}
                >
                  {body}
                </button>
              )}
            </li>
          )
        })}
      </ol>
      {turns.length > INITIAL_ROWS && (
        <button type="button" className="text-button flow-more" onClick={() => setExpanded((e) => !e)}>
          {expanded ? t('앞부분만 보기', 'Show less') : t(`나머지 ${turns.length - INITIAL_ROWS}개 더 보기`, `Show ${turns.length - INITIAL_ROWS} more`)}
        </button>
      )}
    </section>
  )
}
