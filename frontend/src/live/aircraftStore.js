/**
 * Plain JavaScript store for live aircraft (no React state per aircraft; HLD 4.3).
 *
 * Feeds write into it; the map sync loop drains `takeDirty()` and applies only the changes to MapLibre.
 * Freshness is computed here from positionTime and the server clock offset:
 *   LIVE <= liveFor, STALE <= removeAfter, removed after that (server removes too; this is the safety net
 *   while disconnected).
 *
 * @typedef {object} AircraftDto  wire format from the backend (see backend AircraftDto)
 * @property {string} icao24
 * @property {number} lat
 * @property {number} lon
 * @property {number|string} positionTime epoch ms (stream) or ISO-8601 (REST)
 * @property {number} version
 */

export function createAircraftStore({ liveForMs = 15_000, removeAfterMs = 60_000 } = {}) {
  /** @type {Map<string, AircraftDto & {positionMs: number}>} */
  const aircraft = new Map()
  const staleIds = new Set()
  let offsetMs = 0 // server clock minus local clock
  let dirty = newDirty()
  const listeners = new Set()

  function newDirty() {
    return { upserts: new Map(), removes: new Set() }
  }

  function now() {
    return Date.now() + offsetMs
  }

  /** Accepts epoch milliseconds (stream) or an ISO-8601 string (REST). */
  function setServerTime(time) {
    const t = typeof time === 'number' ? time : Date.parse(time)
    if (Number.isFinite(t)) offsetMs = t - Date.now()
  }

  const toMs = (t) => (typeof t === 'number' ? t : Date.parse(t))

  function put(dto, force) {
    const id = dto.icao24
    const current = aircraft.get(id)
    if (!force && current && current.version > dto.version) return false // older copy: ignore
    const a = { ...dto, positionMs: toMs(dto.positionTime) }
    aircraft.set(id, a)
    const stale = now() - a.positionMs > liveForMs
    if (stale) staleIds.add(id)
    else staleIds.delete(id)
    dirty.upserts.set(id, a)
    dirty.removes.delete(id)
    return true
  }

  function remove(id) {
    if (!aircraft.delete(id)) return false
    staleIds.delete(id)
    dirty.upserts.delete(id)
    dirty.removes.add(id)
    return true
  }

  function emit(changedIds) {
    if (changedIds.size === 0) return
    for (const fn of listeners) fn(changedIds)
  }

  return {
    /** Replaces the whole picture: newest state wins regardless of version (backend may have restarted). */
    applySnapshot(list, serverTime) {
      if (serverTime) setServerTime(serverTime)
      const changed = new Set()
      const keep = new Set()
      for (const dto of list) {
        keep.add(dto.icao24)
        put(dto, true)
        changed.add(dto.icao24)
      }
      for (const id of [...aircraft.keys()]) {
        if (!keep.has(id) && remove(id)) changed.add(id)
      }
      emit(changed)
    },

    /** Applies a delta: upserts by ICAO24 and version, then removals. */
    applyUpdate(upserts, removes, serverTime) {
      if (serverTime) setServerTime(serverTime)
      const changed = new Set()
      for (const dto of upserts) if (put(dto, false)) changed.add(dto.icao24)
      for (const r of removes) if (remove(r.icao24)) changed.add(r.icao24)
      emit(changed)
    },

    /** Re-evaluates freshness; call about once per second. */
    sweep() {
      const t = now()
      const changed = new Set()
      for (const [id, a] of aircraft) {
        const age = t - a.positionMs
        if (age > removeAfterMs) {
          remove(id)
          changed.add(id)
          continue
        }
        const stale = age > liveForMs
        if (stale !== staleIds.has(id)) {
          if (stale) staleIds.add(id)
          else staleIds.delete(id)
          dirty.upserts.set(id, a)
          changed.add(id)
        }
      }
      emit(changed)
    },

    /** Marks every aircraft as changed, so the map can rebuild its source (e.g. after a WebGL context loss). */
    markAllDirty() {
      for (const [id, a] of aircraft) dirty.upserts.set(id, a)
      emit(new Set(aircraft.keys()))
    },

    /** Returns and clears pending changes for the map. */
    takeDirty() {
      const d = dirty
      dirty = newDirty()
      return d
    },

    /** Subscribe to changed ICAO24 sets. Returns an unsubscribe function. */
    onChange(fn) {
      listeners.add(fn)
      return () => listeners.delete(fn)
    },

    setThresholds({ liveForMs: live, removeAfterMs: remove }) {
      if (live > 0) liveForMs = live
      if (remove > 0) removeAfterMs = remove
    },

    setServerTime,
    get: (id) => aircraft.get(id),
    values: () => aircraft.values(),
    size: () => aircraft.size,
    isStale: (id) => staleIds.has(id),
    staleCount: () => staleIds.size,
    ageMs: (a) => Math.max(0, now() - a.positionMs),
    serverNow: now,
  }
}
