import { useEffect, useState } from 'react'
import { getJson } from '../lib/api.js'

const REFRESH_MS = 5000

/** Polls the server's own numbers while the panel is open. */
function useOpsStats() {
  const [state, setState] = useState({ data: null, error: null, off: false })
  useEffect(() => {
    let stop = false
    let timer
    const controller = new AbortController()
    const load = async () => {
      try {
        const res = await getJson('/api/v1/ops/stats', { signal: controller.signal })
        if (stop) return
        if (res.ok) setState({ data: res.data, error: null, off: false })
        else if (res.status === 404) setState({ data: null, error: null, off: true })
        else setState((s) => ({ ...s, error: `The server answered ${res.status || 'nothing'}.` }))
      } catch {
        return
      }
      if (!stop) timer = setTimeout(load, REFRESH_MS)
    }
    load()
    return () => {
      stop = true
      clearTimeout(timer)
      controller.abort()
    }
  }, [])
  return state
}

/** A tiny line chart. Gaps (null values) are left as gaps; nothing is filled in. */
function Spark({ values, color = '#0369a1', label }) {
  const W = 160
  const H = 36
  const nums = values.filter((v) => v != null)
  if (nums.length < 2) {
    return <div className="flex h-9 items-center text-[11px] text-gray-400">collecting data…</div>
  }
  const max = Math.max(...nums, 0.0001)
  const step = W / Math.max(values.length - 1, 1)
  let d = ''
  let pen = false
  values.forEach((v, i) => {
    if (v == null) {
      pen = false
      return
    }
    const x = (i * step).toFixed(1)
    const y = (H - 2 - (v / max) * (H - 4)).toFixed(1)
    d += `${pen ? 'L' : 'M'}${x} ${y} `
    pen = true
  })
  return (
    <svg viewBox={`0 0 ${W} ${H}`} className="h-9 w-full" role="img" aria-label={`${label}, last ten minutes, highest ${Math.round(max * 10) / 10}`}>
      <path d={d} fill="none" stroke={color} strokeWidth="1.5" strokeLinejoin="round" strokeLinecap="round" />
    </svg>
  )
}

function Tile({ title, value, unit, note, tone = 'ok', series, color, testId }) {
  const toneClass = { ok: 'text-gray-900', warn: 'text-amber-700', bad: 'text-red-700' }[tone]
  return (
    <div className="rounded-lg border border-gray-200 bg-white p-2.5" data-testid={testId}>
      <div className="text-[11px] font-medium text-gray-500">{title}</div>
      <div className={`mt-0.5 text-xl font-semibold tabular-nums ${toneClass}`}>
        {value ?? '–'}
        {value != null && unit && <span className="ml-1 text-xs font-normal text-gray-500">{unit}</span>}
      </div>
      {series && <Spark values={series} color={color} label={title} />}
      {note && <div className="mt-0.5 text-[11px] text-gray-500">{note}</div>}
    </div>
  )
}

const fmtNum = (v, digits = 0) =>
  v == null ? null : v.toLocaleString('en-IN', { maximumFractionDigits: digits, minimumFractionDigits: digits })

function uptime(sec) {
  if (sec == null) return '–'
  const h = Math.floor(sec / 3600)
  const m = Math.floor((sec % 3600) / 60)
  return h > 0 ? `${h} h ${m} min` : m > 0 ? `${m} min` : `${sec} s`
}

