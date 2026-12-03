// Cloudflare Workers: 화면 파일을 내주고 /api 는 백엔드(Render)로 넘긴다.
// 로컬과 직접 운영하는 서버에서 nginx.conf.template 이 하는 일과 같으므로, 한쪽을 바꾸면 다른 쪽도 바꾼다.

const SECURITY_HEADERS = {
  'X-Content-Type-Options': 'nosniff',
  'Referrer-Policy': 'strict-origin-when-cross-origin',
  'X-Frame-Options': 'DENY',
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url)
    if (url.pathname.startsWith('/api/')) return proxy(request, url, env)
    if (url.pathname === '/robots.txt') return robots(url.origin)
    if (url.pathname === '/sitemap.xml') return sitemap(url.origin)
    if (url.pathname === '/en') return Response.redirect(`${url.origin}/en/${url.search}`, 301)
    return page(request, url, env)
  },

  // wrangler.jsonc의 cron이 부른다
  async scheduled(controller, env) {
    await keepAwake(env)
  },
}

// Render 무료 서버는 15분 동안 요청이 없으면 잠든다. 상태 확인은 DB도 조회하므로 Supabase의 미사용 정지도 늦춘다
async function keepAwake(env) {
  if (!env.BACKEND_URL) return
  try {
    const response = await fetch(new URL('/api/health', env.BACKEND_URL))
    if (!response.ok) console.warn(`상태 확인 실패: HTTP ${response.status}`)
  } catch (error) {
    console.warn(`상태 확인 실패: ${error.message}`)
  }
}

async function proxy(request, url, env) {
  if (!env.BACKEND_URL) return problem(502, '백엔드 주소(BACKEND_URL)가 설정되지 않았습니다.')
  // 누구나 올릴 수 있으므로 한 IP가 몰아 올리는 것만 막는다 (wrangler.jsonc의 ratelimits)
  if (request.method === 'POST' && url.pathname === '/api/films' && env.UPLOAD_LIMIT) {
    const { success } = await env.UPLOAD_LIMIT.limit({ key: request.headers.get('CF-Connecting-IP') ?? 'unknown' })
    if (!success) return problem(429, '업로드를 너무 자주 했습니다. 1분 뒤에 다시 시도하세요.')
  }
  const target = new URL(url.pathname + url.search, env.BACKEND_URL)
  const forwarded = new Request(target, request)
  forwarded.headers.set('X-Forwarded-Host', url.host)
  forwarded.headers.set('X-Forwarded-Proto', url.protocol.replace(':', ''))
  try {
    return await fetch(forwarded, { redirect: 'manual' })
  } catch {
    return problem(502, '서버에 연결하지 못했습니다. 잠시 후 다시 시도하세요.')
  }
}

async function page(request, url, env) {
  // 영어 화면의 모든 경로는 en/index.html 하나가 받는다
  const english = url.pathname.startsWith('/en/')
  const asset = await env.ASSETS.fetch(english ? new Request(new URL('/en/', url), request) : request)
  const type = asset.headers.get('Content-Type') ?? ''
  if (!type.includes('text/html') || asset.status !== 200) return asset

  const html = (await asset.text()).replaceAll('__SITE_URL__', url.origin)
  const headers = new Headers(asset.headers)
  headers.delete('Content-Length')
  headers.delete('ETag')
  headers.set('Cache-Control', 'no-cache')
  for (const [name, value] of Object.entries(SECURITY_HEADERS)) headers.set(name, value)
  if (url.pathname === '/' || url.pathname === '/en/') headers.set('Link', `<${url.origin}${url.pathname}>; rel="canonical"`)
  // 필름은 링크를 받은 사람만 보라고 만든 것이라 검색 결과에 올리지 않는다
  if (/^(\/en)?\/f\//.test(url.pathname)) headers.set('X-Robots-Tag', 'noindex, nofollow')
  return new Response(html, { status: 200, headers })
}

function robots(origin) {
  return new Response(`User-agent: *\nAllow: /\nDisallow: /api/\nSitemap: ${origin}/sitemap.xml\n`, {
    headers: { 'Content-Type': 'text/plain; charset=utf-8' },
  })
}

// 검색에 올릴 화면은 한국어와 영어 홈뿐이다
function sitemap(origin) {
  const alternates = [['ko', '/'], ['en', '/en/']]
    .map(([lang, path]) => `<xhtml:link rel="alternate" hreflang="${lang}" href="${origin}${path}"/>`)
    .join('')
  const urls = ['/', '/en/'].map((path) => `<url><loc>${origin}${path}</loc>${alternates}</url>`).join('')
  return new Response(
    `<?xml version="1.0" encoding="UTF-8"?><urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:xhtml="http://www.w3.org/1999/xhtml">${urls}</urlset>`,
    { headers: { 'Content-Type': 'application/xml; charset=utf-8' } },
  )
}

function problem(status, detail) {
  return Response.json(
    { title: '요청을 처리하지 못했습니다', status, detail },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}
