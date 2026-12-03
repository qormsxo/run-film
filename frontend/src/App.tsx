import { FilmPage } from './pages/FilmPage'
import { HomePage } from './pages/HomePage'

/** 화면이 둘뿐이라 라우터 라이브러리 없이 경로로 고른다. /f/{slug} 는 공유 링크로 여는 필름 화면. */
const FILM_PATH = /^(?:\/en)?\/f\/([A-Za-z0-9]+)\/?$/

export default function App() {
  const match = FILM_PATH.exec(window.location.pathname)
  if (match) {
    return <FilmPage slug={match[1]} />
  }
  return <HomePage />
}