/** Developer dashboard: how the server and the data pipeline are doing right now. */
export default function MonitorPanel({ onClose }) {
  const { data, error, off } = useOpsStats()
  const series = data?.series ?? []
  const cur = data?.current
  const fail = data?.failures
  const failuresTotal = fail
    ? fail.pollFailures + fail.reportsRejected + fail.historyRowsLost + fail.apiServerErrors
    : 0

  const feedTone = cur?.feedStatus === 'OK' ? 'ok' : cur?.feedStatus === 'DELAYED' ? 'bad' : 'warn'
  const ageTone = cur?.dataAgeSec == null ? 'warn' : cur.dataAgeSec > 60 ? 'bad' : cur.dataAgeSec > 15 ? 'warn' : 'ok'
  const latencyTone = cur?.apiP95Ms == null ? 'ok' : cur.apiP95Ms > 500 ? 'bad' : cur.apiP95Ms > 200 ? 'warn' : 'ok'

  return (
    <div
      className="pointer-events-auto absolute top-24 left-1/2 z-20 max-h-[calc(100%-8rem)] w-[min(46rem,calc(100%-1.5rem))] -translate-x-1/2 overflow-y-auto rounded-xl bg-gray-50 p-3 shadow-2xl ring-1 ring-black/10"
      role="dialog"
      aria-label="System monitoring"
    >
      <div className="mb-2 flex items-start justify-between gap-3">
        <div>
          <h2 className="text-sm font-semibold text-gray-900">System monitoring</h2>
          <p className="text-[11px] text-gray-500">
            The server's own numbers, refreshed every {REFRESH_MS / 1000} s. Charts show the last 10 minutes.
          </p>
        </div>
        <button type="button" onClick={onClose} className="rounded px-2 py-0.5 text-sm text-gray-600 hover:bg-gray-200" aria-label="Close monitoring">
          ✕
        </button>
      </div>

      {off && <p className="text-sm text-gray-700">Monitoring is switched off on this server.</p>}
      {!off && !data && !error && <p className="text-sm text-gray-600">Loading…</p>}
      {error && <p className="text-sm text-red-700" role="alert">{error}</p>}

      {data && (
        <>
          <div className="mb-2 flex flex-wrap gap-x-4 gap-y-1 text-[11px] text-gray-600">
            <span>Source: <b className="text-gray-900">{data.source.id}</b>{data.source.synthetic && ' (simulated)'}</span>
            <span>Server running: <b className="text-gray-900">{uptime(data.uptimeSec)}</b></span>
            <span>Feed: <b className={feedTone === 'ok' ? 'text-emerald-700' : feedTone === 'bad' ? 'text-red-700' : 'text-amber-700'}>{cur.feedStatus}</b></span>
          </div>

          <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
            <Tile
              testId="tile-incoming"
              title="Incoming messages"
              value={fmtNum(cur.reportsPerSec, 1)}
              unit="/ s"
              note={`${fmtNum(data.totals.reports)} since start`}
              series={series.map((s) => s.reportsPerSec)}
            />
            <Tile
              testId="tile-aircraft"
              title="Active aircraft"
              value={fmtNum(cur.aircraft)}
              note={`last batch: ${fmtNum(cur.lastBatchSize)} reports`}
              series={series.map((s) => s.aircraft)}
              color="#047857"
            />
            <Tile
              testId="tile-websockets"
              title="WebSocket connections"
              value={fmtNum(cur.wsConnections)}
              note={`${fmtNum(cur.wsMessagesPerSec, 1) ?? '–'} msg/s · ${fmtNum(cur.wsKbPerSec, 1) ?? '–'} KB/s sent`}
              series={series.map((s) => s.wsConnections)}
              color="#6d28d9"
            />
            <Tile
              testId="tile-latency"
              title="API response time (95th percentile)"
              value={fmtNum(cur.apiP95Ms, 1)}
              unit="ms"
              tone={latencyTone}
              note={`median ${fmtNum(cur.apiP50Ms, 1) ?? '–'} ms · ${fmtNum(cur.apiRequestsPerSec, 1) ?? '–'} requests/s`}
              series={series.map((s) => s.apiP95Ms)}
              color="#b45309"
            />
            <Tile
              testId="tile-failures"
              title="Processing failures (since start)"
              value={fmtNum(failuresTotal)}
              tone={fail.consecutivePollFailures > 0 ? 'bad' : failuresTotal > 0 ? 'warn' : 'ok'}
              note={
                fail.consecutivePollFailures > 0
                  ? `Feed failing: ${fail.consecutivePollFailures} polls in a row. ${fail.lastError ?? ''}`
                  : `${fmtNum(fail.pollFailures)} feed · ${fmtNum(fail.reportsRejected)} rejected · ${fmtNum(fail.apiServerErrors)} API errors · ${fmtNum(fail.historyRowsLost)} history rows lost`
              }
            />
            <Tile
              testId="tile-freshness"
              title="Data freshness (age of newest position)"
              value={fmtNum(cur.dataAgeSec, 1)}
              unit="s"
              tone={ageTone}
              note={`last successful feed poll ${fmtNum(cur.feedLastSuccessAgeSec, 1) ?? '–'} s ago`}
              series={series.map((s) => s.dataAgeSec)}
              color="#be123c"
            />
          </div>

          <div className="mt-2 rounded-lg border border-gray-200 bg-white p-2.5 text-[11px] text-gray-600">
            <span className="font-medium text-gray-700">What happened to incoming messages: </span>
            {Object.entries(data.totals.reportsByOutcome)
              .map(([k, v]) => `${k.replaceAll('_', ' ')} ${fmtNum(v)}`)
              .join(' · ')}
            {fail.requestsRateLimited > 0 && <span> · {fmtNum(fail.requestsRateLimited)} requests rate-limited</span>}
          </div>
        </>
      )}
    </div>
  )
}
