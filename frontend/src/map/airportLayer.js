import { getJson } from '../lib/api.js'

/** Airports from the backend (OurAirports data), drawn under the aircraft. Shown more densely as you zoom in. */
export const AIRPORT_SOURCE = 'airports'
export const AIRPORT_LAYER = 'airport-points'
const EMPTY = { type: 'FeatureCollection', features: [] }
const MIN_ZOOM = 4

// Which airport types to show at a zoom level.
const TYPE_FILTER = [
  'any',
  ['==', ['get', 'type'], 'large_airport'],
  ['all', ['>=', ['zoom'], 6.5], ['==', ['get', 'type'], 'medium_airport']],
  ['>=', ['zoom'], 8.5],
]

/** Circles go under `beforeId` (the trail and aircraft); labels go on top of everything. */
export function addAirportLayers(map, beforeId, dark = false) {
  map.addSource(AIRPORT_SOURCE, { type: 'geojson', data: EMPTY, promoteId: 'code' })
  map.addLayer({
    id: AIRPORT_LAYER,
    type: 'circle',
    source: AIRPORT_SOURCE,
    minzoom: MIN_ZOOM,
    filter: TYPE_FILTER,
    paint: {
      'circle-radius': ['match', ['get', 'type'], 'large_airport', 5, 'medium_airport', 4, 3],
      'circle-color': dark ? '#0f172a' : '#ffffff',
      'circle-stroke-color': ['case', ['boolean', ['feature-state', 'selected'], false], '#dc2626', dark ? '#94a3b8' : '#334155'],
      'circle-stroke-width': ['case', ['boolean', ['feature-state', 'selected'], false], 3, 1.5],
    },
  }, beforeId)
  map.addLayer({
    id: 'airport-labels',
    type: 'symbol',
    source: AIRPORT_SOURCE,
    minzoom: 5,
    filter: TYPE_FILTER,
    layout: {
      'text-field': ['step', ['zoom'], ['get', 'code'], 9, ['concat', ['get', 'code'], ' · ', ['get', 'name']]],
      'text-font': ['Noto Sans Bold'],
      'text-size': 11,
      'text-offset': [0, 0.9],
      'text-anchor': 'top',
      'text-optional': true,
    },
    paint: {
      'text-color': dark ? '#cbd5e1' : '#334155',
      'text-halo-color': dark ? '#0b1220' : '#ffffff',
      'text-halo-width': 1.5,
    },
  }) // labels on top: placed before aircraft labels, so busy airports keep their code visible
}

/**
 * Loads airports for the current view (debounced by the caller). Stops trying for the session if the backend
 * reports the feature is disabled (no database).
 */
export function createAirportLoader(map) {
  let disabled = false
  let controller = null
  return {
    get disabled() {
      return disabled
    },
    async load() {
      if (disabled || map.getZoom() < MIN_ZOOM) return
      const b = map.getBounds()
      const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v))
      const bbox = [clamp(b.getWest(), -180, 180), clamp(b.getSouth(), -90, 90), clamp(b.getEast(), -180, 180), clamp(b.getNorth(), -90, 90)]
        .map((v) => v.toFixed(4)).join(',')
      controller?.abort()
      controller = new AbortController()
      try {
        const res = await getJson(`/api/v1/airports?bbox=${bbox}&limit=400`, { signal: controller.signal })
        if (res.disabled) {
          disabled = true
          return
        }
        if (!res.ok) return
        map.getSource(AIRPORT_SOURCE)?.setData({
          type: 'FeatureCollection',
          features: res.data.airports.map((a) => ({
            type: 'Feature',
            geometry: { type: 'Point', coordinates: [a.lon, a.lat] },
            properties: { code: a.iataCode ?? a.icaoCode ?? a.ident, name: a.name, type: a.type },
          })),
        })
      } catch {
        /* aborted by a newer request */
      }
    },
  }
}
