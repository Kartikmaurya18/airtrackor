import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import AircraftMap from './map/AircraftMap.jsx'
import StatusBar from './components/StatusBar.jsx'
import SearchBox from './components/SearchBox.jsx'
import AircraftPanel from './components/AircraftPanel.jsx'
import AirportPanel from './components/AirportPanel.jsx'
import Banner from './components/Banner.jsx'
import AboutDialog from './components/AboutDialog.jsx'
import FpsMeter from './components/FpsMeter.jsx'
import PlaybackBar, { formatIst } from './components/PlaybackBar.jsx'
import AccountMenu, { useAccount } from './components/AccountMenu.jsx'
import FilterPanel from './components/FilterPanel.jsx'
import WatchlistPanel from './components/WatchlistPanel.jsx'
import AlertsPanel from './components/AlertsPanel.jsx'
import AlertToasts from './components/AlertToasts.jsx'
import MonitorPanel from './components/MonitorPanel.jsx'
import AnalyticsPanel from './components/AnalyticsPanel.jsx'
import { notifyDesktop, useAlerts } from './lib/alerts.js'
import { createAircraftStore } from './live/aircraftStore.js'
import { createRestPollingFeed } from './live/restPollingFeed.js'
import { createBenchFeed } from './live/benchFeed.js'
import { createLiveSocketFeed } from './live/liveSocketFeed.js'
import { createPlaybackFeed } from './live/playbackFeed.js'
import { toBbox } from './live/viewport.js'
import { getJson } from './lib/api.js'
import { useCurrentFilter, useSaved } from './lib/saved.js'
import { readShare, shareUrl } from './lib/share.js'
import { useTheme } from './lib/theme.js'
import { isActive, matches, toMapFilter } from './live/filters.js'

const params = new URLSearchParams(window.location.search)
const BENCH = Number(params.get('bench')) || 0
// A shared link (?aircraft= or ?airport=), read once before the address bar follows the selection.
const SHARED = readShare(window.location.search)

// Back from Google sign-in: remember the outcome once, then clean the address bar.
const SIGN_IN_RESULT = params.has('signInFull')
  ? 'full'
  : params.has('signInFailed')
    ? 'failed'
    : params.has('signedIn')
      ? 'ok'
      : null
if (SIGN_IN_RESULT) {
  params.delete('signedIn')
  params.delete('signInFailed')
  params.delete('signInFull')
  const rest = params.toString()
  window.history.replaceState(null, '', window.location.pathname + (rest ? `?${rest}` : '') + window.location.hash)
}

// ?bench=5000: browser-only map test. ?transport=rest: Phase 1 polling fallback. Default: WebSocket.
function createFeed(store, onStatus) {
  if (BENCH > 0) return createBenchFeed({ store, onStatus, count: Math.min(BENCH, 100_000) })
  if (params.get('transport') === 'rest') return createRestPollingFeed({ store, onStatus })
  return createLiveSocketFeed({ store, onStatus })
}

/**
 * Details and track for the selected aircraft: stored history (database) if available, otherwise the
 * backend's in-memory session trail.
 */
function useSelectedAircraft(icao24) {
  const [info, setInfo] = useState(null)
  useEffect(() => {
    setInfo(null)
    if (!icao24 || BENCH > 0) return
    const controller = new AbortController()
    const id = encodeURIComponent(icao24)
    Promise.all([
      getJson(`/api/v1/aircraft/${id}`, { signal: controller.signal }),
      getJson(`/api/v1/aircraft/${id}/history`, { signal: controller.signal }),
    ]).then(([details, history]) => {
      const trail = details.ok ? details.data.trail.map((p) => [p.lon, p.lat]) : []
      const stored = history.ok ? history.data.points.map((p) => [p.lon, p.lat]) : []
      setInfo({
        details: details.ok ? details.data.aircraft : null,
        history: history.ok
          ? { status: stored.length ? 'stored' : 'none', count: history.data.count, from: history.data.points[0]?.time, gaps: history.data.gaps.length, sources: history.data.storedSources }
          : { status: history.disabled ? 'disabled' : 'error' },
        trail: stored.length >= 2 ? stored : trail,
      })
    }).catch(() => {})
    return () => controller.abort()
  }, [icao24])
  return info
}

