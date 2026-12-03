import { useCallback, useEffect, useMemo, useState } from 'react'
import { fetchFilm, FilmNotFoundError, type PublicFilm } from '../api/film'
import { FilmSummary } from '../film/FilmSummary'
import { FilmStrip } from '../film/FilmStrip'
import { FlowList } from '../film/FlowList'
import { StageList } from '../film/StageList'
import { Stage } from '../film/Stage'
import { usePlayer } from '../film/usePlayer'
import { headline } from '../film/format'
import { count, homePath, otherLanguagePath, t } from '../i18n'
import '../film/film.css'

type Load =
  | { kind: 'loading' }
  | { kind: 'not-found' }
  | { kind: 'error'; retry: () => void }
  | { kind: 'loaded'; film: PublicFilm }

const POLL_MS = 3000
/** 이만큼 지나도 답이 없으면 잠든 서버를 깨우는 중이라고 알린다 (무료 호스팅) */
const WAKE_NOTICE_MS = 4000

export function FilmPage({ slug }: { slug: string }) {
  const [load, setLoad] = useState<Load>({ kind: 'loading' })
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    let timer: number | undefined
    const run = () => {
      fetchFilm(slug, controller.signal)
        .then((film) => {
          setLoad({ kind: 'loaded', film })
          if (film.status === 'ANALYZING') {
            timer = window.setTimeout(run, POLL_MS) // 분석이 끝나면 자동으로 열린다
          }
        })
        .catch((e: unknown) => {
          if (controller.signal.aborted) return
          if (e instanceof FilmNotFoundError) setLoad({ kind: 'not-found' })
          else setLoad({ kind: 'error', retry: () => setAttempt((a) => a + 1) })
        })
    }
    run()
    return () => {
      controller.abort()
      window.clearTimeout(timer)
    }
  }, [slug, attempt])

  useEffect(() => {
    document.title = load.kind === 'loaded' ? `${load.film.title} · Run Film` : 'Run Film'
  }, [load])

  if (load.kind === 'loading') {
    return <LoadingNotice />
  }
  if (load.kind === 'not-found') {
    return (
      <Notice title={t('이 링크의 필름을 찾을 수 없습니다', 'No film at this link')}>
        {t('주소가 정확한지 확인하세요. 작성자가 필름을 지웠거나 비공개로 바꿨을 수도 있습니다.', 'Check the address. The author may have removed the film or made it private.')}
      </Notice>
    )
  }
  if (load.kind === 'error') {
    return (
      <Notice title={t('서버에 연결하지 못했습니다', 'Could not reach the server')}>
        {t('잠시 후 다시 시도하세요.', 'Try again shortly.')}{' '}
        <button type="button" className="text-button" onClick={load.retry}>
          {t('다시 불러오기', 'Reload')}
        </button>
      </Notice>
    )
  }

  const { film } = load
  if (film.status === 'ANALYZING') {
    return (
      <Notice title={t(`"${film.title}" 필름을 만드는 중입니다`, `Making the film "${film.title}"`)}>
        {t('세션 로그와 커밋에서 사용자의 판단을 골라내고 있습니다. 끝나면 이 화면이 자동으로 바뀝니다.', "Picking the developer's judgments out of the session logs and commits. This page updates when it is done.")}
      </Notice>
    )
  }
  if (film.status === 'FAILED') {
    return (
      <Notice title={t('이 필름은 만들어지지 못했습니다', 'This film could not be made')}>
        {t('분석 중 오류가 났습니다. 작성자에게 로그를 다시 올려 달라고 요청하세요.', 'The analysis failed. Ask the author to upload the logs again.')}
      </Notice>
    )
  }
  return <ReadyFilm film={film} />
}

