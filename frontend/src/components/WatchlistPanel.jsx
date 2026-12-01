import { useState } from 'react'

/**
 * The signed-in user's watchlist: aircraft (by airframe address) and airports. Watched aircraft have an amber
 * halo on the map. Clicking an entry finds it: aircraft anywhere the server tracks them, not only in view.
 */
export default function WatchlistPanel({ saved, signInAvailable, inView, onFindAircraft, onFindAirport, onClose }) {
  const [message, setMessage] = useState(null)
  const [busyId, setBusyId] = useState(null)

  const aircraft = saved.watchlist.filter((w) => w.kind === 'aircraft')
  const airports = saved.watchlist.filter((w) => w.kind === 'airport')

  async function act(id, fn) {
    setBusyId(id)
    setMessage(null)
    setMessage(await fn())
    setBusyId(null)
  }

  const row = (w, title, subtitle, status, onFind) => (
    <li key={w.id} className="flex items-center gap-1">
      <button
        type="button"
        disabled={busyId === w.id}
        onClick={() => act(w.id, onFind)}
        className="flex min-w-0 flex-1 items-center justify-between gap-2 rounded px-1.5 py-1 text-left hover:bg-gray-100"
      >
        <span className="min-w-0">
          <span className="block truncate font-medium text-gray-900">{title}</span>
          <span className="block truncate font-mono text-[11px] text-gray-400">{subtitle}</span>
        </span>
        {status}
      </button>
      <button
        type="button"
        onClick={() => act(w.id, () => saved.removeWatch(w.id))}
        className="rounded px-1.5 py-1 text-gray-400 hover:bg-red-50 hover:text-red-700"
        aria-label={`Remove ${title} from watchlist`}
      >
        ✕
      </button>
    </li>
  )

  return (
    <aside
      aria-label="Watchlist"
      className="pointer-events-auto max-h-[calc(100vh-7rem)] w-72 max-w-[calc(100vw-1.5rem)] overflow-auto rounded-lg bg-white text-xs text-gray-700 shadow-xl ring-1 ring-black/5"
    >
      <header className="flex items-center justify-between border-b border-gray-100 px-3 py-2">
        <h2 className="text-sm font-semibold text-gray-900">Watchlist</h2>
        <button type="button" onClick={onClose} className="rounded p-1 text-gray-400 hover:bg-gray-100 hover:text-gray-700" aria-label="Close watchlist">
          ✕
        </button>
      </header>

      {!saved.enabled ? (
        <p className="px-3 py-3 text-gray-500">
          {signInAvailable ? 'Sign in to keep a watchlist of aircraft and airports.' : 'Watchlists are not available on this server.'}
        </p>
      ) : (
        <div className="space-y-3 px-3 py-3">
          {saved.watchlist.length === 0 && (
            <p className="text-gray-500">
              Nothing yet. Open an aircraft or an airport and press <b>☆ Watch</b>.
            </p>
          )}
          {aircraft.length > 0 && (
            <section>
              <p className="mb-1 font-medium text-gray-900">Aircraft</p>
              <ul className="space-y-0.5">
                {aircraft.map((w) =>
                  row(
                    w,
                    w.label ?? w.ref.toUpperCase(),
                    w.ref,
                    inView(w.ref) ? (
                      <span className="shrink-0 rounded bg-emerald-100 px-1.5 py-0.5 text-[10px] font-medium text-emerald-800">In view</span>
                    ) : (
                      <span className="shrink-0 text-[10px] text-gray-400">Find</span>
                    ),
                    () => onFindAircraft(w),
                  ),
                )}
              </ul>
            </section>
          )}
          {airports.length > 0 && (
            <section>
              <p className="mb-1 font-medium text-gray-900">Airports</p>
              <ul className="space-y-0.5">
                {airports.map((w) => row(w, w.label ?? w.ref, w.ref, <span className="shrink-0 text-[10px] text-gray-400">Go</span>, () => onFindAirport(w)))}
              </ul>
            </section>
          )}
          <p className="text-[11px] text-gray-400">Watched aircraft have an amber ring on the map.</p>
        </div>
      )}
      {message && <p className="px-3 pb-3 text-amber-800">{message}</p>}
    </aside>
  )
}
