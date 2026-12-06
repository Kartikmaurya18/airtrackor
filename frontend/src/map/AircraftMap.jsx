import { useEffect, useRef } from 'react'
import { Map as MapLibreMap, NavigationControl, ScaleControl, AttributionControl, setWorkerUrl } from 'maplibre-gl'
// MapLibre 6 ships its web worker as a separate, self-contained module and finds it relative to its own URL,
// which breaks under Vite's dependency pre-bundling. Let Vite emit the file and point MapLibre at it.
import workerUrl from 'maplibre-gl/dist/maplibre-gl-worker.mjs?url'
import { addAircraftIcons } from './aircraftIcon.js'
import { addAircraftLayers, applyDiff, AIRCRAFT_LAYER, AIRCRAFT_SOURCE, LABEL_LAYER, TRAIL_SOURCE, EMPTY } from './layers.js'
import { addAirportLayers, createAirportLoader, AIRPORT_LAYER, AIRPORT_SOURCE } from './airportLayer.js'
import { applyBoundaryView } from './boundaries.js'

setWorkerUrl(workerUrl)

// OpenFreeMap: free vector tiles, no key. Check Indian boundary depiction before any public release (HLD 5).
const STYLE_URLS = {
  light: 'https://tiles.openfreemap.org/styles/positron',
  dark: 'https://tiles.openfreemap.org/styles/dark',
}
const MUMBAI = [72.8656, 19.0896]

/**
 * Owns the MapLibre map. Aircraft changes flow store -> takeDirty() -> updateData, batched to one
 * animation frame; React never renders per aircraft.
 *
 * baseTrail: [[lon, lat], ...] for the selected aircraft (stored history or session trail), extended live here.
 * filter: MapLibre filter expression for the aircraft layers (filters.js toMapFilter), or null for all.
 * watched: Set of icao24 on the user's watchlist, drawn with an amber halo.
 */
