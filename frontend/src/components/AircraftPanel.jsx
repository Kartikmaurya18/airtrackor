import { fmt } from '../lib/format.js'
import WatchButton from './WatchButton.jsx'
import ShareButton from './ShareButton.jsx'
import FlightAnalytics from './FlightAnalytics.jsx'

const stripNulls = (o) => Object.fromEntries(Object.entries(o).filter(([, v]) => v !== undefined))

function Row({ label, children, mono }) {
  return (
    <div className="flex justify-between gap-4 border-b border-gray-100 py-1.5 last:border-0">
      <dt className="text-gray-500">{label}</dt>
      <dd className={`text-right text-gray-900 ${mono ? 'font-mono' : ''}`}>{children}</dd>
    </div>
  )
}

/** Says where the drawn track comes from. */
function HistoryLine({ history }) {
  if (!history) return null
  const text = {
    stored: () => `Track from stored history: ${history.count} points since ${new Date(history.from).toLocaleTimeString('en-IN', { hour: '2-digit', minute: '2-digit' })}${history.gaps ? ` (${history.gaps} gap${history.gaps > 1 ? 's' : ''})` : ''}.`,
    none: () => `No stored history for this aircraft (stored sources: ${history.sources?.join(', ') || 'none'}). Showing the session trail.`,
    disabled: () => 'History storage is off on this server. Showing the session trail.',
    error: () => 'History unavailable right now. Showing the session trail.',
  }[history.status]
  return <p className="px-4 pb-2 text-xs text-gray-500">{text?.()}</p>
}

const code = (a) => a.iata ?? a.icao ?? a.code
const place = (a) => a.city ?? a.name ?? code(a)

/** Usual route for the callsign (community data), with a warning when the position does not fit it. */
function RouteBlock({ flight }) {
  if (!flight) return <p className="px-4 py-2 text-xs text-gray-400">Looking up flight…</p>
  if (flight.routeStatus !== 'FOUND') {
    const text = flight.routeStatus === 'NOT_FOUND' ? 'Route: not known for this callsign.' : flight.note
    return <p className="border-b border-gray-100 px-4 py-2 text-xs text-gray-500">{text}</p>
  }
  const warn = flight.plausible === false
  return (
    <div className={`border-b border-gray-100 px-4 py-2 ${warn ? 'bg-amber-50' : ''}`}>
      <p className="text-base font-semibold tracking-wide text-gray-900" title={flight.route.map((a) => a.name).filter(Boolean).join(' → ')}>
        {flight.route.map(code).join(' → ')}
      </p>
      <p className="text-xs text-gray-600">{flight.route.map(place).join(' → ')}</p>
      <p className={`mt-1 text-[11px] ${warn ? 'text-amber-800' : 'text-gray-400'}`}>{flight.note}</p>
    </div>
  )
}

/**
 * Details for the selected aircraft. Missing values show as a dash, never zero.
 * Live fields come from the stream (store); registration, type and source type come from the REST details
 * (the stream is kept small and does not carry them).
 */
export default function AircraftPanel({ aircraft: live, details, history, flight, icao24, ageMs, stale, watch, onAlert, onClose }) {
  const aircraft = live ? { ...details, ...stripNulls(live) } : null
  return (
    <aside className="pointer-events-auto max-h-[calc(100vh-7rem)] w-80 max-w-[calc(100vw-1.5rem)] overflow-y-auto rounded-lg bg-white text-sm shadow-xl ring-1 ring-black/5">
      <header className="flex items-start justify-between gap-2 border-b border-gray-100 px-4 py-3">
        <div>
          <h2 className="text-lg leading-tight font-semibold text-gray-900" title={flight?.flightNumber ? 'Probable flight number, derived from the callsign' : undefined}>
            {flight?.flightNumber ?? aircraft?.callsign ?? icao24.toUpperCase()}
          </h2>
          {flight?.airline && (
            <p className="text-xs text-gray-600">
              {flight.airline.name}
              {aircraft?.callsign ? ` · callsign ${aircraft.callsign}` : ''}
            </p>
          )}
          <p className="font-mono text-xs text-gray-500">
            {icao24}
            {aircraft?.nonIcao && ' · non-ICAO address'}
          </p>
        </div>
        <div className="flex items-start gap-1">
          <ShareButton aircraft={icao24} />
          <WatchButton watch={watch} />
          {onAlert && (
            <button
              type="button"
              onClick={onAlert}
              title="Get an alert when this aircraft takes off, lands or comes near an airport"
              className="rounded px-1.5 py-0.5 text-xs font-medium whitespace-nowrap text-gray-600 ring-1 ring-gray-300 hover:bg-gray-100"
            >
              🔔 Alert
            </button>
          )}
          <button
            type="button"
            onClick={onClose}
            className="rounded p-1 text-gray-400 hover:bg-gray-100 hover:text-gray-700"
            aria-label="Close details"
          >
            ✕
          </button>
        </div>
      </header>

      {!aircraft ? (
        <p className="px-4 py-3 text-gray-500">
          No longer in view or no longer tracked. It may have left the area or stopped reporting.
        </p>
      ) : (
        <>
          <RouteBlock flight={flight} />
          {stale && (
            <p className="bg-amber-50 px-4 py-2 text-xs text-amber-800">
              Position is {fmt.age(ageMs)} old. Shown faded; it is not moving on screen.
            </p>
          )}
          <dl className="px-4 py-2">
            <Row label="Registration">{fmt.text(aircraft.registration)}</Row>
            <Row label="Type">{fmt.text(aircraft.typeCode)}</Row>
            <Row label="Altitude (baro)">{fmt.altitude(aircraft)}</Row>
            <Row label="Ground speed">{fmt.speed(aircraft.groundSpeedKt)}</Row>
            <Row label="Track">{fmt.track(aircraft.trackDeg)}</Row>
            <Row label="Vertical rate">{fmt.verticalRate(aircraft.verticalRateFpm)}</Row>
            <Row label="Squawk" mono>{fmt.text(aircraft.squawk)}</Row>
            <Row label="Position" mono>
              {fmt.coord(aircraft.lat)}, {fmt.coord(aircraft.lon)}
            </Row>
            <Row label="Position age">{fmt.age(ageMs)}</Row>
            <Row label="Source">
              {aircraft.source}
              {aircraft.sourceType && aircraft.sourceType !== aircraft.source ? ` (${aircraft.sourceType})` : ''}
            </Row>
          </dl>
          <HistoryLine history={history} />
          <FlightAnalytics icao24={icao24} />
          {aircraft.synthetic && (
            <p className="rounded-b-lg bg-violet-50 px-4 py-2 text-xs text-violet-800">
              Simulated aircraft. Not a real flight.
            </p>
          )}
          <p className="px-4 pb-3 text-xs text-gray-400">
            {flight?.source ? `Airline and route: ${flight.source}. ` : ''}No schedule, delay or flight status.
          </p>
        </>
      )}
    </aside>
  )
}
