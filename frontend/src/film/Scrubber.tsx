import type { Highlight } from '../api/film'
import { typeClass } from './format'

type Props = {
  highlights: Highlight[]
  index: number
  elapsed: number
  onJump: (index: number) => void
}

/** 판단마다 길이에 비례한 칸. 누르면 그 판단으로 간다. */
export function Scrubber({ highlights, index, elapsed, onJump }: Props) {
  return (
    <ol className="scrubber" aria-label="판단 이동">
      {highlights.map((h, i) => {
        const fill = i < index ? 1 : i === index ? Math.min(1, elapsed / h.durationSeconds) : 0
        return (
          <li key={`${h.offsetSeconds}-${i}`} style={{ flexGrow: h.durationSeconds }}>
            <button
              type="button"
              className={`scrubber-segment ${typeClass(h.kind)}`}
              aria-label={`판단 ${i + 1}: ${h.title}`}
              aria-current={i === index ? 'step' : undefined}
              onClick={() => onJump(i)}
            >
              <span className="scrubber-track">
                <span className="scrubber-fill" style={{ transform: `scaleX(${fill})` }} />
              </span>
            </button>
          </li>
        )
      })}
    </ol>
  )
}
