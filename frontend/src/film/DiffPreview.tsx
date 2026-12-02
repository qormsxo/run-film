import type { DiffSummary } from '../api/film'
import { changeLabel, shortPath } from './format'

function lineClass(line: string): string {
  if (line.startsWith('+')) return 'diff-line diff-line--add'
  if (line.startsWith('-')) return 'diff-line diff-line--del'
  return 'diff-line'
}

/** 사용자 요구 뒤에 AI가 바꾼 코드: 파일 목록과 짧은 diff 조각 */
export function DiffPreview({ diff }: { diff: DiffSummary }) {
  if (diff.filesChanged === 0) {
    return <p className="diff-empty">이 뒤로 AI가 바꾼 코드가 없습니다.</p>
  }
  return (
    <div className="diff">
      <p className="diff-summary">
        파일 {diff.filesChanged}개 · <span className="diff-add">+{diff.insertions}</span>{' '}
        <span className="diff-del">−{diff.deletions}</span>
        {diff.approximate && (
          <span className="diff-approx" title="커밋이 아니라 AI 세션의 파일 쓰기·수정에서 계산한 값">
            {' '}
            · 세션 기록 기준 추정치
          </span>
        )}
      </p>
      <ul className="diff-files">
        {diff.topFiles.map((f) => (
          <li key={f.path}>
            <span className="diff-change">{changeLabel(f.change)}</span>
            <span className="diff-path" title={f.path}>
              {shortPath(f.path)}
            </span>
            <span className="diff-counts">
              <span className="diff-add">+{f.insertions}</span> <span className="diff-del">−{f.deletions}</span>
            </span>
          </li>
        ))}
      </ul>
      {diff.excerpt && (
        <pre className="diff-code" aria-label="diff 미리보기">
          <code>
            {diff.excerpt.split('\n').map((line, i) => (
              <span key={i} className={lineClass(line)}>
                {line || ' '}
                {'\n'}
              </span>
            ))}
          </code>
        </pre>
      )}
    </div>
  )
}
