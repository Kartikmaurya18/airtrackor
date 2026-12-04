import { getJson } from '../lib/api.js'

/**
 * Playback (Week 4): replays recorded positions into the same aircraft store the live feeds use, so the map,
 * selection and panels work unchanged. Loads the recorded positions for the visible area one time window at a
 * time (GET /api/v1/history/area) and interpolates between samples, which are 10–30 s apart.
 *
 * The store's clock is set to the playback time on every frame, so ages and "stale" mean the same as live.
 */

const WINDOW_MS = 10 * 60_000 // one request covers 10 minutes ...
const LEAD_MS = 2 * 60_000 // ... starting 2 minutes before the playback time (the last sample before it)
const PREFETCH_MS = 3 * 60_000 // load the next window when this close to the end of the loaded one
const TICK_MS = 250
export const SPEEDS = [1, 10, 30, 60, 120]

/**
 * Aircraft positions at time t (epoch ms) from per-aircraft sample lists (oldest first).
 * Between two samples up to maxGapMs apart: interpolated, positionTime = t (live).
 * Otherwise the last sample is held for holdMs (it then ages like a stale live aircraft); after that the aircraft
 * is not shown. Nothing is extrapolated beyond the last sample.
 */
export function positionsAt(tracks, t, { maxGapMs = 180_000, holdMs = 60_000 } = {}) {
  const out = []
  for (const [icao24, samples] of tracks) {
    const i = lastIndexAtOrBefore(samples, t)
    if (i < 0) continue
    const a = samples[i]
    const b = samples[i + 1]
    if (b && b.timeMs > a.timeMs && b.timeMs - a.timeMs <= maxGapMs) {
      const f = (t - a.timeMs) / (b.timeMs - a.timeMs)
      out.push({
        icao24,
        callsign: b.callsign ?? a.callsign,
        lat: a.lat + (b.lat - a.lat) * f,
        lon: a.lon + (b.lon - a.lon) * f,
        altitudeBaroFt: lerpNullable(a.altitudeBaroFt, b.altitudeBaroFt, f, true),
        groundSpeedKt: lerpNullable(a.groundSpeedKt, b.groundSpeedKt, f, false),
        trackDeg: lerpAngle(a.trackDeg, b.trackDeg, f),
        onGround: f < 0.5 ? a.onGround : b.onGround,
        positionTime: t,
        version: 0,
        source: 'history',
      })
    } else if (t - a.timeMs <= holdMs) {
      out.push({ ...rowToDto(icao24, a), positionTime: a.timeMs })
    }
  }
  return out
}

function lastIndexAtOrBefore(samples, t) {
  let lo = 0
  let hi = samples.length - 1
  let found = -1
  while (lo <= hi) {
    const mid = (lo + hi) >> 1
    if (samples[mid].timeMs <= t) {
      found = mid
      lo = mid + 1
    } else hi = mid - 1
  }
  return found
}

function lerpNullable(a, b, f, round) {
  if (a == null || b == null) return a ?? b ?? null
  const v = a + (b - a) * f
  return round ? Math.round(v) : v
}

/** Interpolates a heading the short way round (350° → 10° passes through 0°). */
export function lerpAngle(a, b, f) {
  if (a == null || b == null) return a ?? b ?? null
  const d = ((((b - a) % 360) + 540) % 360) - 180
  return (((a + d * f) % 360) + 360) % 360
}

function rowToDto(icao24, s) {
  return {
    icao24,
    callsign: s.callsign,
    lat: s.lat,
    lon: s.lon,
    altitudeBaroFt: s.altitudeBaroFt,
    groundSpeedKt: s.groundSpeedKt,
    trackDeg: s.trackDeg,
    onGround: s.onGround,
    version: 0,
    source: 'history',
  }
}

/**
 * Turns a compact area response into per-aircraft sample lists and merges them into existing tracks, dropping
 * samples older than keepFromMs. Returns a new Map; samples are sorted by time and unique per time.
 */
export function mergeRows(tracks, body, keepFromMs) {
  const idx = Object.fromEntries(body.fields.map((f, i) => [f, i]))
  const fresh = new Map()
  for (const r of body.rows) {
    const id = r[idx.icao24]
    let list = fresh.get(id)
    if (!list) fresh.set(id, (list = []))
    list.push({
      timeMs: r[idx.timeMs],
      lat: r[idx.lat],
      lon: r[idx.lon],
      altitudeBaroFt: r[idx.altitudeBaroFt],
      onGround: r[idx.onGround],
      groundSpeedKt: r[idx.groundSpeedKt],
      trackDeg: r[idx.trackDeg],
      callsign: r[idx.callsign],
    })
  }
  const merged = new Map()
  for (const id of new Set([...tracks.keys(), ...fresh.keys()])) {
    const byTime = new Map()
    for (const s of tracks.get(id) ?? []) if (s.timeMs >= keepFromMs) byTime.set(s.timeMs, s)
    for (const s of fresh.get(id) ?? []) byTime.set(s.timeMs, s)
    if (byTime.size) merged.set(id, [...byTime.values()].sort((x, y) => x.timeMs - y.timeMs))
  }
  return merged
}

/** A bit more than the visible area, so small pans do not need a new request. */
function widen(b, maxSpanDeg) {
  const dx = (b.east - b.west) * 0.25
  const dy = (b.north - b.south) * 0.25
  const w = {
    west: Math.max(-180, b.west - dx),
    east: Math.min(180, b.east + dx),
    south: Math.max(-90, b.south - dy),
    north: Math.min(90, b.north + dy),
  }
  return w.east - w.west > maxSpanDeg || w.north - w.south > maxSpanDeg ? { ...b } : w
}

