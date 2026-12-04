import { useEffect, useState } from 'react'
import { getJson } from '../lib/api.js'
import { fmt } from '../lib/format.js'
import AirportStatus from './AirportStatus.jsx'
import WatchButton from './WatchButton.jsx'
import ShareButton from './ShareButton.jsx'

const TYPE_LABEL = {
  large_airport: 'Large airport',
  medium_airport: 'Medium airport',
  small_airport: 'Small airfield',
  seaplane_base: 'Seaplane base',
}

/**
 * Airport details and the live aircraft within 30 nm, refreshed every 5 s.
 * watch(airport) returns the watch toggle for this airport (or null when nobody is signed in).
 */
export default function AirportPanel({ code, onClose, onSelectAircraft, watch }) {
  const [state, setState] = useState({ loading: true })

  useEffect(() => {
    let cancelled = false
    const controller = new AbortController()
    const load = async () => {
      try {
        const res = await getJson(`/api/v1/airports/${encodeURIComponent(code)}`, { signal: controller.signal })
        if (cancelled) return
        if (res.ok) setState({ data: res.data })
        else setState({ error: res.status === 404 ? 'Airport not found.' : res.data?.detail ?? 'Airport details unavailable.' })
      } catch {
        /* aborted */
      }
    }
    load()
    const t = setInterval(load, 5000)
    return () => {
      cancelled = true
      controller.abort()
      clearInterval(t)
    }
  }, [code])

  const a = state.data?.airport
  const live = state.data?.live
  return (
    <aside className="pointer-events-auto max-h-[calc(100vh-6rem)] w-96 max-w-[calc(100vw-1.5rem)] overflow-auto rounded-lg bg-white text-sm shadow-xl ring-1 ring-black/5">
      <header className="flex items-start justify-between gap-2 border-b border-gray-100 px-4 py-3">
        <div>
          <h2 className="text-lg leading-tight font-semibold text-gray-900">{a?.name ?? code}</h2>
          {a && (
            <p className="text-xs text-gray-500">
              {[a.iataCode, a.icaoCode].filter(Boolean).join(' · ')}
              {a.municipality ? ` · ${a.municipality}` : ''}
            </p>
          )}
        </div>
        <div className="flex items-start gap-1">
          <ShareButton airport={code} />
          {a && <WatchButton watch={watch?.(a)} />}
          <button type="button" onClick={onClose} className="rounded p-1 text-gray-400 hover:bg-gray-100 hover:text-gray-700" aria-label="Close airport">
            ✕
          </button>
        </div>
      </header>

      {state.loading && <p className="px-4 py-3 text-gray-500">Loading…</p>}
      {state.error && <p className="px-4 py-3 text-gray-500">{state.error}</p>}

      {a && <AirportStatus code={code} />}

      {a && (
        <>
          <dl className="grid grid-cols-2 gap-x-4 gap-y-1 px-4 py-2 text-xs">
            <dt className="text-gray-500">Type</dt>
            <dd className="text-right text-gray-900">{TYPE_LABEL[a.type] ?? a.type}</dd>
            <dt className="text-gray-500">Elevation</dt>
            <dd className="text-right text-gray-900">{a.elevationFt == null ? '—' : `${a.elevationFt.toLocaleString('en-IN')} ft`}</dd>
            <dt className="text-gray-500">Scheduled flights</dt>
            <dd className="text-right text-gray-900">{a.scheduledService ? 'Yes' : 'No'}</dd>
          </dl>

          <div className="border-t border-gray-100 px-4 py-2">
            <p className="font-medium text-gray-900">
              {live.aircraft} aircraft within {live.radiusNm} nm
              <span className="font-normal text-gray-500"> · {live.airborne} airborne, {live.onGround} on ground</span>
            </p>
            {live.closest.length > 0 && (
              <ul className="mt-1 max-h-60 overflow-auto">
                {live.closest.map(({ aircraft: c, distanceNm }) => (
                  <li key={c.icao24}>
                    <button
                      type="button"
                      onClick={() => onSelectAircraft(c)}
                      className="flex w-full justify-between rounded px-1 py-1 text-left text-xs hover:bg-sky-50"
                    >
                      <span className="font-medium text-gray-900">{c.callsign ?? c.icao24}</span>
                      <span className="text-gray-500">
                        {fmt.altitude(c)} · {distanceNm} nm
                      </span>
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </div>
          <p className="rounded-b-lg px-4 pb-3 text-[11px] text-gray-400">
            {state.data.attribution}. Live counts come from the current aircraft feed.
          </p>
        </>
      )}
    </aside>
  )
}