export default function AircraftMap({
  store, selectedId, selectedAirport, baseTrail, playbackTrail = null, filter = null, watched, onSelect, onSelectAirport, onViewportChange,
  onMapReady, onBoundary, theme = 'light',
}) {
  const containerRef = useRef(null)
  const mapRef = useRef(null)
  const selectedRef = useRef(selectedId)
  const airportRef = useRef(selectedAirport)
  const trailRef = useRef([])
  const playbackTrailRef = useRef(null)
  const filterRef = useRef(filter)
  const watchedRef = useRef(new Set())
  const themeRef = useRef(theme)
  const callbacks = useRef({})
  callbacks.current = { onSelect, onSelectAirport, onViewportChange, onMapReady, onBoundary }

  // Create the map once.
  useEffect(() => {
    const map = new MapLibreMap({
      container: containerRef.current,
      style: STYLE_URLS[themeRef.current] ?? STYLE_URLS.light,
      center: MUMBAI,
      zoom: 7,
      maxPitch: 0,
      attributionControl: false,
    })
    mapRef.current = map
    map.addControl(new AttributionControl({ compact: false }), 'bottom-right')
    map.addControl(new NavigationControl({ visualizePitch: false }), 'bottom-right')
    map.addControl(new ScaleControl({ unit: 'nautical' }), 'bottom-left')
    map.dragRotate.disable()
    map.touchZoomRotate.disableRotation()

    const inSource = new Set()
    const airports = createAirportLoader(map)
    let frame = 0
    let unsubscribe = () => {}
    let sweepTimer = 0
    let viewportTimer = 0

    const flush = () => {
      frame = 0
      const source = map.getSource(AIRCRAFT_SOURCE)
      if (!source) return
      const dirty = store.takeDirty()
      const sel = selectedRef.current
      // In playback the trail is drawn by the playback feed (up to the playback time); nothing is appended here.
      if (sel && dirty.upserts.has(sel) && !playbackTrailRef.current) {
        const a = dirty.upserts.get(sel)
        const last = trailRef.current.at(-1)
        if (!last || last[0] !== a.lon || last[1] !== a.lat) {
          trailRef.current = [...trailRef.current, [a.lon, a.lat]]
          setTrail(map, trailRef.current)
        }
      }
      applyDiff(source, inSource, dirty, store.isStale)
    }
    const scheduleFlush = () => {
      if (!frame) frame = requestAnimationFrame(flush)
    }

    const emitViewport = () => {
      clearTimeout(viewportTimer)
      // Send new bounds only after a short pause in panning/zooming (HLD 3.3 step 5).
      viewportTimer = setTimeout(() => {
        callbacks.current.onViewportChange?.(map.getBounds(), map.getCenter(), map.getZoom())
        airports.load()
      }, 250)
    }

    // Set up on 'style.load', not 'load': 'load' waits for every base-map tile, so a slow tile server would
    // keep the map empty of aircraft. 'style.load' also fires again after a WebGL context loss, when sources
    // and layers are rebuilt, so setup is idempotent and refills the aircraft source from the store.
    let started = false
    map.on('style.load', () => {
      addAircraftIcons(map)
      if (!map.getSource(AIRCRAFT_SOURCE)) {
        const dark = themeRef.current === 'dark'
        addAircraftLayers(map, dark)
        addAirportLayers(map, 'trail-line', dark) // under the trail and aircraft
        inSource.clear()
        store.markAllDirty()
        setTrail(map, playbackTrailRef.current ?? trailRef.current)
        applyFilter(map, filterRef.current)
        for (const id of watchedRef.current) map.setFeatureState({ source: AIRCRAFT_SOURCE, id }, { watched: true })
        // A new base map (theme change) rebuilds the sources, which forgets the selections.
        if (selectedRef.current) map.setFeatureState({ source: AIRCRAFT_SOURCE, id: selectedRef.current }, { selected: true })
        if (airportRef.current) map.setFeatureState({ source: AIRPORT_SOURCE, id: airportRef.current }, { selected: true })
      }
      // India view: base-map borders hidden; Survey of India boundary drawn if present (boundaries.js).
      applyBoundaryView(map, 'airport-points', undefined, themeRef.current === 'dark').then((official) => callbacks.current.onBoundary?.(official))
      scheduleFlush()
      airports.load()
      if (started) return
      started = true
      unsubscribe = store.onChange(scheduleFlush)
      sweepTimer = setInterval(() => store.sweep(), 1000)
      callbacks.current.onViewportChange?.(map.getBounds(), map.getCenter(), map.getZoom())
      callbacks.current.onMapReady?.(map)
    })
    map.on('moveend', emitViewport)

    // Aircraft first, then airports; a click on empty map clears the selection.
    map.on('click', AIRCRAFT_LAYER, (e) => {
      const f = e.features?.[0]
      if (f) {
        e.preventDefault()
        callbacks.current.onSelect?.(f.properties.icao24)
      }
    })
    map.on('click', AIRPORT_LAYER, (e) => {
      const f = e.features?.[0]
      if (f && !e.defaultPrevented) {
        e.preventDefault()
        callbacks.current.onSelectAirport?.(f.properties.code)
      }
    })
    map.on('click', (e) => {
      if (!e.defaultPrevented) callbacks.current.onSelect?.(null)
    })
    for (const layer of [AIRCRAFT_LAYER, AIRPORT_LAYER]) {
      map.on('mouseenter', layer, () => (map.getCanvas().style.cursor = 'pointer'))
      map.on('mouseleave', layer, () => (map.getCanvas().style.cursor = ''))
    }

    return () => {
      unsubscribe()
      clearInterval(sweepTimer)
      clearTimeout(viewportTimer)
      if (frame) cancelAnimationFrame(frame)
      map.remove()
      mapRef.current = null
    }
  }, [store])

  // Theme: load the other base map. diff:false makes a full reload, so 'style.load' rebuilds our layers
  // with the right colours.
  useEffect(() => {
    if (themeRef.current === theme) return
    themeRef.current = theme
    mapRef.current?.setStyle(STYLE_URLS[theme] ?? STYLE_URLS.light, { diff: false })
  }, [theme])

  // Selected aircraft: highlight with feature-state.
  useEffect(() => {
    const map = mapRef.current
    const previous = selectedRef.current
    selectedRef.current = selectedId
    if (!map || !map.getSource(AIRCRAFT_SOURCE)) return
    if (previous && previous !== selectedId) {
      map.setFeatureState({ source: AIRCRAFT_SOURCE, id: previous }, { selected: false })
    }
    if (selectedId) map.setFeatureState({ source: AIRCRAFT_SOURCE, id: selectedId }, { selected: true })
  }, [selectedId])

  // Filter: a layer filter, so nothing is removed from the data and clearing it is instant.
  useEffect(() => {
    filterRef.current = filter
    const map = mapRef.current
    if (map?.getLayer(AIRCRAFT_LAYER)) applyFilter(map, filter)
  }, [filter])

  // Watchlist halo, with feature-state (kept by MapLibre even while the aircraft is out of view).
  useEffect(() => {
    const next = watched ?? new Set()
    const previous = watchedRef.current
    watchedRef.current = next
    const map = mapRef.current
    if (!map || !map.getSource(AIRCRAFT_SOURCE)) return
    for (const id of previous) if (!next.has(id)) map.setFeatureState({ source: AIRCRAFT_SOURCE, id }, { watched: false })
    for (const id of next) if (!previous.has(id)) map.setFeatureState({ source: AIRCRAFT_SOURCE, id }, { watched: true })
  }, [watched])

  // Trail of the selected aircraft: start from stored history / session trail, then extend live in flush().
  useEffect(() => {
    trailRef.current = baseTrail ?? []
    const map = mapRef.current
    if (map && !playbackTrailRef.current) setTrail(map, trailRef.current)
  }, [baseTrail])

  // Playback: the trail comes as separate segments (a hole in the recording is a break, not a straight line).
  useEffect(() => {
    playbackTrailRef.current = playbackTrail
    const map = mapRef.current
    if (!map) return
    setTrail(map, playbackTrail ?? trailRef.current)
  }, [playbackTrail])

  // Selected airport highlight.
  useEffect(() => {
    const map = mapRef.current
    const previous = airportRef.current
    airportRef.current = selectedAirport
    if (!map || !map.getSource(AIRPORT_SOURCE)) return
    if (previous && previous !== selectedAirport) map.setFeatureState({ source: AIRPORT_SOURCE, id: previous }, { selected: false })
    if (selectedAirport) map.setFeatureState({ source: AIRPORT_SOURCE, id: selectedAirport }, { selected: true })
  }, [selectedAirport])

  // Inline sizing: maplibre-gl.css sets .maplibregl-map { position: relative }, and unlayered CSS beats
  // Tailwind 4's layered utilities, so an "absolute inset-0" class on the container itself would be lost.
  return (
    <div className="absolute inset-0">
      <div ref={containerRef} style={{ width: '100%', height: '100%' }} />
    </div>
  )
}

/** coords: one line [[lon, lat], ...] or several lines [[[lon, lat], ...], ...] (playback, with breaks). */
function setTrail(map, coords) {
  const src = map.getSource(TRAIL_SOURCE)
  if (!src) return
  if (coords.length && Array.isArray(coords[0][0])) {
    src.setData({ type: 'Feature', geometry: { type: 'MultiLineString', coordinates: coords }, properties: {} })
    return
  }
  src.setData(
    coords.length < 2
      ? EMPTY
      : { type: 'Feature', geometry: { type: 'LineString', coordinates: coords }, properties: {} },
  )
}

function applyFilter(map, filter) {
  for (const layer of [AIRCRAFT_LAYER, LABEL_LAYER]) map.setFilter(layer, filter ?? null)
}
