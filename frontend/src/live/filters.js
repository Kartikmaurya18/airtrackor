/**
 * Map filters (Week 6). One filter object drives both the MapLibre layer filter (what is drawn) and a plain
 * JavaScript test (what is counted), so the two always agree. Conditions are combined with AND.
 *
 * Shape (also the saved-filter API shape):
 *   { minAltitudeFt: number|null, maxAltitudeFt: number|null, show: 'all'|'air'|'ground',
 *     callsignPrefixes: string[], watchlistOnly: boolean }
 */

export const NO_FILTER = Object.freeze({
  minAltitudeFt: null,
  maxAltitudeFt: null,
  show: 'all',
  callsignPrefixes: [],
  watchlistOnly: false,
})

/** Keeps only the filter fields, with safe defaults (also for filters read from storage or the server). */
export function normalizeFilter(f) {
  const num = (v) => (v === '' || v == null || !Number.isFinite(Number(v)) ? null : Math.round(Number(v)))
  return {
    minAltitudeFt: num(f?.minAltitudeFt),
    maxAltitudeFt: num(f?.maxAltitudeFt),
    show: ['air', 'ground'].includes(f?.show) ? f.show : 'all',
    callsignPrefixes: parsePrefixes(f?.callsignPrefixes),
    watchlistOnly: f?.watchlistOnly === true,
  }
}

/** "aic, IGO  6E" or ['aic'] -> ['AIC', 'IGO', '6E'] (letters and digits only, no duplicates). */
export function parsePrefixes(input) {
  const parts = Array.isArray(input) ? input : String(input ?? '').split(/[\s,]+/)
  const out = []
  for (const p of parts) {
    const s = String(p).trim().toUpperCase()
    if (/^[A-Z0-9]{1,8}$/.test(s) && !out.includes(s)) out.push(s)
  }
  return out.slice(0, 10)
}

export function isActive(f) {
  return (
    f.minAltitudeFt != null ||
    f.maxAltitudeFt != null ||
    f.show !== 'all' ||
    f.callsignPrefixes.length > 0 ||
    f.watchlistOnly
  )
}

/** Same callsign the map labels use (layers.js toFeature). */
const callsignOf = (a) => (a.callsign ?? a.icao24.toUpperCase()).trim().toUpperCase()

/** Does this aircraft pass the filter? `watched` is a Set of icao24. */
export function matches(a, f, watched = new Set()) {
  const onGround = a.onGround === true
  if (f.show === 'air' && onGround) return false
  if (f.show === 'ground' && !onGround) return false
  const alt = a.altitudeBaroFt ?? 0
  if (f.minAltitudeFt != null && alt < f.minAltitudeFt) return false
  if (f.maxAltitudeFt != null && alt > f.maxAltitudeFt) return false
  if (f.callsignPrefixes.length && !f.callsignPrefixes.some((p) => callsignOf(a).startsWith(p))) return false
  if (f.watchlistOnly && !watched.has(a.icao24)) return false
  return true
}

/**
 * The MapLibre filter expression for the aircraft layers, or null for "show everything". The selected aircraft
 * always stays visible, so its panel never points at nothing.
 */
export function toMapFilter(f, watched = new Set(), selectedId = null) {
  if (!isActive(f)) return null
  const all = ['all']
  if (f.show === 'air') all.push(['!=', ['get', 'onGround'], true])
  if (f.show === 'ground') all.push(['==', ['get', 'onGround'], true])
  const alt = ['coalesce', ['get', 'alt'], 0]
  if (f.minAltitudeFt != null) all.push(['>=', alt, f.minAltitudeFt])
  if (f.maxAltitudeFt != null) all.push(['<=', alt, f.maxAltitudeFt])
  if (f.callsignPrefixes.length) {
    const cs = ['upcase', ['to-string', ['get', 'callsign']]]
    all.push(['any', ...f.callsignPrefixes.map((p) => ['==', ['slice', cs, 0, p.length], p])])
  }
  if (f.watchlistOnly) all.push(['in', ['get', 'icao24'], ['literal', [...watched]]])
  return selectedId ? ['any', ['==', ['get', 'icao24'], selectedId], all] : all
}

/** Short description, e.g. "Airborne · 0–10,000 ft · AIC, IGO". */
export function describeFilter(f) {
  const parts = []
  if (f.show === 'air') parts.push('Airborne')
  if (f.show === 'ground') parts.push('On ground')
  const n = (v) => v.toLocaleString('en-IN')
  if (f.minAltitudeFt != null && f.maxAltitudeFt != null) parts.push(`${n(f.minAltitudeFt)}–${n(f.maxAltitudeFt)} ft`)
  else if (f.minAltitudeFt != null) parts.push(`≥ ${n(f.minAltitudeFt)} ft`)
  else if (f.maxAltitudeFt != null) parts.push(`≤ ${n(f.maxAltitudeFt)} ft`)
  if (f.callsignPrefixes.length) parts.push(f.callsignPrefixes.join(', '))
  if (f.watchlistOnly) parts.push('Watchlist only')
  return parts.join(' · ') || 'Everything'
}
