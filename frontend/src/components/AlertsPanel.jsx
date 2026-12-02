import { useEffect, useState } from 'react'
import { KIND_LABEL, describeRule } from '../lib/alerts.js'
import { sendJson } from '../lib/api.js'

const input = 'w-full rounded border border-gray-300 px-2 py-1 text-xs focus:border-sky-500 focus:outline-none'

const when = (iso) =>
  new Date(iso).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })

/**
 * "Also e-mail me my alerts". Shown when the server can send e-mail. Off until the user turns it on; every e-mail
 * has an unsubscribe link.
 */
function EmailAlerts({ account }) {
  const me = account?.me
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)
  if (!me?.emailAlertsAvailable || !me.user) return null
  const email = me.user.email
  async function change(enabled) {
    setBusy(true)
    setError(null)
    const res = await sendJson('PUT', '/api/v1/me/email-alerts', { enabled })
    setBusy(false)
    if (!res.ok) {
      setError(res.data?.detail ?? 'Could not change this. Please try again.')
      return
    }
    account.refresh()
  }
  return (
    <div>
      <label className={`flex items-center gap-2 ${email ? '' : 'text-gray-400'}`}>
        <input type="checkbox" disabled={busy || !email} checked={me.user.emailAlerts} onChange={(e) => change(e.target.checked)} />
        Also e-mail me my alerts
      </label>
      <p className="mt-0.5 text-[11px] text-gray-400">
        {email ? `Sent to ${email}. At most 20 a day; every e-mail has an unsubscribe link.` : 'Your account has no verified e-mail address.'}
      </p>
      {error && <p className="mt-0.5 text-red-700">{error}</p>}
    </div>
  )
}

function DesktopNotifications() {
  const supported = typeof Notification !== 'undefined'
  const [permission, setPermission] = useState(supported ? Notification.permission : 'unsupported')
  if (!supported) return null
  if (permission === 'granted') return <p className="text-[11px] text-gray-400">Desktop notifications are on while this tab is open.</p>
  if (permission === 'denied') return <p className="text-[11px] text-gray-400">Desktop notifications are blocked in your browser settings.</p>
  return (
    <button
      type="button"
      onClick={() => Notification.requestPermission().then(setPermission)}
      className="text-[11px] text-sky-700 underline"
    >
      Also show desktop notifications
    </button>
  )
}

/**
 * Alerts: what fired recently, the user's alert rules, and a form to add one. `target` preselects an aircraft
 * (opened from the aircraft panel). Choices: aircraft on the watchlist plus the target.
 */