const covers = (outer, inner) =>
  Boolean(outer && inner) && outer.west <= inner.west && outer.east >= inner.east &&
  outer.south <= inner.south && outer.north >= inner.north

/**
 * Same interface as the live feeds (start, setViewport, stop) plus play, pause, seek and setSpeed.
 * Reports its state through onStatus({ transport: 'playback', playback: {...} }).
 */
export function createPlaybackFeed({ store, onStatus, fetchJson = getJson, maxSpanDeg = 60 }) {
  let range = null // { oldestMs, newestMs, recording, note, disabled }
  let t = null
  let playing = false
  let speed = 10
  let view = null
  let loadedBox = null
  let loadedFrom = 0
  let loadedTo = 0
  let tracks = new Map()
  let loading = null // key of the request in flight
  let controller = null
  let timer = null
  let rangeTimer = null
  let lastTick = 0
  let stopped = false
  let error = null

  function report() {
    onStatus({
      transport: 'playback',
      connection: 'open',
      error: null,
      playback: {
        time: t,
        playing,
        speed,
        loading: Boolean(loading),
        error,
        oldest: range?.oldestMs ?? null,
        newest: range?.newestMs ?? null,
        recording: range?.recording ?? null,
        note: range?.note ?? null,
        simulated: range?.simulated ?? false,
        disabled: range?.disabled ?? false,
        ready: range != null,
      },
    })
  }

  async function loadRange() {
    const res = await fetchJson('/api/v1/history/range')
    if (stopped) return
    if (!res.ok) {
      range = { disabled: res.disabled, oldestMs: null, newestMs: null }
      error = res.disabled ? null : `Could not load recordings (${res.status || 'network error'})`
      report()
      return
    }
    const d = res.data
    range = {
      oldestMs: d.oldest ? Date.parse(d.oldest) : null,
      newestMs: d.newest ? Date.parse(d.newest) : null,
      recording: d.recording,
      note: d.note,
      // Only simulated traffic is ever recorded on a server; say so while replaying it.
      simulated: Array.isArray(d.storedSources) && d.storedSources.every((s) => s === 'synthetic'),
      disabled: false,
    }
    if (t == null && range.newestMs != null) {
      // Start 30 minutes back, but not in the first minute of recordings (aircraft are still being sampled).
      t = Math.min(range.newestMs, Math.max(range.oldestMs + 60_000, range.newestMs - 30 * 60_000))
    }
    report()
  }

  async function load(from, replace) {
    if (!view) return
    const box = widen(view, maxSpanDeg)
    const to = from + WINDOW_MS
    const key = `${from}|${box.west},${box.south},${box.east},${box.north}`
    if (loading === key) return
    controller?.abort()
    const mine = new AbortController()
    controller = mine
    loading = key
    report()
    try {
      const q =
        `bbox=${box.west},${box.south},${box.east},${box.north}` +
        `&from=${new Date(from).toISOString()}&to=${new Date(to).toISOString()}`
      const res = await fetchJson(`/api/v1/history/area?${q}`, { signal: mine.signal })
      if (stopped || loading !== key) return
      if (!res.ok) throw new Error(res.data?.detail ?? `HTTP ${res.status}`)
      tracks = mergeRows(replace ? new Map() : tracks, res.data, (t ?? from) - LEAD_MS)
      if (replace) loadedFrom = from
      loadedTo = to
      loadedBox = box
      error = res.data.truncated ? 'Too many aircraft in this area: zoom in for complete playback.' : null
    } catch (e) {
      if (e.name === 'AbortError') return
      error = `Could not load recordings: ${e.message}`
    } finally {
      if (loading === key) loading = null
    }
    render()
  }

  function ensureLoaded() {
    if (t == null || !view) return
    if (t < loadedFrom || t >= loadedTo || !covers(loadedBox, view)) {
      load(t - LEAD_MS, true)
    } else if (loadedTo - t < PREFETCH_MS && !loading && range?.newestMs != null && loadedTo <= range.newestMs) {
      load(loadedTo, false)
    }
  }

  function render() {
    if (t == null || stopped) return
    const inWindow = t >= loadedFrom && t < loadedTo
    const shown = inWindow ? positionsAt(tracks, t) : []
    store.applySnapshot(range?.simulated ? shown.map((a) => ({ ...a, synthetic: true })) : shown, t)
    report()
  }

  function tick() {
    const now = performance.now()
    const dt = now - lastTick
    lastTick = now
    if (playing && t != null) {
      t += dt * speed
      if (range?.newestMs != null && t >= range.newestMs) {
        t = range.newestMs
        playing = false
      }
    }
    ensureLoaded()
    render()
  }

  return {
    transport: 'playback',
    async start() {
      store.applySnapshot([], Date.now())
      report()
      await loadRange()
      if (stopped) return
      lastTick = performance.now()
      timer = setInterval(tick, TICK_MS)
      rangeTimer = setInterval(loadRange, 60_000) // newer recordings keep arriving
      tick()
    },
    setViewport(b) {
      view = b
      if (!stopped) ensureLoaded()
    },
    play() {
      if (t == null) return
      if (range?.newestMs != null && t >= range.newestMs - 1000) t = range.oldestMs // at the end: start over
      playing = true
      lastTick = performance.now()
      report()
    },
    pause() {
      playing = false
      report()
    },
    seek(time) {
      if (range?.oldestMs == null) return
      t = Math.min(Math.max(time, range.oldestMs), range.newestMs)
      ensureLoaded()
      render()
    },
    setSpeed(s) {
      speed = s
      report()
    },
    stop() {
      stopped = true
      clearInterval(timer)
      clearInterval(rangeTimer)
      controller?.abort()
      onStatus({ playback: null })
    },
  }
}
