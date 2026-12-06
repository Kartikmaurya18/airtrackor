/** Map sources and layers. Aircraft are one GeoJSON source + symbol layers; never one React component each. */

export const AIRCRAFT_SOURCE = 'aircraft'
export const TRAIL_SOURCE = 'trail'
export const AIRCRAFT_LAYER = 'aircraft-icons'
export const LABEL_LAYER = 'aircraft-labels'

export const EMPTY = { type: 'FeatureCollection', features: [] }

// Altitude colours (feet). Ground traffic is grey. The dark map gets lighter shades of the same hues.
function altitudeColor(dark) {
  return [
    'case',
    ['==', ['get', 'onGround'], true], dark ? '#9ca3af' : '#6b7280',
    ['interpolate', ['linear'], ['coalesce', ['get', 'alt'], 0],
      0, dark ? '#fb923c' : '#ea580c',
      5000, dark ? '#fbbf24' : '#d97706',
      10000, dark ? '#a3e635' : '#65a30d',
      20000, dark ? '#34d399' : '#059669',
      30000, dark ? '#38bdf8' : '#0284c7',
      40000, dark ? '#a78bfa' : '#7c3aed'],
  ]
}

export function toFeature(a, stale) {
  return {
    type: 'Feature',
    geometry: { type: 'Point', coordinates: [a.lon, a.lat] },
    properties: {
      icao24: a.icao24,
      callsign: a.callsign ?? a.icao24.toUpperCase(),
      track: a.trackDeg ?? 0,
      hasTrack: a.trackDeg != null,
      alt: a.altitudeBaroFt ?? null,
      onGround: a.onGround === true,
      stale,
    },
  }
}

export function addAircraftLayers(map, dark = false) {
  map.addSource(TRAIL_SOURCE, { type: 'geojson', data: EMPTY })
  map.addLayer({
    id: 'trail-line',
    type: 'line',
    source: TRAIL_SOURCE,
    layout: { 'line-cap': 'round', 'line-join': 'round' },
    paint: { 'line-color': dark ? '#60a5fa' : '#2563eb', 'line-width': 2.5, 'line-opacity': 0.8 },
  })

  map.addSource(AIRCRAFT_SOURCE, { type: 'geojson', data: EMPTY, promoteId: 'icao24' })
  map.addLayer({
    id: AIRCRAFT_LAYER,
    type: 'symbol',
    source: AIRCRAFT_SOURCE,
    layout: {
      'icon-image': ['case', ['get', 'hasTrack'], 'aircraft', 'aircraft-dot'],
      'icon-rotate': ['get', 'track'],
      'icon-rotation-alignment': 'map',
      'icon-allow-overlap': true,
      'icon-ignore-placement': true,
      'icon-size': ['interpolate', ['linear'], ['zoom'], 3, 0.55, 8, 0.8, 12, 1.0],
      'symbol-sort-key': ['coalesce', ['get', 'alt'], 0],
    },
    paint: {
      'icon-color': altitudeColor(dark),
      'icon-opacity': ['case', ['get', 'stale'], 0.35, 1],
      // Selected: dark halo. On the user's watchlist: amber halo.
      'icon-halo-color': [
        'case',
        ['boolean', ['feature-state', 'selected'], false], dark ? '#ffffff' : '#111827',
        ['boolean', ['feature-state', 'watched'], false], '#f59e0b',
        dark ? '#0b1220' : '#ffffff',
      ],
      'icon-halo-width': [
        'case',
        ['boolean', ['feature-state', 'selected'], false], 3,
        ['boolean', ['feature-state', 'watched'], false], 2.5,
        1,
      ],
    },
  })
  map.addLayer({
    id: LABEL_LAYER,
    type: 'symbol',
    source: AIRCRAFT_SOURCE,
    minzoom: 8,
    layout: {
      'text-field': ['get', 'callsign'],
      'text-font': ['Noto Sans Regular'],
      'text-size': 11,
      'text-offset': [0, 1.6],
      'text-anchor': 'top',
      'text-optional': true,
    },
    paint: {
      'text-color': dark ? '#e5e7eb' : '#111827',
      'text-halo-color': dark ? '#0b1220' : '#ffffff',
      'text-halo-width': 1.5,
      'text-opacity': ['case', ['get', 'stale'], 0.45, 1],
    },
  })
}

/**
 * Applies a store diff to the aircraft source with GeoJSONSource.updateData (changes only).
 * `inSource` tracks which ids MapLibre currently holds.
 */
export function applyDiff(source, inSource, dirty, isStale) {
  const add = []
  const update = []
  const remove = []
  for (const id of dirty.removes) {
    if (inSource.delete(id)) remove.push(id)
  }
  for (const [id, a] of dirty.upserts) {
    const f = toFeature(a, isStale(id))
    if (inSource.has(id)) {
      update.push({
        id,
        newGeometry: f.geometry,
        addOrUpdateProperties: Object.entries(f.properties).map(([key, value]) => ({ key, value })),
      })
    } else {
      inSource.add(id)
      add.push(f)
    }
  }
  if (add.length || update.length || remove.length) {
    source.updateData({ add, update, remove })
  }
  return add.length + update.length + remove.length
}
