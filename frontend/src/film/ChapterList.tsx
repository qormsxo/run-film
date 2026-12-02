import type { Highlight } from '../api/film'
import { clock, kindLabel } from './format'

type Props = {
  highlights: Highlight[]
  index: number
  onSelect: (index: number) => void
}

/** 영상을 보지 않고 훑어보는 사람을 위한 전체 장면 목록. 누르면 그 장면으로 간다. */
export function ChapterList({ highlights, index, onSelect }: Props) {
  return (
    <section className="chapters" aria-labelledby="chapters-title">
      <h2 id="chapters-title">전체 장면</h2>
      <ol>
        {highlights.map((h, i) => (
          <li key={`${h.offsetSeconds}-${i}`}>
            <button
              type="button"
              className="chapter"
              aria-current={i === index ? 'true' : undefined}
              onClick={() => onSelect(i)}
            >
              <span className="chapter-time">{clock(h.offsetSeconds)}</span>
              <span className="chapter-body">
                <span className="chapter-kind">{kindLabel(h)}</span>
                <span className="chapter-title">{h.title}</span>
                <span className="chapter-description">{h.description}</span>
              </span>
            </button>
          </li>
        ))}
      </ol>
    </section>
  )
}