export default function AlertsPanel({ alerts, saved, account, signInAvailable, synthetic, target, onFindAircraft, onClose }) {
  const aircraftChoices = [
    ...(target && !saved.watchlist.some((w) => w.kind === 'aircraft' && w.ref === target.icao24)
      ? [{ ref: target.icao24, label: target.label }]
      : []),
    ...saved.watchlist.filter((w) => w.kind === 'aircraft'),
  ]
  const [icao24, setIcao24] = useState(target?.icao24 ?? aircraftChoices[0]?.ref ?? '')
  const [kind, setKind] = useState('takeoff')
  const [airport, setAirport] = useState('')
  const [radius, setRadius] = useState(10)
  const [message, setMessage] = useState(null)
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    if (target?.icao24) setIcao24(target.icao24)
  }, [target?.icao24])

  // Opening the panel marks everything as read.
  const { unread, markAllRead } = alerts
  useEffect(() => {
    if (unread > 0) markAllRead()
  }, [unread, markAllRead])

  if (!alerts.enabled) {
    return (
      <aside aria-label="Alerts" className="pointer-events-auto w-72 max-w-[calc(100vw-1.5rem)] rounded-lg bg-white text-xs text-gray-700 shadow-xl ring-1 ring-black/5">
        <Header onClose={onClose} />
        <p className="px-3 py-3 text-gray-500">
          {signInAvailable ? 'Sign in to get alerts when aircraft take off, land or come near an airport.' : 'Alerts are not available on this server.'}
        </p>
      </aside>
    )
  }

  // Until the user picks one: the first choice (the watchlist may load after the panel opens).
  const chosen = aircraftChoices.some((c) => c.ref === icao24) ? icao24 : (aircraftChoices[0]?.ref ?? '')
  const labelOf = (ref) => aircraftChoices.find((c) => c.ref === ref)?.label ?? null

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
      aria-label="Alerts"
      className="pointer-events-auto max-h-[calc(100vh-7rem)] w-80 max-w-[calc(100vw-1.5rem)] overflow-auto rounded-lg bg-white text-xs text-gray-700 shadow-xl ring-1 ring-black/5"
    >
      <Header onClose={onClose} />

      <section className="border-b border-gray-100 px-3 py-3">
        <p className="mb-1.5 font-medium text-gray-900">Recent</p>
        {alerts.events.length === 0 ? (
          <p className="text-gray-500">No alerts yet.</p>
        ) : (
          <ul className="max-h-48 space-y-0.5 overflow-auto">
            {alerts.events.map((e) => (
              <li key={e.id}>
                <button
                  type="button"
                  onClick={async () => setMessage(await onFindAircraft({ ref: e.icao24, label: null }))}
                  className={`w-full rounded px-1.5 py-1 text-left hover:bg-gray-100 ${e.read ? '' : 'bg-amber-50'}`}
                >
                  <span className="block text-gray-900">{e.message}</span>
                  <span className="text-[11px] text-gray-400">{when(e.createdAt)}</span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="border-b border-gray-100 px-3 py-3">
        <p className="mb-1.5 font-medium text-gray-900">Your alerts</p>
        {alerts.rules.length === 0 && <p className="text-gray-500">None yet.</p>}
        <ul className="space-y-0.5">
          {alerts.rules.map((r) => (
            <li key={r.id} className="flex items-center gap-1">
              <span className="min-w-0 flex-1 truncate px-1.5 py-1">
                <span className="font-medium text-gray-900">{r.label ?? r.icao24.toUpperCase()}</span>
                <span className="text-gray-500"> · {describeRule(r)}</span>
              </span>
              <button
                type="button"
                disabled={busy}
                onClick={() => run(() => alerts.deleteRule(r.id))}
                className="rounded px-1.5 py-1 text-gray-400 hover:bg-red-50 hover:text-red-700"
                aria-label={`Delete alert ${r.label ?? r.icao24}: ${describeRule(r)}`}
              >
                ✕
              </button>
            </li>
          ))}
        </ul>
      </section>

      <section className="px-3 py-3">
        <p className="mb-1.5 font-medium text-gray-900">New alert</p>
        {synthetic && (
          <p className="mb-2 rounded bg-violet-50 px-2 py-1 text-[11px] text-violet-900">
            Demo traffic: aircraft wait on the ground at Mumbai's runway (zoom in near BOM) and take off about every
            minute or two. Open one, press <b>🔔 Alert</b>, choose <b>Takes off</b> and watch it fire.
          </p>
        )}
        {aircraftChoices.length === 0 ? (
          <p className="text-gray-500">
            Add an aircraft to your watchlist first (open it and press <b>☆ Watch</b>), or open an aircraft and press{' '}
            <b>🔔 Alert</b>.
          </p>
        ) : (
          <form
            className="space-y-2"
            onSubmit={(e) => {
              e.preventDefault()
              run(() =>
                alerts.addRule({
                  kind,
                  icao24: chosen,
                  label: labelOf(chosen),
                  ...(kind === 'near_airport' ? { airportCode: airport.trim(), radiusNm: Number(radius) } : {}),
                }),
              )
            }}
          >
            <label className="block">
              <span className="mb-0.5 block text-gray-500">When</span>
              <select aria-label="Aircraft" className={input} value={chosen} onChange={(e) => setIcao24(e.target.value)}>
                {aircraftChoices.map((c) => (
                  <option key={c.ref} value={c.ref}>
                    {c.label ? `${c.label} (${c.ref})` : c.ref.toUpperCase()}
                  </option>
                ))}
              </select>
            </label>
            <select aria-label="Event" className={input} value={kind} onChange={(e) => setKind(e.target.value)}>
              {Object.entries(KIND_LABEL).map(([k, label]) => (
                <option key={k} value={k}>
                  {label}
                </option>
              ))}
            </select>
            {kind === 'near_airport' && (
              <div className="flex items-center gap-2">
                <input
                  aria-label="Airport code"
                  className={`${input} uppercase`}
                  placeholder="Airport, e.g. BOM"
                  maxLength={16}
                  value={airport}
                  onChange={(e) => setAirport(e.target.value)}
                />
                <input
                  aria-label="Radius in nautical miles"
                  type="number"
                  min={2}
                  max={100}
                  className={`${input} w-20`}
                  value={radius}
                  onChange={(e) => setRadius(e.target.value)}
                />
                <span className="text-gray-400">nm</span>
              </div>
            )}
            <button
              type="submit"
              disabled={busy || !chosen || (kind === 'near_airport' && !airport.trim())}
              className="rounded bg-gray-900 px-2 py-1 text-white hover:bg-gray-700 disabled:bg-gray-300"
            >
              Create alert
            </button>
          </form>
        )}
        {message && <p className="mt-1.5 text-red-700">{message}</p>}
        <div className="mt-3 space-y-1 border-t border-gray-100 pt-2">
          <EmailAlerts account={account} />
          <DesktopNotifications />
          <p className="text-[11px] text-gray-400">
            Alerts are checked on the server every few seconds while it is running. On the free plan the server sleeps
            after 15 minutes without visitors, and nothing is checked while it sleeps.
          </p>
        </div>
      </section>
    </aside>
  )
}

function Header({ onClose }) {
  return (
    <header className="flex items-center justify-between border-b border-gray-100 px-3 py-2">
      <h2 className="text-sm font-semibold text-gray-900">Alerts</h2>
      <button type="button" onClick={onClose} className="rounded p-1 text-gray-400 hover:bg-gray-100 hover:text-gray-700" aria-label="Close alerts">
        ✕
      </button>
    </header>
  )
}