/** Airline, probable flight number and usual route; looked up again if the callsign changes. */
function useFlightInfo(icao24, callsign) {
  const [flight, setFlight] = useState(null)
  useEffect(() => {
    setFlight(null)
    if (!icao24 || BENCH > 0) return
    const controller = new AbortController()
    getJson(`/api/v1/aircraft/${encodeURIComponent(icao24)}/flight`, { signal: controller.signal })
      .then((res) => setFlight(res.ok ? res.data.flight : { routeStatus: 'UNAVAILABLE', note: 'Flight information unavailable right now.' }))
      .catch(() => {})
    return () => controller.abort()
  }, [icao24, callsign])
  return flight
}

export default function App() {
  const [theme, toggleTheme] = useTheme()
  const store = useMemo(() => createAircraftStore(), [])
  const [status, setStatus] = useState({ transport: '', connection: 'connecting' })
  const [selectedId, setSelectedId] = useState(null)
  const [selectedAirport, setSelectedAirport] = useState(null)
  const [officialBoundary, setOfficialBoundary] = useState(false)
  const [aboutOpen, setAboutOpen] = useState(() => window.location.hash === '#about')
  const [mode, setMode] = useState('live') // 'live' or 'playback'
  const account = useAccount()
  const [signInNotice, setSignInNotice] = useState(SIGN_IN_RESULT)
  const saved = useSaved(account.me?.user?.id ?? null)
  const [filter, setFilter] = useCurrentFilter()
  const [sidePanel, setSidePanel] = useState(null) // 'filter' | 'watchlist' | 'alerts' | null
  const [alertTarget, setAlertTarget] = useState(null) // { icao24, label } when opened from an aircraft
  const [toasts, setToasts] = useState([])
  const [mapReady, setMapReady] = useState(false)
  const [monitorOpen, setMonitorOpen] = useState(false)
  const [analyticsOpen, setAnalyticsOpen] = useState(false)
  const [shareNotice, setShareNotice] = useState(null)
  const selectionMade = useRef(false)
  const onNewAlerts = useCallback((events) => {
    setToasts((t) => [...t, ...[...events].reverse()].slice(-5))
    notifyDesktop(events)
  }, [])
  const alerts = useAlerts(account.me?.user?.id ?? null, onNewAlerts)
  const dismissToast = useCallback((id) => setToasts((t) => t.filter((e) => e.id !== id)), [])
  const [, setTick] = useState(0)
  const feedRef = useRef(null)
  const mapRef = useRef(null)
  const maxSpanRef = useRef(60)
  const lastViewRef = useRef(null) // [bbox, zoom]: handed to a new feed when switching live <-> playback
  const selectedInfo = useSelectedAircraft(selectedId)

  // Playback draws the selected aircraft's trail up to the playback time (needs its recorded track).
  useEffect(() => {
    if (mode === 'playback') feedRef.current?.track?.(selectedId)
  }, [mode, selectedId, status.playback?.ready])

  const onStatus = useCallback((patch) => {
    if (patch.limits?.maxBboxSpanDeg) maxSpanRef.current = patch.limits.maxBboxSpanDeg
    setStatus((s) => ({ ...s, ...patch }))
  }, [])

  useEffect(() => {
    const feed =
      mode === 'playback'
        ? createPlaybackFeed({ store, onStatus, maxSpanDeg: maxSpanRef.current })
        : createFeed(store, onStatus)
    feedRef.current = feed
    feed.start()
    if (lastViewRef.current) feed.setViewport(...lastViewRef.current)
    return () => {
      feed.stop()
      store.applySnapshot([], Date.now()) // the next feed starts from an empty map
    }
  }, [store, onStatus, mode])

  // Re-render panels once per second (ages change), and immediately when the selected aircraft changes.
  useEffect(() => {
    const t = setInterval(() => setTick((n) => n + 1), 1000)
    const off = store.onChange((ids) => {
      if (selectedId && ids.has(selectedId)) setTick((n) => n + 1)
    })
    return () => {
      clearInterval(t)
      off()
    }
  }, [store, selectedId])

  const onViewportChange = useCallback((bounds, center, zoom) => {
    lastViewRef.current = [toBbox(bounds, center, maxSpanRef.current), zoom]
    feedRef.current?.setViewport(...lastViewRef.current)
  }, [])

  const selectAircraft = useCallback((id) => {
    setSelectedId(id)
    if (id) setSelectedAirport(null)
  }, [])
  const selectAirport = useCallback((code) => {
    setSelectedAirport(code)
    if (code) setSelectedId(null)
  }, [])

  const onPickAircraft = useCallback((a) => {
    selectAircraft(a.icao24)
    mapRef.current?.flyTo({ center: [a.lon, a.lat], zoom: Math.max(mapRef.current.getZoom(), 9) })
  }, [selectAircraft])
  const onPickAirport = useCallback((a) => {
    selectAirport(a.iataCode ?? a.icaoCode ?? a.ident)
    mapRef.current?.flyTo({ center: [a.lon, a.lat], zoom: Math.max(mapRef.current.getZoom(), 9.5) })
  }, [selectAirport])

  // "Watchlist only" needs the watchlist, so it is ignored while signed out.
  const effectiveFilter = useMemo(
    () => (filter.watchlistOnly && !saved.enabled ? { ...filter, watchlistOnly: false } : filter),
    [filter, saved.enabled],
  )
  const filterOn = isActive(effectiveFilter)
  const mapFilter = useMemo(
    () => toMapFilter(effectiveFilter, saved.watchedAircraft, selectedId),
    [effectiveFilter, saved.watchedAircraft, selectedId],
  )

  let newestAgeMs = null
  let matching = 0
  for (const a of store.values()) {
    const age = store.ageMs(a)
    if (newestAgeMs == null || age < newestAgeMs) newestAgeMs = age
    if (filterOn && matches(a, effectiveFilter, saved.watchedAircraft)) matching++
  }
  const summary = { count: store.size(), stale: store.staleCount(), newestAgeMs, matching: filterOn ? matching : null }
  const selected = selectedId ? store.get(selectedId) : null
  const synthetic = status.source?.synthetic
  const flight = useFlightInfo(selectedId, selected?.callsign)
  const signInAvailable = (account.me?.signIn?.length ?? 0) > 0

  const toggleWatch = (kind, ref, label) => {
    if (!saved.enabled) return null
    const item = saved.findWatch(kind, ref)
    return { watching: !!item, toggle: () => (item ? saved.removeWatch(item.id) : saved.addWatch(kind, ref, label)) }
  }

  // Watchlist: find an aircraft wherever the server tracks it (not only in view), or go to an airport.
  const findAircraft = async (w) => {
    const here = store.get(w.ref)
    if (here) {
      onPickAircraft(here)
      return null
    }
    const res = await getJson(`/api/v1/aircraft/${encodeURIComponent(w.ref)}`)
    if (res.ok) {
      onPickAircraft(res.data.aircraft)
      return null
    }
    return res.status === 404 ? `${w.label ?? w.ref.toUpperCase()} is not being tracked right now.` : 'Could not look it up. Please try again.'
  }
  const findAirport = async (w) => {
    const res = await getJson(`/api/v1/airports/${encodeURIComponent(w.ref)}`)
    if (!res.ok) return res.status === 404 ? `${w.ref} was not found.` : 'Airport details unavailable right now.'
    onPickAirport(res.data.airport)
    return null
  }

  // Open what a shared link points to, once the map is there.
  const openShared = useRef(null)
  openShared.current = async () => {
    if (SHARED.aircraft) setShareNotice(await findAircraft({ ref: SHARED.aircraft, label: null }))
    else if (SHARED.airport) setShareNotice(await findAirport({ ref: SHARED.airport }))
  }
  useEffect(() => {
    if (mapReady) openShared.current()
  }, [mapReady])

  // The address bar follows the selection, so it can be copied or bookmarked.
  useEffect(() => {
    if (selectedId || selectedAirport) selectionMade.current = true
    if (!selectionMade.current) return
    window.history.replaceState(null, '', shareUrl(window.location.href, { aircraft: selectedId, airport: selectedAirport }))
  }, [selectedId, selectedAirport])

  return (
    <div className="relative h-full w-full overflow-hidden">
      <AircraftMap
        store={store}
        theme={theme}
        selectedId={selectedId}
        selectedAirport={selectedAirport}
        baseTrail={selectedInfo?.trail}
        playbackTrail={mode === 'playback' && selectedId ? (status.playback?.trail ?? []) : null}
        filter={mapFilter}
        watched={saved.watchedAircraft}
        onSelect={(id) => {
          selectAircraft(id)
          if (!id) setSelectedAirport(null)
        }}
        onSelectAirport={selectAirport}
        onBoundary={setOfficialBoundary}
        onViewportChange={onViewportChange}
        onMapReady={(m) => {
          mapRef.current = m
          setMapReady(true)
          // Dev-only hook for end-to-end tests; stripped from production builds.
          if (import.meta.env.DEV) window.__aerotrack = { map: m, store }
        }}
      />

      <div className="pointer-events-none absolute inset-x-3 top-3 flex flex-wrap items-start gap-3">
        <div className="flex flex-col items-start gap-2">
          <div className="pointer-events-auto rounded-lg bg-gray-900 px-3 py-2 text-white shadow-lg">
            <h1 className="text-sm leading-tight font-semibold tracking-wide">AeroTrack India</h1>
            <p className="text-[11px] text-gray-400">Private prototype</p>
            {BENCH === 0 && (
              <button
                type="button"
                onClick={() => setMode((m) => (m === 'live' ? 'playback' : 'live'))}
                className="mt-1 rounded bg-white/10 px-2 py-0.5 text-[11px] font-medium hover:bg-white/20"
              >
                {mode === 'live' ? '⏪ Playback' : '● Back to live'}
              </button>
            )}
            {BENCH === 0 && (
              <button
                type="button"
                aria-expanded={monitorOpen}
                onClick={() => { setMonitorOpen((o) => !o); setAnalyticsOpen(false) }}
                className={`mt-1 ml-1 rounded px-2 py-0.5 text-[11px] font-medium ${monitorOpen ? 'bg-white text-gray-900' : 'bg-white/10 hover:bg-white/20'}`}
              >
                Monitor
              </button>
            )}
            {BENCH === 0 && (
              <button
                type="button"
                aria-expanded={analyticsOpen}
                onClick={() => { setAnalyticsOpen((o) => !o); setMonitorOpen(false) }}
                className={`mt-1 ml-1 rounded px-2 py-0.5 text-[11px] font-medium ${analyticsOpen ? 'bg-white text-gray-900' : 'bg-white/10 hover:bg-white/20'}`}
              >
                Analytics
              </button>
            )}
            <button
              type="button"
              onClick={toggleTheme}
              aria-pressed={theme === 'dark'}
              aria-label={theme === 'dark' ? 'Switch to light mode' : 'Switch to dark mode'}
              title={theme === 'dark' ? 'Light mode' : 'Dark mode'}
              data-testid="theme-toggle"
              className="mt-1 ml-1 rounded bg-white/10 px-2 py-0.5 text-[11px] font-medium hover:bg-white/20"
            >
              {theme === 'dark' ? '☀ Light' : '☾ Dark'}
            </button>
            {BENCH === 0 && (
              <div className="mt-1 flex gap-1">
                {[
                  ['filter', filterOn ? 'Filter · on' : 'Filter'],
                  ['watchlist', saved.enabled ? `Watchlist · ${saved.watchlist.length}` : 'Watchlist'],
                  ['alerts', alerts.unread > 0 ? `Alerts · ${alerts.unread} new` : 'Alerts'],
                ].map(([id, label]) => (
                  <button
                    key={id}
                    type="button"
                    aria-expanded={sidePanel === id}
                    onClick={() => setSidePanel((p) => (p === id ? null : id))}
                    className={`rounded px-2 py-0.5 text-[11px] font-medium ${
                      sidePanel === id
                        ? 'bg-white text-gray-900'
                        : (id === 'filter' && filterOn) || (id === 'alerts' && alerts.unread > 0)
                          ? 'bg-sky-600 hover:bg-sky-500'
                          : 'bg-white/10 hover:bg-white/20'
                    }`}
                  >
                    {label}
                  </button>
                ))}
              </div>
            )}
            {BENCH === 0 && (
              <div className="mt-1.5">
                <AccountMenu account={account} />
              </div>
            )}
            {shareNotice && (
            <p className="mt-1 max-w-48 text-[11px] text-amber-300" role="status">
              {shareNotice}{' '}
              <button type="button" className="underline" onClick={() => setShareNotice(null)}>
                OK
              </button>
            </p>
          )}
          {signInNotice && (
              <p className="mt-1 max-w-48 text-[11px] text-amber-300" role="status">
                {signInNotice === 'full'
                ? 'AeroTrack has reached its limit of accounts for now.'
                : signInNotice === 'failed'
                  ? 'Sign-in did not complete. Please try again.'
                  : 'Signed in.'}{' '}
                <button type="button" className="underline" onClick={() => setSignInNotice(null)}>
                  OK
                </button>
              </p>
            )}
          </div>
          {sidePanel && (
            <div className="pointer-events-none">
              {sidePanel === 'alerts' ? (
                <AlertsPanel
                  alerts={alerts}
                  saved={saved}
                  account={account}
                  signInAvailable={signInAvailable}
                  synthetic={!!synthetic}
                  target={alertTarget}
                  onFindAircraft={findAircraft}
                  onClose={() => setSidePanel(null)}
                />
              ) : sidePanel === 'filter' ? (
                <FilterPanel
                  filter={filter}
                  onChange={setFilter}
                  counts={{ matching, total: summary.count }}
                  saved={saved}
                  signInAvailable={signInAvailable}
                  onClose={() => setSidePanel(null)}
                />
              ) : (
                <WatchlistPanel
                  saved={saved}
                  signInAvailable={signInAvailable}
                  inView={(id) => store.get(id) != null}
                  onFindAircraft={findAircraft}
                  onFindAirport={findAirport}
                  onClose={() => setSidePanel(null)}
                />
              )}
            </div>
          )}
        </div>
        <SearchBox onPickAircraft={onPickAircraft} onPickAirport={onPickAirport} disabled={BENCH > 0} />
        <StatusBar status={status} summary={summary} />
        {BENCH > 0 && <FpsMeter />}
      </div>

      {monitorOpen && <MonitorPanel onClose={() => setMonitorOpen(false)} />}
      {analyticsOpen && <AnalyticsPanel onClose={() => setAnalyticsOpen(false)} />}

      {mode === 'playback' && (
        <div className="pointer-events-none absolute top-20 left-1/2 -translate-x-1/2 rounded-full bg-amber-500/95 px-4 py-1 text-xs font-semibold tracking-wide text-amber-950 shadow-lg">
          PLAYBACK · {formatIst(status.playback?.time)}
          {status.playback?.simulated && <span> · SIMULATED, not real aircraft</span>}
        </div>
      )}

      {mode === 'live' && synthetic && (
        <div className="pointer-events-none absolute top-20 left-1/2 -translate-x-1/2 rounded-full bg-violet-700/90 px-4 py-1 text-xs font-semibold tracking-wide text-white shadow-lg">
          SIMULATED TRAFFIC · not real aircraft
        </div>
      )}

      <div className="pointer-events-none absolute right-3 bottom-28 left-3 flex justify-center">
        {mode === 'live' && <Banner status={status} />}
      </div>

      {mode === 'playback' && (
        <div className="pointer-events-none absolute right-3 bottom-16 left-3 flex justify-center">
          <PlaybackBar
            playback={status.playback}
            controls={{
              play: () => feedRef.current?.play?.(),
              pause: () => feedRef.current?.pause?.(),
              seek: (t) => feedRef.current?.seek?.(t),
              setSpeed: (x) => feedRef.current?.setSpeed?.(x),
              rewind: () => feedRef.current?.rewind?.(),
              setWindow: (a, b) => feedRef.current?.setWindow?.(a, b) ?? null,
              setFocus: (on) => feedRef.current?.setFocus?.(on),
            }}
            selectedId={selectedId}
            selectedLabel={selected?.callsign ?? null}
            onExit={() => setMode('live')}
          />
        </div>
      )}

      {selectedId && (
        <div className="pointer-events-none absolute top-20 right-3">
          <AircraftPanel
            icao24={selectedId}
            aircraft={selected}
            details={selectedInfo?.details}
            history={selectedInfo?.history}
            flight={flight}
            ageMs={selected ? store.ageMs(selected) : null}
            stale={selected ? store.isStale(selectedId) : false}
            watch={toggleWatch('aircraft', selectedId, selected?.callsign ?? selectedInfo?.details?.registration)}
            onAlert={
              alerts.enabled
                ? () => {
                    setAlertTarget({ icao24: selectedId, label: selected?.callsign ?? selectedInfo?.details?.registration ?? null })
                    setSidePanel('alerts')
                  }
                : undefined
            }
            onClose={() => setSelectedId(null)}
          />
        </div>
      )}

      <AlertToasts
        toasts={toasts}
        onDismiss={dismissToast}
        onOpen={(e) => {
          dismissToast(e.id)
          findAircraft({ ref: e.icao24, label: null })
        }}
      />

      {aboutOpen && (
        <AboutDialog
          live={status.source ? !status.source.synthetic : false}
          officialBoundary={officialBoundary}
          onClose={() => {
            setAboutOpen(false)
            if (window.location.hash === '#about') history.replaceState(null, '', window.location.pathname + window.location.search)
          }}
        />
      )}

      {selectedAirport && (
        <div className="pointer-events-none absolute top-20 right-3">
          <AirportPanel
            code={selectedAirport}
            onClose={() => setSelectedAirport(null)}
            onSelectAircraft={(a) => onPickAircraft(a)}
            watch={(a) => toggleWatch('airport', selectedAirport, a.name)}
          />
        </div>
      )}

      <div className="pointer-events-auto absolute bottom-9 left-3 rounded bg-white/90 px-2 py-1 text-[11px] text-gray-600 shadow">
        {status.source?.attributionUrl ? (
          <>
            Aircraft data:{' '}
            <a href={status.source.attributionUrl} target="_blank" rel="noreferrer" className="text-sky-700 underline">
              {status.source.attribution?.replace(/^Data:\s*/, '') ?? status.source.id}
            </a>
            {status.source.usageNote && <span className="text-gray-400"> · {status.source.usageNote}</span>}
          </>
        ) : (
          (status.source?.attribution ?? 'Aircraft data: waiting for source')
        )}
        <span className="text-gray-400"> · Airports: OurAirports · </span>
        <button type="button" onClick={() => setAboutOpen(true)} className="text-sky-700 underline">
          About &amp; privacy
        </button>
      </div>
    </div>
  )
}
