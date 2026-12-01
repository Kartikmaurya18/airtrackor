import { describe, expect, it } from 'vitest'
import { featureFilter } from '@maplibre/maplibre-gl-style-spec'
import { NO_FILTER, describeFilter, isActive, matches, normalizeFilter, parsePrefixes, toMapFilter } from './filters.js'
import { toFeature } from '../map/layers.js'

const plane = (icao24, callsign, altitudeBaroFt, onGround = false) => ({ icao24, callsign, altitudeBaroFt, onGround, lat: 19, lon: 72 })

const FLEET = [
  plane('800001', 'AIC101', 35000),
  plane('800002', 'IGO6E21', 8000),
  plane('800003', 'IGO452', 0, true),
  plane('800004', null, 3000), // no callsign
  plane('800005', 'VTI889', null), // no altitude
  plane('800006', 'aic 77', 12000), // odd case and spacing in the callsign
]

/** What MapLibre would draw for this filter: evaluate the real expression on the real map features. */
function drawn(f, watched, selectedId) {
  const expr = toMapFilter(f, watched, selectedId)
  if (!expr) return FLEET.map((a) => a.icao24)
  const test = featureFilter(expr, 'layers[0].filter')
  return FLEET.filter((a) => test.filter({ zoom: 8 }, { type: 1, properties: toFeature(a, false).properties })).map((a) => a.icao24)
}
const counted = (f, watched) => FLEET.filter((a) => matches(a, f, watched)).map((a) => a.icao24)

describe('map filters', () => {
  it('shows everything without a filter', () => {
    expect(isActive(NO_FILTER)).toBe(false)
    expect(toMapFilter(NO_FILTER)).toBeNull()
    expect(counted(NO_FILTER)).toHaveLength(FLEET.length)
  })

  const cases = {
    airborne: { show: 'air' },
    ground: { show: 'ground' },
    'below 10,000 ft': { maxAltitudeFt: 10000 },
    'above 10,000 ft': { minAltitudeFt: 10000 },
    'altitude band': { minAltitudeFt: 1000, maxAltitudeFt: 20000 },
    'IndiGo': { callsignPrefixes: ['IGO'] },
    'Air India or Vistara': { callsignPrefixes: ['AIC', 'VTI'] },
    'airborne IndiGo': { show: 'air', callsignPrefixes: ['IGO'] },
    'watchlist only': { watchlistOnly: true },
  }
  const watched = new Set(['800002', '800005'])

  for (const [name, f] of Object.entries(cases)) {
    it(`map and count agree: ${name}`, () => {
      const filter = normalizeFilter(f)
      expect(drawn(filter, watched)).toEqual(counted(filter, watched))
    })
  }

  it('filters as expected', () => {
    expect(counted(normalizeFilter({ show: 'ground' }))).toEqual(['800003'])
    expect(counted(normalizeFilter({ minAltitudeFt: 10000 }))).toEqual(['800001', '800006'])
    expect(counted(normalizeFilter({ callsignPrefixes: ['IGO'] }))).toEqual(['800002', '800003'])
    expect(counted(normalizeFilter({ callsignPrefixes: ['AIC'] }))).toEqual(['800001', '800006'])
    expect(counted(normalizeFilter({ watchlistOnly: true }), watched)).toEqual(['800002', '800005'])
  })

  it('keeps the selected aircraft visible', () => {
    expect(drawn(normalizeFilter({ show: 'ground' }), new Set(), '800001')).toEqual(['800001', '800003'])
  })

  it('reads prefixes and bad input safely', () => {
    expect(parsePrefixes('aic, IGO  6e,, igo, A-B')).toEqual(['AIC', 'IGO', '6E'])
    expect(normalizeFilter({ minAltitudeFt: '', maxAltitudeFt: '9000.4', show: 'sideways', watchlistOnly: 'yes' })).toEqual({
      ...NO_FILTER,
      maxAltitudeFt: 9000,
    })
    expect(normalizeFilter(null)).toEqual(NO_FILTER)
  })

  it('describes a filter', () => {
    expect(describeFilter(normalizeFilter({ show: 'air', minAltitudeFt: 0, maxAltitudeFt: 10000, callsignPrefixes: ['AIC', 'IGO'] })))
      .toBe('Airborne · 0–10,000 ft · AIC, IGO')
    expect(describeFilter(NO_FILTER)).toBe('Everything')
  })
})
