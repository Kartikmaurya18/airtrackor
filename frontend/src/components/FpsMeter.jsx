import { useEffect, useState } from 'react'

/** Frames per second over the last second, plus the slowest frame. Benchmark mode only. */
export default function FpsMeter() {
  const [stats, setStats] = useState({ fps: 0, worstMs: 0 })
  useEffect(() => {
    let frames = 0
    let worst = 0
    let last = performance.now()
    let windowStart = last
    let raf = 0
    const loop = (t) => {
      frames++
      worst = Math.max(worst, t - last)
      last = t
      if (t - windowStart >= 1000) {
        setStats({ fps: Math.round((frames * 1000) / (t - windowStart)), worstMs: Math.round(worst) })
        frames = 0
        worst = 0
        windowStart = t
      }
      raf = requestAnimationFrame(loop)
    }
    raf = requestAnimationFrame(loop)
    return () => cancelAnimationFrame(raf)
  }, [])
  const ok = stats.fps >= 30
  return (
    <div className="pointer-events-auto rounded-lg bg-gray-900/90 px-3 py-2 font-mono text-xs text-white shadow-lg">
      <span className={ok ? 'text-emerald-400' : 'text-red-400'}>{stats.fps} fps</span>
      <span className="text-gray-400"> · worst frame {stats.worstMs} ms · target ≥ 30 fps</span>
    </div>
  )
}
