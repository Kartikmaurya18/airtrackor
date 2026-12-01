import { useEffect } from 'react'

/** New alerts as small pop-ups at the bottom right. Each disappears after 10 s; clicking one finds the aircraft. */
export default function AlertToasts({ toasts, onDismiss, onOpen }) {
  useEffect(() => {
    if (!toasts.length) return
    const t = setTimeout(() => onDismiss(toasts[0].id), 10_000)
    return () => clearTimeout(t)
  }, [toasts, onDismiss])

  if (!toasts.length) return null
  return (
    <div className="pointer-events-none absolute right-3 bottom-28 z-30 flex w-72 max-w-[calc(100vw-1.5rem)] flex-col gap-2" role="status" aria-live="polite">
      {toasts.slice(-3).map((e) => (
        <div key={e.id} className="pointer-events-auto flex items-start gap-2 rounded-lg bg-gray-900 px-3 py-2 text-xs text-white shadow-xl">
          <span aria-hidden="true">🔔</span>
          <button type="button" onClick={() => onOpen(e)} className="flex-1 text-left hover:underline">
            {e.message}
          </button>
          <button type="button" onClick={() => onDismiss(e.id)} className="text-gray-400 hover:text-white" aria-label="Dismiss alert">
            ✕
          </button>
        </div>
      ))}
    </div>
  )
}
