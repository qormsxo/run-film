import { useCallback, useEffect, useRef, useState } from 'react'

export type Player = {
  index: number
  /** 지금 보여 주는 판단에서 지난 시간 (초) */
  elapsed: number
  playing: boolean
  ended: boolean
  toggle: () => void
  pause: () => void
  goTo: (index: number) => void
  next: () => void
  prev: () => void
}

/**
 * 판단마다 보여 줄 시간(초) 목록을 받아 순서대로 넘긴다.
 * requestAnimationFrame으로 시간을 재므로 탭이 가려지면 브라우저가 멈춰 주고,
 * 돌아왔을 때 한꺼번에 건너뛰지 않도록 프레임 간격을 250ms로 자른다.
 */
export function usePlayer(durations: number[], autoplay: boolean): Player {
  const [index, setIndex] = useState(0)
  const [elapsed, setElapsed] = useState(0)
  const [playing, setPlaying] = useState(autoplay && durations.length > 0)
  const [ended, setEnded] = useState(false)
  const elapsedRef = useRef(0)

  useEffect(() => {
    if (!playing || durations.length === 0) return
    let last = performance.now()
    let frame = 0
    const tick = (now: number) => {
      elapsedRef.current += Math.min(now - last, 250) / 1000
      last = now
      const duration = durations[index]
      if (elapsedRef.current >= duration) {
        if (index < durations.length - 1) {
          elapsedRef.current = 0
          setElapsed(0)
          setIndex(index + 1)
          return // index가 바뀌면 effect가 다시 시작한다
        }
        elapsedRef.current = duration
        setElapsed(duration)
        setPlaying(false)
        setEnded(true)
        return
      }
      setElapsed(elapsedRef.current)
      frame = requestAnimationFrame(tick)
    }
    frame = requestAnimationFrame(tick)
    return () => cancelAnimationFrame(frame)
  }, [playing, index, durations])

  const goTo = useCallback(
    (target: number) => {
      if (durations.length === 0) return
      const clamped = Math.max(0, Math.min(target, durations.length - 1))
      elapsedRef.current = 0
      setElapsed(0)
      setEnded(false)
      setIndex(clamped)
    },
    [durations.length],
  )

  const toggle = useCallback(() => {
    if (ended) {
      goTo(0)
      setPlaying(true)
      return
    }
    setPlaying((p) => !p)
  }, [ended, goTo])

  const pause = useCallback(() => setPlaying(false), [])
  const next = useCallback(() => goTo(index + 1), [goTo, index])
  const prev = useCallback(() => {
    // 앞부분이 아니면 먼저 지금 판단의 처음으로
    if (elapsedRef.current > 2) goTo(index)
    else goTo(index - 1)
  }, [goTo, index])

  return { index, elapsed, playing, ended, toggle, pause, goTo, next, prev }
}
