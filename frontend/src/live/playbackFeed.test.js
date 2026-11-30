import { describe, expect, it } from 'vitest'
import { lerpAngle, mergeRows, positionsAt } from './playbackFeed.js'

const s = (timeMs, lat, lon, extra = {}) => ({ timeMs, lat, lon, altitudeBaroFt: 1000, trackDeg: 90, ...extra })

describe('positionsAt', () => {
  const tracks = new Map([
    ['aaaaaa', [s(0, 19, 72), s(10_000, 19.1, 72.2, { altitudeBaroFt: 2000 })]],
    ['bbbbbb', [s(0, 20, 73)]],
    ['cccccc', [s(50_000, 21, 74)]],
  ])

  it('interpolates between samples and marks the result live at t', () => {
    const a = positionsAt(tracks, 5_000).find((p) => p.icao24 === 'aaaaaa')
    expect(a.lat).toBeCloseTo(19.05)
    expect(a.lon).toBeCloseTo(72.1)
    expect(a.altitudeBaroFt).toBe(1500)
    expect(a.positionTime).toBe(5_000)
  })

  it('holds the last sample for a minute with its own time, then drops it', () => {
    expect(positionsAt(tracks, 30_000).find((p) => p.icao24 === 'bbbbbb').positionTime).toBe(0)
    expect(positionsAt(tracks, 61_000).find((p) => p.icao24 === 'bbbbbb')).toBeUndefined()
  })

  it("shows nothing before an aircraft's first sample", () => {
    expect(positionsAt(tracks, 40_000).find((p) => p.icao24 === 'cccccc')).toBeUndefined()
  })

  it('does not interpolate across a long gap', () => {
    const gap = new Map([['dddddd', [s(0, 19, 72), s(600_000, 25, 80)]]])
    expect(positionsAt(gap, 300_000)).toEqual([])
  })
})

describe('lerpAngle', () => {
  it('turns the short way across north', () => {
    expect(lerpAngle(350, 10, 0.5)).toBeCloseTo(0)
    expect(lerpAngle(10, 350, 0.25)).toBeCloseTo(5)
    expect(lerpAngle(90, 180, 0.5)).toBeCloseTo(135)
  })
})

describe('mergeRows', () => {
  const fields = ['icao24', 'timeMs', 'lat', 'lon', 'altitudeBaroFt', 'onGround', 'groundSpeedKt', 'trackDeg', 'callsign']
  const row = (id, time, lat) => [id, time, lat, 1, null, false, null, null, 'X']

  it('groups by aircraft, sorts by time, de-duplicates and drops old samples', () => {
    let tracks = mergeRows(new Map(), { fields, rows: [row('a', 20, 1), row('a', 10, 1)] }, 0)
    expect(tracks.get('a').map((p) => p.timeMs)).toEqual([10, 20])
    tracks = mergeRows(tracks, { fields, rows: [row('a', 20, 2), row('a', 30, 1)] }, 15)
    expect(tracks.get('a').map((p) => p.timeMs)).toEqual([20, 30])
    expect(tracks.get('a')[0].lat).toBe(2) // the newer copy wins
  })
})
