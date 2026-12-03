import { count, t } from '../i18n'
import type { Highlight, Story } from '../api/film'
import { labelText, typeClass, when } from './format'

type Props = {
  story: Story
  highlights: Highlight[]
  index: number
  onSelect: (index: number) => void
}

/** 전체 흐름: 단계마다 요약과 중요한 판단. 대화 원문은 없다. */
export function StageList({ story, highlights, index, onSelect }: Props) {
  return (
    <section className="flow" aria-labelledby="flow-title">
      <h2 id="flow-title">{t('전체 흐름', 'Full story')}</h2>
      <p className="flow-lead">
        {t(
          `${story.stages.length}단계로 나눠 중요한 판단 ${highlights.length}개를 요약했습니다. 누르면 위에서 자세히 볼 수 있습니다.`,
          `${count(highlights.length, 'key judgment')} in ${count(story.stages.length, 'stage')}. Select one to see it above.`,
        )}
      </p>
      <ol className="stages">
        {story.stages.map((stage, s) => (
          <li key={s} className="stage-group">
            <h3>
              {s + 1}. {stage.title}
            </h3>
            {stage.summary && <p className="stage-summary">{stage.summary}</p>}
            <ol>
              {highlights.map((h, i) =>
                h.details.stage === s ? (
                  <li key={i}>
                    <button
                      type="button"
                      className="flow-row flow-row--highlight"
                      aria-current={i === index ? 'true' : undefined}
                      onClick={() => onSelect(i)}
                    >
                      <time className="flow-time" dateTime={h.occurredAt}>
                        {when(h.occurredAt)}
                      </time>
                      <span className="flow-body">
                        <span className={`flow-kind ${typeClass(h.kind)}`}>{labelText(h.details.primary)}</span>
                        <span className="stage-text">{h.details.summary?.asked}</span>
                      </span>
                    </button>
                  </li>
                ) : null,
              )}
            </ol>
          </li>
        ))}
      </ol>
    </section>
  )
}
