import { useState } from 'react'
import { usePolledJson } from '../lib/usePolledJson.js'
import { useTheme } from '../lib/theme.js'

const REFRESH_MS = 10_000
// One hue for magnitude (counts), one orange to tell a second line apart; text always uses the text colours.
const BLUE = '#257de0'
const ORANGE = '#f47230'
const HEAT_LIGHT = ['#e8f1fc', '#c3dcf7', '#8dbcef', '#4f95e6', '#1f6bc4', '#124a8f']
// On a dark panel "more" is lighter, so the ramp runs from dim to bright.
const HEAT_DARK = ['#1c2a40', '#244266', '#2f5f96', '#4283d1', '#6fa8ee', '#a9ccf8']

const n = (v) => v.toLocaleString('en-IN')
const pct = (v, total) => (total > 0 ? `${Math.round((v / total) * 100)}%` : '0%')

/** Horizontal bars: length is the count, always from zero. Every row shows its own number. */
function Bars({ title, note, rows, total, testId }) {
  const max = Math.max(1, ...rows.map((r) => r.count))
  return (
    <section className="rounded-lg border border-gray-200 bg-white p-2.5" data-testid={testId}>
      <h3 className="text-[11px] font-semibold text-gray-700">{title}</h3>
      {note && <p className="mb-1 text-[11px] text-gray-500">{note}</p>}
      <ul className="mt-1 space-y-1">
        {rows.map((r) => (
          <li key={r.label} className="grid grid-cols-[8.5rem_1fr_4.5rem] items-center gap-2 text-[11px]" title={`${r.label}: ${n(r.count)} aircraft (${pct(r.count, total)})`}>
            <span className="truncate text-gray-700">{r.label}</span>
            <span className="h-2.5 rounded-sm bg-gray-100">
              <span className="block h-2.5 rounded-r-sm" style={{ width: `${(r.count / max) * 100}%`, background: BLUE }} />
            </span>
            <span className="text-right tabular-nums text-gray-900">
              {n(r.count)} <span className="text-gray-400">{pct(r.count, total)}</span>
            </span>
          </li>
        ))}
      </ul>
    </section>
  )
}

/** Where the aircraft are: one square per degree of latitude and longitude, darker = more aircraft. */
function HeatGrid({ cells }) {
  const [theme] = useTheme()
  const HEAT = theme === 'dark' ? HEAT_DARK : HEAT_LIGHT
  if (!cells.length) return <p className="text-[11px] text-gray-500">No aircraft to place on the map.</p>
  const lats = cells.map((c) => c.lat)
  const lons = cells.map((c) => c.lon)
  const minLat = Math.min(...lats)
  const maxLat = Math.max(...lats)
  const minLon = Math.min(...lons)
  const maxLon = Math.max(...lons)
  const cols = maxLon - minLon + 1
  const rows = maxLat - minLat + 1
  const size = 14
  const max = Math.max(...cells.map((c) => c.count))
  const colour = (count) => HEAT[Math.min(HEAT.length - 1, Math.floor(((count - 1) / Math.max(max - 1, 1)) * (HEAT.length - 1) + 0.0001))]
  return (
    <div>
      <svg
        viewBox={`0 0 ${cols * size} ${rows * size}`}
        className="mx-auto max-h-52 w-full"
        role="img"
        aria-label={`Map of aircraft counts per degree square, ${minLat} to ${maxLat + 1} degrees north, ${minLon} to ${maxLon + 1} degrees east`}
      >
        {cells.map((c) => (
          <rect
            key={`${c.lat},${c.lon}`}
            x={(c.lon - minLon) * size + 1}
            y={(maxLat - c.lat) * size + 1}
            width={size - 2}
            height={size - 2}
            rx="2"
            fill={colour(c.count)}
          >
            <title>{`${c.lat}° to ${c.lat + 1}°N, ${c.lon}° to ${c.lon + 1}°E: ${n(c.count)} aircraft`}</title>
          </rect>
        ))}
      </svg>
      <div className="mt-1 flex items-center justify-between text-[11px] text-gray-500">
        <span>
          {minLat}–{maxLat + 1}°N, {minLon}–{maxLon + 1}°E · north is up
        </span>
        <span className="flex items-center gap-1">
          1
          {HEAT.map((c) => (
            <span key={c} className="inline-block h-2.5 w-4 rounded-sm" style={{ background: c }} />
          ))}
          {n(max)} per square
        </span>
      </div>
    </div>
  )
}

