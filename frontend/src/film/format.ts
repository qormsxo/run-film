import { count, t } from '../i18n'
import type { Highlight, JudgmentLabel, JudgmentType } from '../api/film'

export const TYPE_LABELS: Record<JudgmentType, string> = {
  REQUEST: t('요청', 'Request'),
  CORRECTION: t('수정 요청', 'Correction'),
  VERIFICATION: t('검증 요청', 'Verification'),
  DECISION: t('거절과 결정', 'Rejection and decision'),
  DIRECTION_CHANGE: t('방향 전환', 'Change of direction'),
}

const SUBTYPE_LABELS: Record<string, string> = {
  'CORRECTION/BUG': t('버그', 'Bug'),
  'CORRECTION/PERFORMANCE': t('성능', 'Performance'),
  'CORRECTION/DESIGN': t('설계', 'Design'),
  'CORRECTION/SECURITY': t('보안', 'Security'),
  'CORRECTION/NAMING': t('표현', 'Wording'),
  'CORRECTION/UX': t('화면', 'UI'),
  'CORRECTION/OTHER': t('기타', 'Other'),
  'VERIFICATION/TEST': t('테스트', 'Tests'),
  'VERIFICATION/EDGE_CASE': t('엣지 케이스', 'Edge case'),
  'VERIFICATION/RUN': t('직접 실행', 'Manual run'),
  'DECISION/REJECT': t('거절', 'Rejected'),
  'DECISION/CHOOSE': t('선택', 'Chose'),
  'DECISION/APPROVE': t('승인', 'Approved'),
  'REQUEST/DECOMPOSED': t('나눠서 요청', 'Split into steps'),
  'REQUEST/QUESTION': t('질문', 'Question'),
}

export function subtypeLabel(type: JudgmentType, subtype: string | null): string | null {
  return subtype ? (SUBTYPE_LABELS[`${type}/${subtype}`] ?? null) : null
}

/** "수정 요청 · 버그" */
export function labelText(label: Pick<JudgmentLabel, 'type' | 'subtype'>): string {
  const sub = subtypeLabel(label.type, label.subtype)
  const type = TYPE_LABELS[label.type]
  if (!sub) return type
  // "거절과 결정 · 거절"처럼 같은 말이 겹치면 더 좁은 이름만 쓴다
  return type.toLowerCase().includes(sub.toLowerCase()) ? sub : `${type} · ${sub}`
}

/** 하이라이트 제목. 단계별 요약이 없는 필름의 제목은 서버가 한국어 유형 이름으로 주므로 화면 언어로 다시 만든다 */
export function headline(highlight: Highlight): string {
  return highlight.details.stage === undefined ? labelText(highlight.details.primary) : highlight.title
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
  ADDED: t('추가', 'Added'),
  MODIFIED: t('수정', 'Modified'),
  DELETED: t('삭제', 'Deleted'),
  RENAMED: t('이동', 'Moved'),
  COPIED: t('복사', 'Copied'),
  WRITE: t('작성', 'Written'),
  EDIT: t('편집', 'Edited'),
}

export function changeLabel(change: string): string {
  return CHANGE_LABELS[change] ?? change
}

/** 75 → "1:15" */
export function clock(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds))
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
}

const dateTime = new Intl.DateTimeFormat(t('ko-KR', 'en-US'), {
  month: 'long',
  day: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
})

const dateOnly = new Intl.DateTimeFormat(t('ko-KR', 'en-US'), { year: 'numeric', month: 'long', day: 'numeric' })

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
    const spent = hours < 1 ? t('1시간 이내', 'under an hour') : t(`약 ${hours}시간`, `about ${count(hours, 'hour')}`)
    return `${dateOnly.format(start)} · ${spent}`
  }
  return `${dateOnly.format(start)} – ${dateOnly.format(end)}`
}

/** 긴 경로는 앞부분을 줄인다: "backend/src/main/java/dev/A.java" → "…/dev/A.java" */
export function shortPath(path: string, keep = 3): string {
  const parts = path.split('/')
  return parts.length <= keep ? path : `…/${parts.slice(-keep).join('/')}`
}
