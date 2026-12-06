import { usePolledJson } from '../lib/usePolledJson.js'

const n = (v) => v.toLocaleString('en-IN')
const dash = (v, f) => (v == null ? '–' : f(v))
const TIME = new Intl.DateTimeFormat('en-IN', { timeZone: 'Asia/Kolkata', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })

function duration(sec) {
  if (sec == null) return '–'
  const h = Math.floor(sec / 3600)
  const m = Math.round((sec % 3600) / 60)
  return h > 0 ? `${h} h ${m} min` : `${m} min`
}

function Stat({ label, value, testId, hint }) {
  return (
    <div className="rounded bg-gray-50 px-2 py-1" data-testid={testId} title={hint}>
      <dt className="text-[11px] text-gray-500">{label}</dt>
      <dd className="text-sm font-semibold text-gray-900 tabular-nums">{value}</dd>
    </div>
  )
}

function Endpoint({ title, e }) {
  if (!e) return null
  return (
    <div className="py-0.5 text-xs">
      <dt className="text-gray-500">{title}</dt>
      <dd className="text-gray-900">
        {e.airportCode ? (
          <>
            <b>{e.airportCode}</b> <span className="text-gray-500">{e.airportName}</span> · {TIME.format(new Date(e.time))} IST
          </>
        ) : (
          <span className="text-gray-600">{e.note}</span>
        )}
      </dd>
    </div>
  )
}

/**
 * Distance, time, speed and altitude worked out from the stored track of the selected aircraft (last hour).
 * Hidden when the server stores no history. Every figure comes from stored positions; holes in the recording
 * lower the figures and the panel says so.
 */
export default function FlightAnalytics({ icao24 }) {
  const { data, off, error } = usePolledJson(`/api/v1/aircraft/${encodeURIComponent(icao24)}/analytics`, 30_000)
  if (off) return null
  if (error && !data) return <p className="px-4 pb-2 text-xs text-gray-400">Flight analytics unavailable right now.</p>
  if (!data) return <p className="px-4 pb-2 text-xs text-gray-400">Working out flight figures…</p>
  const s = data.stats
  if (s.points === 0) return <p className="px-4 pb-2 text-xs text-gray-500">Flight analytics: no stored positions for this aircraft in the last hour.</p>

  return (
    <section className="border-t border-gray-100 px-4 py-2" aria-label="Flight analytics" data-testid="flight-analytics">
      <h3 className="mb-1 text-xs font-semibold text-gray-700">
        Flight analytics <span className="font-normal text-gray-400">· last hour of stored positions</span>
      </h3>
      <dl className="grid grid-cols-2 gap-1.5">
        <Stat testId="stat-distance" label="Distance flown" value={dash(s.distanceNm, (v) => `${n(v)} nm`)} />
        <Stat testId="stat-duration" label="Time on record" value={duration(s.coveredSec)} />
        <Stat testId="stat-avg-speed" label="Average speed (airborne)" hint="Distance between stored positions divided by the time between them. The top speed below is what the aircraft itself reported, so the two can differ a little." value={dash(s.avgSpeedKt, (v) => `${n(v)} kt`)} />
        <Stat testId="stat-max-speed" label="Top ground speed" hint="The highest ground speed the aircraft reported." value={dash(s.maxSpeedKt, (v) => `${n(v)} kt`)} />
        <Stat testId="stat-avg-alt" label="Average altitude" value={dash(s.avgAltitudeFt, (v) => `${n(v)} ft`)} />
        <Stat testId="stat-max-alt" label="Highest altitude" value={dash(s.maxAltitudeFt, (v) => `${n(v)} ft`)} />
      </dl>
      <dl className="mt-1.5">
        <Endpoint title="Departure" e={s.departure} />
        <Endpoint title="Arrival" e={s.arrival} />
      </dl>
      {s.coveragePct != null && (
        <p className="mt-1 text-[11px] text-gray-500">
          Recording covers {s.coveragePct}% of {duration(s.durationSec)} · {n(s.points)} positions
          {data.truncated && ' (only the first 10,000 were used)'}
        </p>
      )}
      {s.notes.map((note) => (
        <p key={note} className="mt-0.5 text-[11px] text-amber-700">{note}</p>
      ))}
      {data.simulated && <p className="mt-0.5 text-[11px] text-violet-700">Worked out from simulated positions, not a real flight.</p>}
    </section>
  )
}
