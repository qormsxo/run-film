import type { TestBadge } from '../api/film'

/** 이 장면 시점까지의 마지막 테스트 결과. 색은 통과/실패라는 실제 상태에만 쓴다. */
export function TestResultBadge({ badge }: { badge?: TestBadge }) {
  if (!badge) {
    return <p className="test-badge test-badge--none">이 시점까지 테스트 실행 기록 없음</p>
  }
  const passed = badge.status === 'PASSED'
  let count = ''
  if (badge.total != null) {
    count = passed ? ` · ${badge.total}개` : ` · ${badge.failed ?? '?'}/${badge.total}개 실패`
  }
  return (
    <p className={`test-badge ${passed ? 'test-badge--pass' : 'test-badge--fail'}`}>
      <span className="test-badge-mark" aria-hidden="true">
        {passed ? '✓' : '✕'}
      </span>
      <span className="test-badge-text">
        {passed ? '테스트 통과' : '테스트 실패'}
        {count}
      </span>
      <code className="test-badge-command">{badge.command}</code>
    </p>
  )
}
