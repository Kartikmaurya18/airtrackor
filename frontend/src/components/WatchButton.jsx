import { useState } from 'react'

/** "☆ Watch" / "★ Watching" toggle for the aircraft and airport panels. Hidden when nobody is signed in. */
export default function WatchButton({ watch }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)
  if (!watch) return null
  return (
    <span className="flex flex-col items-end">
      <button
        type="button"
        disabled={busy}
        aria-pressed={watch.watching}
        onClick={async () => {
          setBusy(true)
          setError(await watch.toggle())
          setBusy(false)
        }}
        className={`rounded px-1.5 py-0.5 text-xs font-medium whitespace-nowrap ${
          watch.watching ? 'bg-amber-100 text-amber-900 hover:bg-amber-200' : 'text-gray-600 ring-1 ring-gray-300 hover:bg-gray-100'
        }`}
        title={watch.watching ? 'Remove from your watchlist' : 'Add to your watchlist'}
      >
        {watch.watching ? '★ Watching' : '☆ Watch'}
      </button>
      {error && <span className="mt-1 max-w-40 text-right text-[11px] text-red-700">{error}</span>}
    </span>
  )
}