function ReadyFilm({ film }: { film: PublicFilm }) {
  const durations = useMemo(() => film.highlights.map((h) => h.durationSeconds), [film.highlights])
  const player = usePlayer(durations, true)
  const { toggle, next, prev, goTo } = player

  const onKey = useCallback(
    (e: KeyboardEvent) => {
      if (e.altKey || e.ctrlKey || e.metaKey) return
      // 버튼·입력란에 포커스가 있을 때 Space는 그 요소의 기본 동작에 맡긴다
      const target = e.target
      if (
        e.key === ' ' &&
        target instanceof Element &&
        target.closest('input, textarea, select, button, [contenteditable]')
      ) {
        return
      }
      if (e.key === ' ' || e.key === 'k') {
        e.preventDefault()
        toggle()
      } else if (e.key === 'ArrowRight') {
        next()
      } else if (e.key === 'ArrowLeft') {
        prev()
      } else if (e.key === 'Home') {
        goTo(0)
      }
    },
    [toggle, next, prev, goTo],
  )

  useEffect(() => {
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onKey])

  const story = film.stats.story
  const current = film.highlights[player.index]

  return (
    <main className="film">
      <FilmSummary film={film} />
      {film.highlights.length === 0 ? (
        <section className="stage stage--empty">
          <p>
            {t(
              '보여 줄 사용자 메시지를 찾지 못했습니다. 세션 로그에 사용자가 AI에게 보낸 메시지가 있어야 필름이 만들어집니다.',
              'No developer messages to show. A film needs messages the developer sent to the AI.',
            )}
          </p>
        </section>
      ) : (
        <>
          {!story && <FilmStrip turns={film.turns ?? []} highlights={film.highlights} index={player.index} onSelect={goTo} />}
          <Stage highlights={film.highlights} totalSeconds={film.totalSeconds} story={story} player={player} />
          <p className="visually-hidden" aria-live="polite">
            {t('판단', 'Judgment')} {player.index + 1} / {film.highlights.length}: {headline(current)}
          </p>
          {story ? (
            <StageList story={story} highlights={film.highlights} index={player.index} onSelect={goTo} />
          ) : (
            <FlowList turns={film.turns ?? []} highlights={film.highlights} index={player.index} onSelect={goTo} />
          )}
        </>
      )}
      <footer className="film-footer">
        <p>
          {story
            ? t(
                '단계와 문장은 AI가 세션 로그를 읽고 요약한 것이라 틀릴 수 있습니다. 판단 종류는 규칙으로 나눴고, 바뀐 파일·테스트·커밋은 로그와 git 기록에서 가져왔습니다.',
                'Stages and sentences are AI summaries of the session logs and may be wrong. Judgment kinds come from rules; files, tests and commits come from the logs and git history.',
              )
            : t(
                'AI 코딩 세션 로그와 git 기록을 규칙으로 분석해 만든 필름입니다. 분류마다 근거가 된 표현을 함께 보여 줍니다.',
                'This film was made by analyzing AI coding session logs and git history with rules. Each label shows the wording behind it.',
              )}
          {film.stats.maskedSecrets
            ? t(
                ` API 키·비밀번호 같은 민감 정보 ${film.stats.maskedSecrets}건은 가려져 있습니다.`,
                ` ${count(film.stats.maskedSecrets, 'secret')} such as API keys or passwords ${film.stats.maskedSecrets === 1 ? 'is' : 'are'} masked.`,
              )
            : ''}
        </p>
        <p>
          <a href={homePath}>{t('내 로그로 필름 만들기', 'Make a film from my logs')}</a>
          {' · '}
          <a href={otherLanguagePath()} lang={t('en', 'ko')}>
            {t('English', '한국어')}
          </a>
        </p>
      </footer>
    </main>
  )
}

function LoadingNotice() {
  const [slow, setSlow] = useState(false)
  useEffect(() => {
    const timer = window.setTimeout(() => setSlow(true), WAKE_NOTICE_MS)
    return () => window.clearTimeout(timer)
  }, [])
  return (
    <Notice title={t('필름을 불러오는 중입니다', 'Loading the film')}>
      {slow ? t('잠든 서버를 깨우는 중입니다. 1분 넘게 걸릴 수 있으니 창을 닫지 말고 기다려 주세요.', 'Waking the sleeping server. This can take over a minute; keep this window open.') : undefined}
    </Notice>
  )
}

function Notice({ title, children }: { title: string; children?: React.ReactNode }) {
  return (
    <main className="film film--notice">
      <p className="wordmark">{t('Run Film · AI와 일한 기록', 'Run Film · How I worked with AI')}</p>
      <h1>{title}</h1>
      {children && <p className="notice-body">{children}</p>}
    </main>
  )
}
