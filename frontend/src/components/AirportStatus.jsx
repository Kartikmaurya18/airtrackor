import { useEffect, useState } from 'react'
import { getJson } from '../lib/api.js'

const LEVEL = {
  NORMAL: { label: 'Normal', chip: 'bg-emerald-100 text-emerald-800', box: 'bg-emerald-50' },
  BUSY: { label: 'Busy', chip: 'bg-amber-100 text-amber-900', box: 'bg-amber-50' },
  DELAYS_LIKELY: { label: 'Delays likely', chip: 'bg-red-100 text-red-800', box: 'bg-red-50' },
  NO_DATA: { label: 'Not enough data', chip: 'bg-gray-200 text-gray-700', box: 'bg-gray-50' },
}

const minutesAgo = (iso) => {
  const m = Math.round((Date.now() - Date.parse(iso)) / 60000)
  return m <= 1 ? 'just now' : `${m} min ago`
}

function Stat({ label, value, hint }) {
  return (
    <div title={hint}>
      <dt className="text-[11px] text-gray-500">{label}</dt>
      <dd className="text-sm font-semibold text-gray-900">{value}</dd>
    </div>
  )
}

/**
 * "How is this airport right now?" Estimated from live positions plus the airport's weather report
 * (GET /api/v1/airports/{code}/status). Not official.
 */
export default function AirportStatus({ code }) {
  const [state, setState] = useState({ loading: true })

  useEffect(() => {
    let cancelled = false
    const controller = new AbortController()
    const load = async () => {
      try {
        const res = await getJson(`/api/v1/airports/${encodeURIComponent(code)}/status`, { signal: controller.signal })
        if (!cancelled) setState(res.ok ? { data: res.data } : { error: res.data?.detail ?? 'Status unavailable.' })
      } catch {
        /* aborted */
      }
    }
    load()
    const t = setInterval(load, 10_000)
    return () => {
      cancelled = true
      controller.abort()
      clearInterval(t)
    }
  }, [code])

  if (state.loading) return <p className="px-4 py-2 text-xs text-gray-400">Working out airport status…</p>
  if (state.error) return <p className="px-4 py-2 text-xs text-gray-500">{state.error}</p>

  const s = state.data
  const level = LEVEL[s.level] ?? LEVEL.NO_DATA
  const w = s.weather
  const m = s.last15Minutes
  return (
    <section aria-label="Airport status" className="border-b border-gray-100">
      <div className={`px-4 py-2 ${level.box}`}>
        <span className={`rounded px-1.5 py-0.5 text-[11px] font-semibold tracking-wide uppercase ${level.chip}`}>
          {level.label}
        </span>
        <p className="mt-1 text-sm text-gray-900">{s.headline}</p>
      </div>

      {s.level !== 'NO_DATA' && (
        <dl className="grid grid-cols-3 gap-x-3 gap-y-2 px-4 py-2">
          <Stat label="Runway in use" value={s.runwayInUse ?? '—'} hint="From aircraft lined up with a runway" />
          <Stat
            label="Holding"
            value={s.holding.count ? `${s.holding.count} · ${s.holding.longestMinutes} min` : '0'}
            hint="Aircraft circling near the airport, and the longest time so far"
          />
          <Stat label="Inbound / out" value={`${s.inbound} / ${s.outbound}`} hint="Arriving within 40 nm / departing within 30 nm" />
          <Stat label={`Arrivals (${m.windowMinutes} min)`} value={m.arrivals} />
          <Stat label={`Departures (${m.windowMinutes} min)`} value={m.departures} />
          <Stat label="Go-arounds" value={m.goArounds} hint="Approaches abandoned in the last 15 minutes" />
        </dl>
      )}

      {s.holding.aircraft.length > 0 && (
        <ul className="px-4 pb-2 text-xs text-gray-600">
          {s.holding.aircraft.slice(0, 6).map((h) => (
            <li key={h.icao24} className="flex justify-between">
              <span>{h.callsign ?? h.icao24}</span>
              <span>
                holding {h.minutes} min · {h.altitudeFt?.toLocaleString('en-IN') ?? '—'} ft · {h.distanceNm} nm
              </span>
            </li>
          ))}
        </ul>
      )}

      {w ? (
        <div className={`px-4 py-2 text-xs ${w.lowVisibility ? 'bg-amber-50' : ''}`}>
          <p className="text-gray-900">
            <span className="font-medium">Weather</span>
            {w.flightCategory && <span className="ml-1 rounded bg-gray-100 px-1 text-[10px] text-gray-700">{w.flightCategory}</span>}
            {w.lowVisibility && <span className="ml-1 font-medium text-amber-800">Low visibility</span>}
            <span className="text-gray-400"> · observed {w.observed ? minutesAgo(w.observed) : '—'}</span>
          </p>
          <p className="text-gray-700">{w.summary}</p>
          <p className="mt-0.5 font-mono text-[10px] break-all text-gray-400">{w.raw}</p>
        </div>
      ) : (
        <p className="px-4 py-2 text-xs text-gray-400">No weather report available.</p>
      )}

      {s.notes.map((n) => (
        <p key={n} className="px-4 pb-1 text-[11px] text-violet-700">
          {n}
        </p>
      ))}
      <p className="px-4 pb-2 text-[11px] text-gray-400">{s.method}</p>
    </section>
  )
}
