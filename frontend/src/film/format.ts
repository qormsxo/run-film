import type { Highlight } from '../api/film'

export function kindLabel(h: Highlight): string {
  switch (h.kind) {
    case 'API_CREATED':
      return h.details.first ? '첫 API' : 'API 추가'
    case 'TEST_RED_TO_GREEN':
      return '테스트 통과'
    case 'LARGE_REFACTOR':
      return '리팩터링'
    case 'NEW_MODULE':
      return '새 모듈'
    case 'ERROR_RESOLVED':
      return '에러 해결'
  }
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
