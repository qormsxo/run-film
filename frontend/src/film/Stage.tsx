import type { Highlight } from '../api/film'
import { DiffPreview } from './DiffPreview'
import { Scrubber } from './Scrubber'
import { TestResultBadge } from './TestResultBadge'
import { clock, kindLabel, when } from './format'
import type { Player } from './usePlayer'

type Props = {
  highlights: Highlight[]
  totalSeconds: number
  player: Player
}

/** 트레일러 화면: 지금 장면 + 재생 조작 */
export function Stage({ highlights, totalSeconds, player }: Props) {
  const scene = highlights[player.index]
  const position = scene.offsetSeconds + player.elapsed
  const isFirst = player.index === 0
  const isLast = player.index === highlights.length - 1

  // 조작부를 장면 위에 둔다: 장면마다 길이가 달라도 버튼 위치가 움직이지 않아 연달아 누를 수 있다
  return (
    <section className="stage" aria-label="하이라이트 재생">
      <div className="controls">
        <Scrubber highlights={highlights} index={player.index} elapsed={player.elapsed} onJump={player.goTo} />
        <div className="control-row">
          <button type="button" className="control" onClick={player.prev} disabled={isFirst && player.elapsed < 2}>
            이전 장면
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
            다음 장면
          </button>
          <span className="clock" aria-label={`${clock(position)} / ${clock(totalSeconds)}`}>
            {clock(position)} / {clock(totalSeconds)}
          </span>
        </div>
      </div>

      <article className="scene" key={player.index}>
        <p className="scene-meta">
          <span className="scene-kind">{kindLabel(scene)}</span>
          <span className="scene-count">
            {player.index + 1} / {highlights.length}
          </span>
          <time className="scene-time" dateTime={scene.occurredAt}>
            {when(scene.occurredAt)}
          </time>
        </p>
        <h2 className="scene-title">{scene.title}</h2>
        <p className="scene-description">{scene.description}</p>
        {scene.authorNote && <p className="scene-note">작성자 메모: {scene.authorNote}</p>}
        <TestResultBadge badge={scene.details.testBadge} />
        <DiffPreview diff={scene.diff} />
        <p className="shortcut-hint">
          <kbd>Space</kbd> 재생·일시정지 · <kbd>←</kbd> <kbd>→</kbd> 장면 이동
        </p>
      </article>
    </section>
  )
}
