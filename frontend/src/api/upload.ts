import { lang, t } from '../i18n'
export type UploadOptions = {
  tokenRequired: boolean
  maxSessionFiles: number
  maxSessionLogMb: number
  maxTotalMb: number
  maxBundleMb: number
  formats: string[]
  /** AI 요약을 맡는 곳. 꺼져 있으면 없다 */
  aiProvider?: string | null
}

export type CreatedFilm = {
  filmId: number
  slug: string
  editToken: string
  jobId: number
  statusUrl: string
  shareUrl: string
  apiUrl: string
}

export type JobStatus = {
  jobId: number
  filmId: number
  status: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED'
  step: string
  progress: number
  error: string | null
  shareUrl: string
}

/** 서버가 돌려주는 RFC 9457 오류의 detail. 없으면 HTTP 상태로 설명한다. */
export class UploadError extends Error {}

export async function fetchUploadOptions(signal?: AbortSignal): Promise<UploadOptions> {
  const res = await fetch('/api/films/options', { signal })
  if (!res.ok) throw new Error(`HTTP ${res.status}`)
  return res.json()
}

export type UploadInput = {
  title: string
  description: string
  sessionLogs: File[]
  repoBundle: File | null
  uploadToken: string
  aiSummary: boolean
}

/**
 * 업로드 진행률을 보여 주려고 fetch 대신 XMLHttpRequest를 쓴다 (fetch는 올리는 쪽 진행률을 알려 주지 않는다).
 * @param onProgress 0~1
 */
export function uploadFilm(input: UploadInput, onProgress: (ratio: number) => void): Promise<CreatedFilm> {
  const form = new FormData()
  form.append('title', input.title)
  if (input.description) form.append('description', input.description)
  if (input.aiSummary) form.append('aiSummary', 'true')
  form.append('lang', lang)
  for (const file of input.sessionLogs) form.append('sessionLogs', file)
  if (input.repoBundle) form.append('repoBundle', input.repoBundle)

  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest()
    xhr.open('POST', '/api/films')
    if (input.uploadToken) xhr.setRequestHeader('X-Upload-Token', input.uploadToken)
    xhr.upload.onprogress = (e) => {
      if (e.lengthComputable) onProgress(e.loaded / e.total)
    }
    xhr.onload = () => {
      if (xhr.status === 202) {
        resolve(JSON.parse(xhr.responseText) as CreatedFilm)
        return
      }
      reject(new UploadError(errorMessage(xhr.status, xhr.responseText)))
    }
    xhr.onerror = () =>
      reject(new UploadError(t('서버에 연결하지 못했습니다. 네트워크를 확인하고 다시 시도하세요.', 'Could not reach the server. Check your network and try again.')))
    xhr.send(form)
  })
}

function errorMessage(status: number, body: string): string {
  try {
    const problem = JSON.parse(body) as { detail?: string }
    // 서버의 설명은 한국어라 영어 화면에서는 상태 코드로 설명한다
    if (problem.detail && lang === 'ko') return problem.detail
  } catch {
    // 본문이 JSON이 아니면 상태 코드로 설명한다 (nginx·Cloudflare가 먼저 막은 경우)
  }
  switch (status) {
    case 401:
      return t('업로드 토큰이 없거나 틀렸습니다.', 'The upload token is missing or wrong.')
    case 413:
      return t('파일이 너무 큽니다. 오래된 세션 로그를 빼고 다시 올리세요.', 'The files are too large. Remove older session logs and try again.')
    case 429:
      return t('잠시 후 다시 시도하세요. 1분에 올릴 수 있는 횟수를 넘었습니다.', 'Too many uploads in a minute. Try again shortly.')
    default:
      return t(`업로드에 실패했습니다 (HTTP ${status}).`, `Upload failed (HTTP ${status}). Check your files and title.`)
  }
}

export async function fetchJob(created: CreatedFilm, signal?: AbortSignal): Promise<JobStatus> {
  const res = await fetch(created.statusUrl, { headers: { 'X-Edit-Token': created.editToken }, signal })
  if (!res.ok) throw new Error(`HTTP ${res.status}`)
  return res.json()
}
