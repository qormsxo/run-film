import type { JudgmentLabel, JudgmentType } from '../api/film'

export const TYPE_LABELS: Record<JudgmentType, string> = {
  REQUEST: '요청',
  CORRECTION: '수정 요청',
  VERIFICATION: '검증 요청',
  DECISION: '거절과 결정',
  DIRECTION_CHANGE: '방향 전환',
}

const SUBTYPE_LABELS: Record<string, string> = {
  'CORRECTION/BUG': '버그',
  'CORRECTION/PERFORMANCE': '성능',
  'CORRECTION/DESIGN': '설계',
  'CORRECTION/SECURITY': '보안',
  'CORRECTION/NAMING': '표현',
  'CORRECTION/UX': '화면',
  'CORRECTION/OTHER': '기타',
  'VERIFICATION/TEST': '테스트',
  'VERIFICATION/EDGE_CASE': '엣지 케이스',
  'VERIFICATION/RUN': '직접 실행',
  'DECISION/REJECT': '거절',
  'DECISION/CHOOSE': '선택',
  'DECISION/APPROVE': '승인',
  'REQUEST/DECOMPOSED': '나눠서 요청',
  'REQUEST/QUESTION': '질문',
}

export function subtypeLabel(type: JudgmentType, subtype: string | null): string | null {
  return subtype ? (SUBTYPE_LABELS[`${type}/${subtype}`] ?? null) : null
}

/** "수정 요청 · 버그" */
export function labelText(label: Pick<JudgmentLabel, 'type' | 'subtype'>): string {
  const sub = subtypeLabel(label.type, label.subtype)
  return sub ? `${TYPE_LABELS[label.type]} · ${sub}` : TYPE_LABELS[label.type]
}

/** 수정 요청 세부 유형 코드 → 이름 */
export function correctionKindLabel(kind: string): string {
  return SUBTYPE_LABELS[`CORRECTION/${kind}`] ?? kind
}

/** 판단 종류의 색을 정하는 CSS 클래스 */
export function typeClass(type: JudgmentType): string {
  return `t-${type.toLowerCase()}`
}

export function percent(ratio: number): string {
  return `${Math.round(ratio * 100)}%`
}

const CHANGE_LABELS: Record<string, string> = {
  ADDED: '추가',
  MODIFIED: '수정',
  DELETED: '삭제',
  RENAMED: '이동',
  COPIED: '복사',
  WRITE: '작성',
  EDIT: '편집',
}

export function changeLabel(change: string): string {
  return CHANGE_LABELS[change] ?? change
}

/** 75 → "1:15" */
export function clock(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds))
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
}

const dateTime = new Intl.DateTimeFormat('ko-KR', {
  month: 'long',
  day: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
})

const dateOnly = new Intl.DateTimeFormat('ko-KR', { year: 'numeric', month: 'long', day: 'numeric' })

export function when(iso: string): string {
  return dateTime.format(new Date(iso))
}

/** 작업 기간: 같은 날이면 "2026년 11월 30일 · 3시간", 아니면 "11월 28일 – 12월 2일" */
export function period(startedAt: string | null, endedAt: string | null): string | null {
  if (!startedAt || !endedAt) return null
  const start = new Date(startedAt)
  const end = new Date(endedAt)
  const hours = Math.round((end.getTime() - start.getTime()) / 3_600_000)
  if (start.toDateString() === end.toDateString()) {
    return `${dateOnly.format(start)} · ${hours < 1 ? '1시간 이내' : `약 ${hours}시간`}`
  }
  return `${dateOnly.format(start)} – ${dateOnly.format(end)}`
}

/** 긴 경로는 앞부분을 줄인다: "backend/src/main/java/dev/A.java" → "…/dev/A.java" */
export function shortPath(path: string, keep = 3): string {
  const parts = path.split('/')
  return parts.length <= keep ? path : `…/${parts.slice(-keep).join('/')}`
}
