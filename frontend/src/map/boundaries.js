/**
 * How boundaries are drawn (decisions D-020, D-022; review note: docs/map-boundaries.md).
 *
 * Government of India position: for political maps of India, Survey of India (SoI) published maps or SoI digital
 * boundary data are the reference (DST Guidelines for Geospatial Data, 15 Feb 2021). The base map (OpenFreeMap /
 * OpenStreetMap) draws de-facto lines instead, and cannot draw India's official boundary reliably. So:
 *
 *  1. All of the base map's own boundary lines are hidden.
 *  2. If /boundaries/india-soi.geojson is present, India's boundary is drawn from it: SoI's "International
 *     Boundary Vector data (Outline of India)", converted by deploy/fetch-soi-boundary.sh. SoI's copyright policy
 *     requires written permission to reproduce it, so the file is not in Git and is only deployed by choice.
 *  3. Region labels that use Pakistan's administrative names for areas inside India's official boundary are hidden.
 *
 * VITE_BOUNDARY_VIEW=default at build time restores the base map's own rendering (development only).
 */
export const BOUNDARY_VIEW = import.meta.env?.VITE_BOUNDARY_VIEW === 'default' ? 'default' : 'india'

export const OFFICIAL_SOURCE = 'india-boundary'
export const OFFICIAL_CREDIT = 'Boundary: Source: Survey of India, Government of India'
const OFFICIAL_URL = '/boundaries/india-soi.geojson'

// Region labels (OpenStreetMap "state" places) not to show inside India's official boundary.
const HIDDEN_REGION_LABELS = [
  'Gilgit-Baltistan',
  'Azad Kashmir',
  'Azad Jammu and Kashmir',
  'Azad Jammu & Kashmir',
]

let officialData // fetched once per page; reused if the style is rebuilt (WebGL context loss)

/**
 * Applies the India view. Returns a promise resolving to true if the official boundary is drawn.
 * Safe to call again after the style reloads.
 */
export async function applyBoundaryView(map, beforeLayerId, view = BOUNDARY_VIEW, dark = false) {
  if (view === 'default') return false

  for (const layer of map.getStyle().layers) {
    if (layer['source-layer'] === 'boundary') map.setLayoutProperty(layer.id, 'visibility', 'none')
  }
  if (map.getLayer('label_state')) {
    const base = map.getFilter('label_state')
    map.setFilter('label_state', [
      'all',
      base,
      ['!', ['in', ['coalesce', ['get', 'name:latin'], ['get', 'name']], ['literal', HIDDEN_REGION_LABELS]]],
    ])
  }

  if (officialData === undefined) {
    officialData = await loadOfficial()
  }
  if (!officialData || map.getSource(OFFICIAL_SOURCE)) return Boolean(officialData)
  map.addSource(OFFICIAL_SOURCE, { type: 'geojson', data: officialData, attribution: OFFICIAL_CREDIT })
  map.addLayer(
    {
      id: 'india-boundary-line',
      type: 'line',
      source: OFFICIAL_SOURCE,
      // SoI's free data is generalized at 1:16m (roughly kilometre accuracy): not drawn at city-level zooms,
      // where it would suggest precision it does not have. Detailed views need SoI's larger-scale data.
      maxzoom: 8,
      layout: { 'line-join': 'round' },
      paint: {
        'line-color': dark ? '#94a3b8' : '#64748b',
        'line-width': ['interpolate', ['linear'], ['zoom'], 3, 0.8, 7, 1.4, 11, 2],
      },
    },
    map.getLayer(beforeLayerId) ? beforeLayerId : undefined,
  )
  return true
}

async function loadOfficial() {
  try {
    const res = await fetch(OFFICIAL_URL)
    if (!res.ok) return null
    const data = await res.json() // when the file is absent the server returns the app page: not JSON
    return data?.type === 'FeatureCollection' ? data : null
  } catch {
    return null
  }
}
