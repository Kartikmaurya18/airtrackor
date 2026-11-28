import { useEffect, useRef, useState } from 'react'
import { getJson } from '../lib/api.js'

/**
 * One box for aircraft (callsign, ICAO24, registration among current aircraft) and airports (code, name,
 * city). Airports only appear when the backend has the database enabled.
 */
export default function SearchBox({ onPickAircraft, onPickAirport, disabled }) {
  const [query, setQuery] = useState('')
  const [results, setResults] = useState({ aircraft: [], airports: [] })
  const [open, setOpen] = useState(false)
  const [error, setError] = useState(null)
  const boxRef = useRef(null)

  useEffect(() => {
    const q = query.trim()
    if (q.length < 2 || disabled) {
      setResults({ aircraft: [], airports: [] })
      setError(null)
      return
    }
    const controller = new AbortController()
    const t = setTimeout(async () => {
      try {
        const enc = encodeURIComponent(q)
        const [ac, ap] = await Promise.all([
          getJson(`/api/v1/aircraft?q=${enc}&limit=6`, { signal: controller.signal }),
          getJson(`/api/v1/airports?q=${enc}&limit=5`, { signal: controller.signal }),
        ])
        if (!ac.ok && !ap.ok) throw new Error(`Search failed (HTTP ${ac.status})`)
        setResults({ aircraft: ac.ok ? ac.data.aircraft : [], airports: ap.ok ? ap.data.airports : [] })
        setError(null)
        setOpen(true)
      } catch (e) {
        if (e.name !== 'AbortError') setError(e.message)
      }
    }, 250)
    return () => {
      clearTimeout(t)
      controller.abort()
    }
  }, [query, disabled])

  useEffect(() => {
    const close = (e) => {
      if (!boxRef.current?.contains(e.target)) setOpen(false)
    }
    document.addEventListener('pointerdown', close)
    return () => document.removeEventListener('pointerdown', close)
  }, [])

  const pickAircraft = (a) => {
    onPickAircraft(a)
    setOpen(false)
    setQuery(a.callsign ?? a.icao24)
  }
  const pickAirport = (a) => {
    onPickAirport(a)
    setOpen(false)
    setQuery(a.iataCode ?? a.icaoCode ?? a.ident)
  }
  const first = () => {
    if (results.airports[0] && /^[a-z]{3,4}$/i.test(query.trim())) return pickAirport(results.airports[0])
    if (results.aircraft[0]) return pickAircraft(results.aircraft[0])
    if (results.airports[0]) return pickAirport(results.airports[0])
  }
  const empty = results.aircraft.length === 0 && results.airports.length === 0

  return (
    <div ref={boxRef} className="pointer-events-auto relative w-72">
      <input
        type="search"
        value={query}
        disabled={disabled}
        onChange={(e) => setQuery(e.target.value)}
        onFocus={() => !empty && setOpen(true)}
        onKeyDown={(e) => {
          if (e.key === 'Enter') first()
          if (e.key === 'Escape') setOpen(false)
        }}
        placeholder={disabled ? 'Search needs the backend' : 'Search flight, ICAO24, registration or airport'}
        aria-label="Search aircraft and airports"
        className="w-full rounded-lg border-0 bg-white px-3 py-2 text-sm text-gray-900 shadow-lg ring-1 ring-black/10 placeholder:text-gray-400 focus:ring-2 focus:ring-sky-500 focus:outline-none disabled:bg-gray-100"
      />
      {open && (!empty || error || query.trim().length >= 2) && (
        <div className="absolute z-10 mt-1 max-h-96 w-full overflow-auto rounded-lg bg-white py-1 text-sm shadow-xl ring-1 ring-black/10">
          {error && <p className="px-3 py-2 text-red-600">{error}</p>}
          {!error && empty && <p className="px-3 py-2 text-gray-500">No current aircraft or airports match</p>}
          {results.aircraft.length > 0 && (
            <Section title="Aircraft">
              {results.aircraft.map((a) => (
                <Item key={a.icao24} onClick={() => pickAircraft(a)} main={a.callsign ?? '(no callsign)'}
                  side={`${a.icao24}${a.registration ? ` · ${a.registration}` : ''}`} mono />
              ))}
            </Section>
          )}
          {results.airports.length > 0 && (
            <Section title="Airports">
              {results.airports.map((a) => (
                <Item key={a.id} onClick={() => pickAirport(a)} main={a.name}
                  side={[a.iataCode, a.icaoCode].filter(Boolean).join(' · ') || a.ident} />
              ))}
            </Section>
          )}
        </div>
      )}
    </div>
  )
}

function Section({ title, children }) {
  return (
    <div>
      <p className="px-3 pt-1 pb-0.5 text-[11px] font-semibold tracking-wide text-gray-400 uppercase">{title}</p>
      <ul>{children}</ul>
    </div>
  )
}

function Item({ onClick, main, side, mono }) {
  return (
    <li>
      <button type="button" onClick={onClick} className="flex w-full items-center justify-between gap-2 px-3 py-1.5 text-left hover:bg-sky-50">
        <span className="truncate font-medium text-gray-900">{main}</span>
        <span className={`shrink-0 text-xs text-gray-500 ${mono ? 'font-mono' : ''}`}>{side}</span>
      </button>
    </li>
  )
}
