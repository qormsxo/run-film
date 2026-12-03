import { t } from '../i18n'
import type { Highlight, JudgmentType, Turn } from '../api/film'
import { TYPE_LABELS, typeClass } from './format'

type Props = {
  turns: Turn[]
  highlights: Highlight[]
  index: number
  onSelect: (index: number) => void
}

const TYPES = Object.keys(TYPE_LABELS) as JudgmentType[]
const DENSE_FROM = 120

/** 사용자가 보낸 메시지 하나가 필름 한 칸. 색은 판단 종류이고, 꽉 찬 칸은 아래에서 재생하는 판단이다. */
export function FilmStrip({ turns, highlights, index, onSelect }: Props) {
  if (turns.length === 0) return null
  const highlightOf = new Map(highlights.map((h, i) => [h.details.turn, i]))
  const counted = turns.filter((turn) => !turn.approval)

  return (
    <section className="strip" aria-label={t('메시지 종류별 흐름', 'Messages by kind')}>
      <ol className={`strip-cells${turns.length > DENSE_FROM ? ' strip-cells--dense' : ''}`}>
        {turns.map((turn) => {
          const target = highlightOf.get(turn.index)
          const name = turn.approval ? t('동의', 'Approval') : TYPE_LABELS[turn.primaryType]
          const cell = `strip-cell ${turn.approval ? 't-approval' : typeClass(turn.primaryType)}`
          return (
            <li key={turn.index}>
              {target === undefined ? (
                <span className={cell} title={`${name}: ${turn.text}`} />
              ) : (
                <button
                  type="button"
                  className={`${cell} strip-cell--on`}
                  title={`${name}: ${turn.text}`}
                  aria-label={t(`판단 ${target + 1}로 이동: ${name}`, `Go to judgment ${target + 1}: ${name}`)}
                  aria-current={target === index ? 'true' : undefined}
                  onClick={() => onSelect(target)}
                />
              )}
            </li>
          )
        })}
      </ol>
      <ul className="strip-legend">
        {TYPES.map((type) => (
          <li key={type} className={typeClass(type)}>
            <span className="strip-dot" aria-hidden="true" />
            {TYPE_LABELS[type]} {counted.filter((turn) => turn.primaryType === type).length}
          </li>
        ))}
      </ul>
    </section>
  )
}
