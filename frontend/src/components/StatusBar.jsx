import { fmt } from '../lib/format.js'

const CONNECTION = {
  connecting: { label: 'Connecting', dot: 'bg-amber-400' },
  open: { label: 'Connected', dot: 'bg-emerald-500' },
  reconnecting: { label: 'Reconnecting', dot: 'bg-amber-500 animate-pulse' },
  closed: { label: 'Disconnected', dot: 'bg-red-500' },
}

/** Connection, source and data-age indicator. Heartbeat (connection) and data age are shown separately. */
export default function StatusBar({ status, summary }) {
  const conn = CONNECTION[status.connection] ?? CONNECTION.connecting
  const synthetic = status.source?.synthetic
  return (
    <div className="pointer-events-auto flex flex-wrap items-center gap-x-4 gap-y-1 rounded-lg bg-white/95 px-3 py-2 text-xs text-gray-700 shadow-lg ring-1 ring-black/5">
      <span className="flex items-center gap-1.5" title={status.error ?? ''}>
        <span className={`inline-block h-2 w-2 rounded-full ${conn.dot}`} />
        {conn.label}
        <span className="text-gray-400">({status.transport})</span>
      </span>
      <span>
        <b className="font-semibold text-gray-900">{summary.count.toLocaleString('en-IN')}</b> aircraft in view
        {summary.stale > 0 && <span className="text-gray-400"> · {summary.stale} stale</span>}
        {summary.matching != null && (
          <span className="text-sky-700"> · {summary.matching.toLocaleString('en-IN')} match filter</span>
        )}
      </span>
      <span title="Age of the newest position on screen">
        Data age: <b className="font-semibold text-gray-900">{fmt.age(summary.newestAgeMs)}</b>
      </span>
      {status.source && (
        <span
          className={`rounded px-1.5 py-0.5 font-medium ${synthetic ? 'bg-violet-100 text-violet-800' : 'bg-sky-100 text-sky-800'}`}
          title={status.source.usageNote ?? ''}
        >
          {synthetic ? 'SIMULATED' : 'LIVE'} · {status.source.id}
        </span>
      )}
    </div>
  )
}
