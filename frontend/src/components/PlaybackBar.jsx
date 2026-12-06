import { useEffect, useState } from 'react'
import { SPEEDS } from '../live/playbackFeed.js'
import { istInputToMs, msToIstInput } from '../lib/istTime.js'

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
const PRESETS = [
  ['Last 15 min', 15 * 60_000],
  ['Last hour', 60 * 60_000],
  ['Whole recording', null],
]

/** Choose the part of the recording to play: two date-time boxes (IST) and quick choices. */
function RangePicker({ pb, controls }) {
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [problem, setProblem] = useState(null)
  // Follow the effective range (e.g. after a preset, or as new recordings arrive) unless the user is typing.
  useEffect(() => {
    setFrom(msToIstInput(pb.windowStart))
    setTo(msToIstInput(pb.windowEnd))
  }, [pb.windowStart, pb.windowEnd])

  const apply = (start, end) => setProblem(controls.setWindow(start, end))
  // A quick choice also resets the boxes (they may hold text that was refused, and the range may not have changed).
  const preset = (start, end) => {
    apply(start, end)
    setFrom(msToIstInput(start ?? pb.oldest))
    setTo(msToIstInput(end ?? pb.newest))
  }
  const onCommit = () => {
    const s = istInputToMs(from)
    const e = istInputToMs(to)
    if (s == null || e == null) {
      setProblem('Enter both a start and an end.')
      return
    }
    apply(s, e)
  }
  return (
    <div className="mt-2 flex flex-wrap items-center gap-x-3 gap-y-1 border-t border-gray-100 pt-2 text-xs text-gray-700" data-testid="range-picker">
      <label className="flex items-center gap-1">
        From
        <input type="datetime-local" value={from} min={msToIstInput(pb.oldest)} max={msToIstInput(pb.newest)}
          onChange={(e) => setFrom(e.target.value)} onBlur={onCommit} className="rounded border border-gray-300 px-1 py-0.5" aria-label="Range start (IST)" />
      </label>
      <label className="flex items-center gap-1">
        To
        <input type="datetime-local" value={to} min={msToIstInput(pb.oldest)} max={msToIstInput(pb.newest)}
          onChange={(e) => setTo(e.target.value)} onBlur={onCommit} className="rounded border border-gray-300 px-1 py-0.5" aria-label="Range end (IST)" />
      </label>
      <span className="text-gray-400">IST</span>
      {PRESETS.map(([label, ms]) => (
        <button key={label} type="button" onClick={() => preset(ms == null ? null : pb.newest - ms, ms == null ? null : pb.newest)}
          className="rounded px-1.5 py-0.5 text-gray-600 ring-1 ring-gray-300 hover:bg-gray-100">
          {label}
        </button>
      ))}
      {problem && <span className="text-red-700" role="alert">{problem}</span>}
    </div>
  )
}

/** Replay only the selected aircraft (with its trail), or keep the whole map. */
function AircraftFocus({ pb, selectedId, selectedLabel, controls }) {
  if (!selectedId) {
    return <p className="mt-1 text-[11px] text-gray-400">Select an aircraft on the map to see its trail up to this moment, or to replay it on its own.</p>
  }
  return (
    <label className="mt-1 flex flex-wrap items-center gap-2 text-xs text-gray-700">
      <input type="checkbox" checked={pb.focus} disabled={!pb.trackedLoaded} onChange={(e) => controls.setFocus(e.target.checked)} />
      Show only {selectedLabel ?? selectedId.toUpperCase()}
      {!pb.trackedLoaded && <span className="text-gray-400">loading its recorded track…</span>}
      {pb.trackedLoaded && !pb.trail?.length && <span className="text-amber-700">no recorded positions for it up to this moment</span>}
    </label>
  )
}

/** Playback controls: play/pause, time slider over everything recorded, speed, and back to live. */
export default function PlaybackBar({ playback: pb, controls, onExit, selectedId = null, selectedLabel = null }) {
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
            onClick={pb.playing && pb.direction < 0 ? controls.pause : controls.rewind}
            aria-label="Rewind"
            aria-pressed={pb.playing && pb.direction < 0}
            title="Play backwards"
            className={`h-8 w-8 shrink-0 rounded-full ring-1 ${pb.playing && pb.direction < 0 ? 'bg-amber-500 text-white ring-amber-500' : 'text-gray-700 ring-gray-300 hover:bg-gray-100'}`}
          >
            ◀◀
          </button>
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
            min={pb.windowStart ?? pb.oldest}
            max={pb.windowEnd ?? pb.newest}
            step={10_000}
            value={Math.min(Math.max(t, pb.windowStart ?? pb.oldest), pb.windowEnd ?? pb.newest)}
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
          <span>{formatIst(pb.windowStart ?? pb.oldest)}</span>
          <span className="font-semibold text-gray-900" data-testid="playback-time">
            {formatIst(t)}
            {pb.loading && <span className="ml-1 font-normal text-gray-400">loading…</span>}
          </span>
          <span>{formatIst(pb.windowEnd ?? pb.newest)}</span>
        </div>
        <RangePicker pb={pb} controls={controls} />
        <AircraftFocus pb={pb} selectedId={selectedId} selectedLabel={selectedLabel} controls={controls} />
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
