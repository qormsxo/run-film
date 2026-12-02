import { useEffect, useState } from 'react'
import { fetchHealth, type HealthResponse } from '../api/health'

type State =
  | { kind: 'loading' }
  | { kind: 'ok'; data: HealthResponse }
  | { kind: 'error'; message: string }

export function HomePage() {
  const [state, setState] = useState<State>({ kind: 'loading' })

  useEffect(() => {
    const controller = new AbortController()
    fetchHealth(controller.signal)
      .then((data) => setState({ kind: 'ok', data }))
      .catch((e: unknown) => {
        if (controller.signal.aborted) return
        setState({ kind: 'error', message: e instanceof Error ? e.message : String(e) })
      })
    return () => controller.abort()
  }, [])

  return (
    <main className="home">
      <h1>Run Film</h1>
      <p className="lead">AI 코딩 세션 로그를 2분짜리 메이킹 필름으로.</p>

      <section className="status">
        <h2>서버 상태</h2>
        {state.kind === 'loading' && <p>확인 중…</p>}
        {state.kind === 'error' && (
          <p className="down">백엔드에 연결할 수 없습니다 ({state.message})</p>
        )}
        {state.kind === 'ok' && (
          <dl>
            <dt>API</dt>
            <dd className={state.data.status === 'UP' ? 'up' : 'down'}>{state.data.status}</dd>
            <dt>Database</dt>
            <dd className={state.data.database === 'UP' ? 'up' : 'down'}>{state.data.database}</dd>
            <dt>확인 시각</dt>
            <dd>{new Date(state.data.checkedAt).toLocaleString()}</dd>
          </dl>
        )}
      </section>
    </main>
  )
}
