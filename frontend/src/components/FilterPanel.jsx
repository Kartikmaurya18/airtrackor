import { useEffect, useState } from 'react'
import { NO_FILTER, describeFilter, isActive, parsePrefixes } from '../live/filters.js'

const SHOW = [
  ['all', 'All'],
  ['air', 'Airborne'],
  ['ground', 'On ground'],
]

const input = 'w-full rounded border border-gray-300 px-2 py-1 text-xs focus:border-sky-500 focus:outline-none'

/**
 * Map filter (altitude, airborne/on ground, airline callsign prefix, watchlist only) and, when signed in, saved
 * filters. Changes apply to the map as you type.
 */
export default function FilterPanel({ filter, onChange, counts, saved, signInAvailable, onClose }) {
  // Prefix text is kept as typed ("AIC, IG") and parsed for the filter.
  const [prefixText, setPrefixText] = useState(filter.callsignPrefixes.join(', '))
  const [name, setName] = useState('')
  const [message, setMessage] = useState(null)
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    // Applying a saved filter or clearing replaces the text.
    if (parsePrefixes(prefixText).join() !== filter.callsignPrefixes.join()) setPrefixText(filter.callsignPrefixes.join(', '))
  }, [filter.callsignPrefixes])

  const set = (patch) => onChange({ ...filter, ...patch })
  const alt = (v) => (v === '' ? null : Number(v))

  async function run(fn) {
    setBusy(true)
    setMessage(null)
    const error = await fn()
    setBusy(false)
    setMessage(error)
    return error
  }

  return (
    <aside
      aria-label="Filter aircraft"
      className="pointer-events-auto w-72 max-w-[calc(100vw-1.5rem)] rounded-lg bg-white text-xs text-gray-700 shadow-xl ring-1 ring-black/5"
    >
      <header className="flex items-center justify-between border-b border-gray-100 px-3 py-2">
        <h2 className="text-sm font-semibold text-gray-900">Filter aircraft</h2>
        <button type="button" onClick={onClose} className="rounded p-1 text-gray-400 hover:bg-gray-100 hover:text-gray-700" aria-label="Close filter">
          ✕
        </button>
      </header>

      <div className="space-y-3 px-3 py-3">
        <div className="flex rounded border border-gray-300 p-0.5" role="radiogroup" aria-label="Show">
          {SHOW.map(([value, label]) => (
            <button
              key={value}
              type="button"
              role="radio"
              aria-checked={filter.show === value}
              onClick={() => set({ show: value })}
              className={`flex-1 rounded px-2 py-1 ${filter.show === value ? 'bg-gray-900 text-white' : 'hover:bg-gray-100'}`}
            >
              {label}
            </button>
          ))}
        </div>

        <div>
          <p className="mb-1 font-medium text-gray-900">Altitude (ft)</p>
          <div className="flex items-center gap-2">
            <input
              type="number"
              inputMode="numeric"
              step={1000}
              placeholder="From"
              aria-label="Lowest altitude in feet"
              className={input}
              value={filter.minAltitudeFt ?? ''}
              onChange={(e) => set({ minAltitudeFt: alt(e.target.value) })}
            />
            <span className="text-gray-400">to</span>
            <input
              type="number"
              inputMode="numeric"
              step={1000}
              placeholder="To"
              aria-label="Highest altitude in feet"
              className={input}
              value={filter.maxAltitudeFt ?? ''}
              onChange={(e) => set({ maxAltitudeFt: alt(e.target.value) })}
            />
          </div>
          {filter.minAltitudeFt != null && filter.maxAltitudeFt != null && filter.minAltitudeFt > filter.maxAltitudeFt && (
            <p className="mt-1 text-amber-700">"From" is above "To": nothing will match.</p>
          )}
        </div>

        <div>
          <label htmlFor="filter-prefixes" className="mb-1 block font-medium text-gray-900">
            Airline (callsign starts with)
          </label>
          <input
            id="filter-prefixes"
            className={`${input} uppercase`}
            placeholder="e.g. AIC, IGO, AKJ"
            value={prefixText}
            onChange={(e) => {
              setPrefixText(e.target.value)
              set({ callsignPrefixes: parsePrefixes(e.target.value) })
            }}
          />
          <p className="mt-1 text-[11px] text-gray-400">AIC Air India · IGO IndiGo · AKJ Akasa · SEJ SpiceJet · AXB Air India Express</p>
        </div>

        <label className={`flex items-center gap-2 ${saved.enabled ? '' : 'text-gray-400'}`}>
          <input
            type="checkbox"
            disabled={!saved.enabled}
            checked={filter.watchlistOnly}
            onChange={(e) => set({ watchlistOnly: e.target.checked })}
          />
          Only aircraft on my watchlist
        </label>

        <div className="flex items-center justify-between border-t border-gray-100 pt-2">
          <span role="status">
            {isActive(filter) ? (
              <>
                <b className="text-gray-900">{counts.matching.toLocaleString('en-IN')}</b> of {counts.total.toLocaleString('en-IN')} in view match
              </>
            ) : (
              'Showing all aircraft'
            )}
          </span>
          <button
            type="button"
            disabled={!isActive(filter)}
            onClick={() => onChange(NO_FILTER)}
            className="rounded px-2 py-1 text-sky-700 hover:bg-sky-50 disabled:text-gray-300 disabled:hover:bg-transparent"
          >
            Clear
          </button>
        </div>
      </div>

      <div className="border-t border-gray-100 px-3 py-3">
        <p className="mb-1.5 font-medium text-gray-900">Saved filters</p>
        {!saved.enabled ? (
          <p className="text-gray-500">{signInAvailable ? 'Sign in to save filters to your account.' : 'Saving filters is not available on this server.'}</p>
        ) : (
          <>
            {saved.filters.length === 0 && <p className="text-gray-500">None yet.</p>}
            <ul className="space-y-1">
              {saved.filters.map((f) => (
                <li key={f.id} className="flex items-center gap-1">
                  <button
                    type="button"
                    onClick={() => onChange(f)}
                    title={describeFilter(f)}
                    className="min-w-0 flex-1 truncate rounded px-1.5 py-1 text-left hover:bg-gray-100"
                  >
                    <span className="font-medium text-gray-900">{f.name}</span>
                    <span className="text-gray-400"> · {describeFilter(f)}</span>
                  </button>
                  <button
                    type="button"
                    disabled={busy}
                    onClick={() => run(() => saved.deleteFilter(f.id))}
                    className="rounded px-1.5 py-1 text-gray-400 hover:bg-red-50 hover:text-red-700"
                    aria-label={`Delete saved filter ${f.name}`}
                  >
                    ✕
                  </button>
                </li>
              ))}
            </ul>
            <form
              className="mt-2 flex gap-1.5"
              onSubmit={async (e) => {
                e.preventDefault()
                if (!(await run(() => saved.saveFilter(name.trim(), filter)))) setName('')
              }}
            >
              <input
                className={input}
                placeholder="Name this filter"
                aria-label="Filter name"
                maxLength={40}
                value={name}
                onChange={(e) => setName(e.target.value)}
              />
              <button
                type="submit"
                disabled={busy || !name.trim() || !isActive(filter)}
                className="rounded bg-gray-900 px-2 py-1 text-white hover:bg-gray-700 disabled:bg-gray-300"
              >
                Save
              </button>
            </form>
          </>
        )}
        {message && <p className="mt-1.5 text-red-700">{message}</p>}
      </div>
    </aside>
  )
}
