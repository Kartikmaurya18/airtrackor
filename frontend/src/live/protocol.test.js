import { describe, expect, it } from 'vitest'
import { checkServerMessage, createDecoder, checkAircraft } from './protocol.js'

const FIELDS = ['icao24', 'callsign', 'lat', 'lon', 'altitudeBaroFt', 'onGround', 'groundSpeedKt', 'trackDeg',
  'verticalRateFpm', 'squawk', 'positionTime', 'version', 'source']
const HELLO = {
  v: 2, type: 'HELLO', t: 1795875998001, fields: FIELDS, freshness: { liveForMs: 15000, removeAfterMs: 60000 },
  sources: [{ id: 'adsb.fi', synthetic: false }, { id: 'synthetic', synthetic: true }],
}
const ROW = ['801723', 'IGO552P', 19.08837, 72.85169, 500, null, 157.2, 267.5, -704, '2425', 1795875998001, 4, 0]

describe('checkServerMessage (v2)', () => {
  it('accepts valid envelopes', () => {
    expect(checkServerMessage(HELLO)).toBeNull()
    expect(checkServerMessage({ v: 2, type: 'SNAPSHOT', subId: 's1', seq: 1, t: 1, aircraft: [ROW] })).toBeNull()
    expect(checkServerMessage({ v: 2, type: 'UPDATE', subId: 's1', seq: 2, t: 1, upserts: [ROW], removes: [{ icao24: 'abcdef', reason: 'stale' }] })).toBeNull()
    expect(checkServerMessage({ v: 2, type: 'HEARTBEAT', t: 1, feed: { status: 'OK' } })).toBeNull()
  })

  it('rejects old versions, unknown types and bad shapes', () => {
    expect(checkServerMessage({ v: 1, type: 'HEARTBEAT', feed: {} })).toMatch(/version/)
    expect(checkServerMessage({ v: 2, type: 'NOPE' })).toMatch(/unknown/)
    expect(checkServerMessage({ v: 2, type: 'SNAPSHOT', seq: 1, aircraft: [] })).toMatch(/subId/)
    expect(checkServerMessage({ ...HELLO, fields: ['icao24'] })).toMatch(/fields/)
    expect(checkServerMessage(null)).toMatch(/object/)
  })
})

describe('createDecoder', () => {
  const { decode, decodeAll } = createDecoder(HELLO)

  it('maps array positions to named fields and resolves the source', () => {
    const a = decode(ROW)
    expect(a).toMatchObject({ icao24: '801723', callsign: 'IGO552P', lat: 19.08837, altitudeBaroFt: 500,
      onGround: null, positionTime: 1795875998001, version: 4, source: 'adsb.fi', synthetic: false })
    expect(decode([...ROW.slice(0, 12), 1]).synthetic).toBe(true)
  })

  it('drops malformed aircraft and counts them', () => {
    const bad = [...ROW]
    bad[2] = 95 // latitude out of range
    const { aircraft, dropped } = decodeAll([ROW, bad, ['short'], ROW.map((v, i) => (i === 0 ? 'XYZ' : v))])
    expect(aircraft).toHaveLength(1)
    expect(dropped).toBe(3)
  })

  it('REST objects with ISO times still pass checkAircraft', () => {
    expect(checkAircraft({ icao24: '~2a0001', lat: 19, lon: 72, positionTime: '2026-11-28T12:00:00Z', version: 1 })).toBeNull()
  })
})
