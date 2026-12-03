import { t } from '../i18n'
import type { TestBadge } from '../api/film'

type Props = {
  badge?: TestBadge
  /** 배지가 없을 때 쓸 문구. 없으면 아무것도 그리지 않는다. */
  emptyText?: string
  /** 앞에 붙는 짧은 설명 (예: "전", "후") */
  prefix?: string
}

/** 테스트 결과. 색은 통과/실패라는 실제 상태에만 쓴다. */
export function TestResultBadge({ badge, emptyText, prefix }: Props) {
  if (!badge) {
    return emptyText ? <p className="test-badge test-badge--none">{emptyText}</p> : null
  }
  const passed = badge.status === 'PASSED'
  let count = ''
  if (badge.total != null) {
    count = passed
      ? t(` · ${badge.total}개`, ` · ${badge.total} total`)
      : t(` · ${badge.failed ?? '?'}/${badge.total}개 실패`, ` · ${badge.failed ?? '?'}/${badge.total} failed`)
  }
  return (
    <p className={`test-badge ${passed ? 'test-badge--pass' : 'test-badge--fail'}`}>
      {prefix && <span className="test-badge-prefix">{prefix}</span>}
      <span className="test-badge-mark" aria-hidden="true">
        {passed ? '✓' : '✕'}
      </span>
      <span className="test-badge-text">
        {passed ? t('테스트 통과', 'Tests passed') : t('테스트 실패', 'Tests failed')}
        {count}
      </span>
      <code className="test-badge-command">{badge.command}</code>
    </p>
  )
}
