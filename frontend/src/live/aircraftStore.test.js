import { describe, expect, it, vi, afterEach } from 'vitest'
import { createAircraftStore } from './aircraftStore.js'

const T = Date.parse('2026-11-28T12:00:00Z')
const iso = (ms) => new Date(ms).toISOString()
const ac = (id, version, positionMs = T, extra = {}) => ({
  icao24: id, lat: 19, lon: 72.8, version, positionTime: iso(positionMs), ...extra,
})

afterEach(() => vi.useRealTimers())

describe('aircraftStore', () => {
  it('applies a snapshot and reports every change once', () => {
    vi.useFakeTimers({ now: T })
    const store = createAircraftStore()
    const seen = []
    store.onChange((ids) => seen.push([...ids]))
    store.applySnapshot([ac('801723', 1), ac('8003b1', 1)], iso(T))
    expect(store.size()).toBe(2)
    expect(seen).toEqual([['801723', '8003b1']])
    const d = store.takeDirty()
    expect([...d.upserts.keys()]).toEqual(['801723', '8003b1'])
    expect(store.takeDirty().upserts.size).toBe(0)
  })

  it('ignores an older version in an update', () => {
    vi.useFakeTimers({ now: T })
    const store = createAircraftStore()
    store.applyUpdate([ac('801723', 5, T, { lat: 19.5 })], [], iso(T))
    store.applyUpdate([ac('801723', 4, T, { lat: 19.0 })], [], iso(T))
    expect(store.get('801723').lat).toBe(19.5)
  })

  it('snapshot replaces everything, even with lower versions (backend restarted)', () => {
    vi.useFakeTimers({ now: T })
    const store = createAircraftStore()
    store.applyUpdate([ac('801723', 9), ac('aaaaaa', 3)], [], iso(T))
    store.takeDirty()
    store.applySnapshot([ac('801723', 1, T, { lat: 20 })], iso(T))
    expect(store.get('801723').lat).toBe(20)
    expect(store.get('aaaaaa')).toBeUndefined()
    expect([...store.takeDirty().removes]).toEqual(['aaaaaa'])
  })

  it('marks stale after 15 s and removes after 60 s using the server clock', () => {
    vi.useFakeTimers({ now: T })
    const store = createAircraftStore()
    // Server clock is 5 s ahead of the browser.
    store.applyUpdate([ac('801723', 1, T + 5000)], [], iso(T + 5000))
    expect(store.isStale('801723')).toBe(false)

    vi.setSystemTime(T + 16_000)
    store.sweep()
    expect(store.isStale('801723')).toBe(true)

    vi.setSystemTime(T + 61_000)
    store.sweep()
    expect(store.get('801723')).toBeUndefined()
  })

  it('applies removals from the server', () => {
    vi.useFakeTimers({ now: T })
    const store = createAircraftStore()
    store.applyUpdate([ac('801723', 1)], [], iso(T))
    store.applyUpdate([], [{ icao24: '801723', reason: 'left_viewport' }], iso(T))
    expect(store.size()).toBe(0)
  })
})

describe('aircraftStore with stream times', () => {
  it('accepts epoch-millisecond positionTime and server time', () => {
    vi.useFakeTimers({ now: T })
    const store = createAircraftStore()
    store.applyUpdate([{ icao24: '801723', lat: 19, lon: 72.8, version: 1, positionTime: T - 20_000 }], [], T)
    expect(store.isStale('801723')).toBe(true)
    expect(store.ageMs(store.get('801723'))).toBe(20_000)
  })

  it('markAllDirty re-sends every aircraft to the map', () => {
    vi.useFakeTimers({ now: T })
    const store = createAircraftStore()
    store.applySnapshot([ac('801723', 1), ac('8003b1', 1)], iso(T))
    store.takeDirty()
    store.markAllDirty()
    expect(store.takeDirty().upserts.size).toBe(2)
  })
})