const TIME = new Intl.DateTimeFormat('en-IN', { timeZone: 'Asia/Kolkata', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })

/** Aircraft tracked over the last two hours (as far back as the server has been running). */
function ActivityChart({ points, intervalSec }) {
  const [theme] = useTheme()
  const dark = theme === 'dark'
  const GRID = dark ? '#374151' : '#e5e7eb'
  const AXIS = dark ? '#9ca3af' : '#6b7280'
  const RING = dark ? '#1f2937' : '#fff'
  const [hover, setHover] = useState(null)
  const [table, setTable] = useState(false)
  if (points.length < 2) {
    return <p className="text-[11px] text-gray-500">Collecting data: the first points appear after about a minute.</p>
  }
  const W = 560
  const H = 120
  const L = 34
  const max = Math.max(1, ...points.map((p) => p.total))
  const x = (i) => L + (i * (W - L - 6)) / (points.length - 1)
  const y = (v) => H - 14 - (v / max) * (H - 24)
  const line = (key) => points.map((p, i) => `${i ? 'L' : 'M'}${x(i).toFixed(1)} ${y(p[key]).toFixed(1)}`).join(' ')
  const onMove = (e) => {
    const r = e.currentTarget.getBoundingClientRect()
    const i = Math.round((((e.clientX - r.left) / r.width) * W - L) / ((W - L - 6) / (points.length - 1)))
    setHover(Math.max(0, Math.min(points.length - 1, i)))
  }
  const last = points[points.length - 1]
  const hp = hover != null ? points[hover] : null
  return (
    <div>
      <div className="mb-1 flex flex-wrap gap-x-4 text-[11px] text-gray-700">
        <span className="flex items-center gap-1"><span className="inline-block h-0.5 w-4" style={{ background: BLUE }} />Aircraft tracked</span>
        <span className="flex items-center gap-1"><span className="inline-block h-0.5 w-4" style={{ background: ORANGE }} />On the ground</span>
        <span className="ml-auto text-gray-500" aria-live="off">
          {hp ? `${TIME.format(hp.time)} IST: ${n(hp.total)} tracked, ${n(hp.onGround)} on the ground` : `Now: ${n(last.total)} tracked, ${n(last.onGround)} on the ground`}
        </span>
      </div>
      <svg viewBox={`0 0 ${W} ${H}`} className="w-full" role="img" aria-label={`Aircraft tracked over time, highest ${n(max)}`} onMouseMove={onMove} onMouseLeave={() => setHover(null)}>
        {[0, 0.5, 1].map((f) => (
          <g key={f}>
            <line x1={L} x2={W - 6} y1={y(max * f)} y2={y(max * f)} stroke={GRID} strokeWidth="1" />
            <text x={L - 4} y={y(max * f) + 3} textAnchor="end" fontSize="9" fill={AXIS}>{n(Math.round(max * f))}</text>
          </g>
        ))}
        <path d={line('total')} fill="none" stroke={BLUE} strokeWidth="2" strokeLinejoin="round" strokeLinecap="round" />
        <path d={line('onGround')} fill="none" stroke={ORANGE} strokeWidth="2" strokeLinejoin="round" strokeLinecap="round" />
        <text x={L} y={H - 2} fontSize="9" fill={AXIS}>{TIME.format(points[0].time)}</text>
        <text x={W - 6} y={H - 2} fontSize="9" textAnchor="end" fill={AXIS}>{TIME.format(last.time)} IST</text>
        {hp && (
          <g>
            <line x1={x(hover)} x2={x(hover)} y1={8} y2={H - 14} stroke="#9ca3af" strokeWidth="1" />
            <circle cx={x(hover)} cy={y(hp.total)} r="4" fill={BLUE} stroke={RING} strokeWidth="2" />
            <circle cx={x(hover)} cy={y(hp.onGround)} r="4" fill={ORANGE} stroke={RING} strokeWidth="2" />
          </g>
        )}
      </svg>
      <div className="flex items-center justify-between text-[11px] text-gray-500">
        <span>One point every {intervalSec} s, kept in memory: a restart starts the chart again.</span>
        <button type="button" className="underline" onClick={() => setTable((t) => !t)}>{table ? 'Hide table' : 'Show as table'}</button>
      </div>
      {table && (
        <div className="mt-1 max-h-32 overflow-y-auto rounded border border-gray-200">
          <table className="w-full text-[11px]">
            <thead className="sticky top-0 bg-gray-100 text-left"><tr><th className="px-2 py-0.5">Time (IST)</th><th className="px-2">Tracked</th><th className="px-2">On the ground</th></tr></thead>
            <tbody>
              {[...points].reverse().map((p) => (
                <tr key={p.time} className="border-t border-gray-100"><td className="px-2 py-0.5">{TIME.format(p.time)}</td><td className="px-2 tabular-nums">{n(p.total)}</td><td className="px-2 tabular-nums">{n(p.onGround)}</td></tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  )
}

/** Counts of everything the server is tracking right now, grouped four ways, plus how the total moved. */
export default function AnalyticsPanel({ onClose }) {
  const { data, error, off } = usePolledJson('/api/v1/analytics/overview', REFRESH_MS)
  const synthetic = data?.source?.synthetic
  return (
    <div
      className="pointer-events-auto absolute top-24 left-1/2 z-20 max-h-[calc(100%-8rem)] w-[min(46rem,calc(100%-1.5rem))] -translate-x-1/2 overflow-y-auto rounded-xl bg-gray-50 p-3 shadow-2xl ring-1 ring-black/10"
      role="dialog"
      aria-label="Aviation analytics"
    >
      <div className="mb-2 flex items-start justify-between gap-3">
        <div>
          <h2 className="text-sm font-semibold text-gray-900">Aviation analytics</h2>
          <p className="text-[11px] text-gray-500">
            Aircraft the server is tracking right now, over the whole area it covers (not only the map view). Refreshed every {REFRESH_MS / 1000} s.
          </p>
        </div>
        <button type="button" onClick={onClose} className="rounded px-2 py-0.5 text-sm text-gray-600 hover:bg-gray-200" aria-label="Close analytics">✕</button>
      </div>

      {off && <p className="text-sm text-gray-700">Analytics is switched off on this server.</p>}
      {!off && !data && !error && <p className="text-sm text-gray-600">Loading…</p>}
      {error && <p className="text-sm text-red-700" role="alert">{error}</p>}

      {data && (
        <>
          <div className="mb-2 flex flex-wrap gap-x-4 gap-y-1 text-[11px] text-gray-600">
            <span><b className="text-base text-gray-900 tabular-nums" data-testid="analytics-total">{n(data.total)}</b> aircraft tracked</span>
            <span>{n(data.airborne)} airborne · {n(data.onGround)} on the ground</span>
            <span>Source: <b className="text-gray-900">{data.source.id}</b>{synthetic && ' (simulated aircraft, not real)'}</span>
          </div>
          {data.total === 0 ? (
            <p className="text-sm text-gray-700">No aircraft are being tracked right now.</p>
          ) : (
            <div className="grid gap-2 sm:grid-cols-2">
              <Bars testId="chart-type" title="By aircraft type" note="Grouped from the type code the feed reports." rows={data.byType} total={data.total} />
              <Bars testId="chart-altitude" title="By altitude" note="Barometric altitude, in bands." rows={data.byAltitude} total={data.total} />
              <Bars
                testId="chart-country"
                title="By country of registration"
                note={synthetic ? 'Simulated aircraft have no country.' : "Read from the aircraft's address block; not where it flies."}
                rows={data.byCountry}
                total={data.total}
              />
              <section className="rounded-lg border border-gray-200 bg-white p-2.5" data-testid="chart-geo">
                <h3 className="text-[11px] font-semibold text-gray-700">Geographic distribution</h3>
                <p className="mb-1 text-[11px] text-gray-500">Aircraft per degree square.</p>
                <HeatGrid cells={data.cells} />
              </section>
              <section className="rounded-lg border border-gray-200 bg-white p-2.5 sm:col-span-2" data-testid="chart-activity">
                <h3 className="text-[11px] font-semibold text-gray-700">Activity over time</h3>
                <ActivityChart points={data.activity} intervalSec={data.activityIntervalSec} />
              </section>
            </div>
          )}
        </>
      )}
    </div>
  )
}
