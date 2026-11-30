import { SPEEDS } from '../live/playbackFeed.js'

const IST = new Intl.DateTimeFormat('en-IN', {
  timeZone: 'Asia/Kolkata',
  day: 'numeric',
  month: 'short',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hourCycle: 'h23',
})
export const formatIst = (ms) => (ms == null ? '–' : `${IST.format(new Date(ms))} IST`)

const STEP_MS = 10 * 60_000

/** Playback controls: play/pause, time slider over everything recorded, speed, and back to live. */
export default function PlaybackBar({ playback: pb, controls, onExit }) {
  let body
  if (!pb || !pb.ready) {
    body = <p className="text-sm text-gray-600">Loading recordings…</p>
  } else if (pb.disabled) {
    body = (
      <p className="text-sm text-gray-700">
        Playback needs a database, and this server runs without one. See docs/deploy-render.md, &ldquo;Playback with
        Neon&rdquo;.
      </p>
    )
  } else if (pb.oldest == null) {
    body = (
      <p className="text-sm text-gray-700">
        Nothing recorded yet.{' '}
        {pb.recording === false ? pb.note : 'Recording has started; come back in a few minutes.'}
      </p>
    )
  } else {
    const t = pb.time ?? pb.oldest
    body = (
      <>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={pb.playing ? controls.pause : controls.play}
            className="h-8 w-8 shrink-0 rounded-full bg-gray-900 text-white hover:bg-gray-700"
            aria-label={pb.playing ? 'Pause' : 'Play'}
          >
            {pb.playing ? '❚❚' : '▶'}
          </button>
          <button type="button" onClick={() => controls.seek(t - STEP_MS)} className="rounded px-1.5 py-1 text-xs text-gray-600 hover:bg-gray-100" aria-label="Back 10 minutes">
            −10 min
          </button>
          <input
            type="range"
            min={pb.oldest}
            max={pb.newest}
            step={10_000}
            value={Math.min(Math.max(t, pb.oldest), pb.newest)}
            onChange={(e) => controls.seek(Number(e.target.value))}
            className="min-w-0 flex-1 accent-amber-500"
            aria-label="Playback time"
          />
          <button type="button" onClick={() => controls.seek(t + STEP_MS)} className="rounded px-1.5 py-1 text-xs text-gray-600 hover:bg-gray-100" aria-label="Forward 10 minutes">
            +10 min
          </button>
          <select
            value={pb.speed}
            onChange={(e) => controls.setSpeed(Number(e.target.value))}
            className="rounded border border-gray-300 bg-white px-1 py-0.5 text-xs"
            aria-label="Playback speed"
          >
            {SPEEDS.map((s) => (
              <option key={s} value={s}>
                {s}×
              </option>
            ))}
          </select>
        </div>
        <div className="mt-1 flex flex-wrap items-center justify-between gap-x-3 text-[11px] text-gray-500">
          <span>{formatIst(pb.oldest)}</span>
          <span className="font-semibold text-gray-900" data-testid="playback-time">
            {formatIst(t)}
            {pb.loading && <span className="ml-1 font-normal text-gray-400">loading…</span>}
          </span>
          <span>{formatIst(pb.newest)}</span>
        </div>
        {pb.error && <p className="mt-1 text-xs text-red-700">{pb.error}</p>}
        {pb.recording === false && <p className="mt-1 text-xs text-amber-800">{pb.note} Showing earlier recordings only.</p>}
      </>
    )
  }

  return (
    <div className="pointer-events-auto w-full max-w-3xl rounded-lg bg-white/95 px-3 py-2 shadow-xl ring-1 ring-black/10">
      <div className="mb-1 flex items-center justify-between">
        <span className="text-xs font-semibold tracking-wide text-amber-700">PLAYBACK</span>
        <button type="button" onClick={onExit} className="rounded bg-sky-700 px-2 py-0.5 text-xs font-medium text-white hover:bg-sky-600">
          Back to live
        </button>
      </div>
      {body}
    </div>
  )
}
