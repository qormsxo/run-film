export type Lang = 'ko' | 'en'

/** 화면 언어는 주소로 정한다: /en 아래는 영어, 그 밖에는 한국어 */
export const lang: Lang = /^\/en(\/|$)/.test(window.location.pathname) ? 'en' : 'ko'

export function t<T>(ko: T, en: T): T {
  return lang === 'en' ? en : ko
}

/** "1 file", "3 files" */
export function count(n: number, word: string): string {
  return `${n} ${word}${n === 1 ? '' : 's'}`
}

export const homePath = t('/', '/en/')

export function filmPath(slug: string): string {
  return t('', '/en') + `/f/${slug}`
}

/** 서버가 준 공유 링크를 지금 화면 언어의 링크로 */
export function localizedShareUrl(url: string): string {
  return lang === 'en' ? url.replace(/\/f\/([^/]+)$/, '/en/f/$1') : url
}

/** 지금 화면의 다른 언어 주소 */
export function otherLanguagePath(): string {
  const path = window.location.pathname
  if (lang === 'en') return path.replace(/^\/en/, '') || '/'
  return path === '/' ? '/en/' : `/en${path}`
}
