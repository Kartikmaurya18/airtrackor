import { useState } from 'react'
import { shareUrl } from '../lib/share.js'

/** Copies a link that opens the map on this aircraft or airport. */
export default function ShareButton({ aircraft, airport }) {
  const [state, setState] = useState(null) // null | 'copied' | the link to copy by hand
  const copy = async () => {
    const link = shareUrl(window.location.href, { aircraft, airport })
    try {
      await navigator.clipboard.writeText(link)
      setState('copied')
      setTimeout(() => setState(null), 2000)
    } catch {
      setState(link) // no clipboard access (plain http, or refused): show it to copy by hand
    }
  }
  return (
    <span className="flex flex-col items-end">
      <button
        type="button"
        onClick={copy}
        title="Copy a link to this"
        className="rounded px-1.5 py-0.5 text-xs font-medium whitespace-nowrap text-gray-600 ring-1 ring-gray-300 hover:bg-gray-100"
      >
        {state === 'copied' ? 'Link copied' : '🔗 Share'}
      </button>
      {state && state !== 'copied' && (
        <input
          readOnly
          aria-label="Link to copy"
          value={state}
          onFocus={(e) => e.target.select()}
          className="mt-1 w-40 rounded border border-gray-300 px-1 py-0.5 text-[11px]"
        />
      )}
    </span>
  )
}
