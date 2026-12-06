import { describe, expect, it } from 'vitest'
import { effectiveBounds, lerpAngle, mergeRows, positionsAt, trailSegments, windowStartFor } from './playbackFeed.js'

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

describe('windowStartFor', () => {
  it('loads mostly ahead when playing forward and mostly behind when rewinding', () => {
    const t = 1_000_000_000
    expect(windowStartFor(t, 1)).toBe(t - 2 * 60_000)
    expect(windowStartFor(t, -1)).toBe(t - 8 * 60_000)
    // Both windows (10 minutes long) cover t.
    expect(windowStartFor(t, 1) + 10 * 60_000).toBeGreaterThan(t)
    expect(windowStartFor(t, -1) + 10 * 60_000).toBeGreaterThan(t)
  })
})

describe('effectiveBounds', () => {
  const range = { oldestMs: 1000, newestMs: 9000 }
  it('is the whole recording without a chosen window', () => {
    expect(effectiveBounds(range, { start: null, end: null })).toEqual({ lo: 1000, hi: 9000 })
  })
  it('cuts a chosen window to what was recorded', () => {
    expect(effectiveBounds(range, { start: 3000, end: 5000 })).toEqual({ lo: 3000, hi: 5000 })
    expect(effectiveBounds(range, { start: 0, end: 99_999 })).toEqual({ lo: 1000, hi: 9000 })
  })
  it('ignores a window that misses the recording', () => {
    expect(effectiveBounds(range, { start: 20_000, end: 30_000 })).toEqual({ lo: 1000, hi: 9000 })
  })
  it('has no bounds before anything is recorded', () => {
    expect(effectiveBounds({ oldestMs: null, newestMs: null }, null)).toEqual({ lo: null, hi: null })
  })
})

describe('trailSegments', () => {
  const samples = [s(0, 19, 72), s(30_000, 19.1, 72.1), s(60_000, 19.2, 72.2), s(600_000, 20, 73), s(630_000, 20.1, 73.1)]

  it('draws only where the aircraft has been up to the playback time', () => {
    const segs = trailSegments(samples, 45_000, { lat: 19.15, lon: 72.15 })
    expect(segs).toHaveLength(1)
    expect(segs[0]).toEqual([[72, 19], [72.1, 19.1], [72.15, 19.15]]) // the 60 s sample is still in the future
  })

  it('breaks the line at a hole in the recording instead of joining across it', () => {
    const segs = trailSegments(samples, 640_000, { lat: 20.15, lon: 73.15 })
    expect(segs).toHaveLength(2)
    expect(segs[0].at(-1)).toEqual([72.2, 19.2])
    expect(segs[1][0]).toEqual([73, 20])
  })

  it('drops a lone point and shows nothing before the first sample', () => {
    expect(trailSegments(samples, -1)).toEqual([])
    expect(trailSegments(samples, 0)).toEqual([]) // one point is not a line
  })

  it('does not attach the current position when it is far after the last sample', () => {
    const segs = trailSegments(samples.slice(0, 3), 500_000, { lat: 25, lon: 80 })
    expect(segs).toEqual([[[72, 19], [72.1, 19.1], [72.2, 19.2]]])
  })
})
