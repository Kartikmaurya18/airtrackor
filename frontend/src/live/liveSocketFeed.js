import { checkServerMessage, createDecoder } from './protocol.js'

/**
 * Phase 2 transport: one WebSocket to /ws/aircraft (HLD 3.3).
 *
 * - SUBSCRIBE with the viewport and zoom; each subscription gets a new subId, and replies for an old one are
 *   ignored. The server sends zoomed-out clients updates less often (level of detail).
 * - Protocol v2: aircraft are compact arrays, decoded with the field list from HELLO.
 * - SNAPSHOT replaces the picture; UPDATE applies changes; sequence numbers drop anything out of order.
 * - Reconnects with an increasing, randomized delay and gets a fresh snapshot (missed messages are not replayed).
 * - A watchdog closes the socket if neither data nor heartbeat arrives in time, which triggers a reconnect.
 */
export function createLiveSocketFeed({ store, onStatus, url = defaultUrl() }) {
  let ws = null
  let bbox = null
  let zoom = null
  let decoder = null
  let subCounter = 0
  let currentSubId = null
  let lastSeq = 0
  let attempt = 0
  let heartbeatMs = 10_000
  let reconnectTimer = 0
  let watchdogTimer = 0
  let stopped = false

  function connect() {
    if (stopped) return
    onStatus({ transport: 'websocket', connection: attempt === 0 ? 'connecting' : 'reconnecting' })
    ws = new WebSocket(url)
    ws.onopen = () => {
      attempt = 0
      onStatus({ connection: 'open', error: null })
      armWatchdog()
      if (bbox) subscribe()
    }
    ws.onmessage = (event) => {
      armWatchdog()
      let msg
      try {
        msg = JSON.parse(event.data)
      } catch {
        console.warn('AeroTrack: dropped non-JSON message')
        return
      }
      const problem = checkServerMessage(msg)
      if (problem) {
        console.warn(`AeroTrack: dropped message (${problem})`)
        return
      }
      handle(msg)
    }
    ws.onclose = (event) => {
      clearTimeout(watchdogTimer)
      ws = null
      currentSubId = null
      if (stopped) return
      attempt++
      const delay = Math.min(30_000, 1000 * 2 ** (attempt - 1)) * (0.5 + Math.random())
      onStatus({
        connection: 'reconnecting',
        error: event.reason || `Connection closed (${event.code})`,
        retryInMs: Math.round(delay),
      })
      reconnectTimer = setTimeout(connect, delay)
    }
    ws.onerror = () => {
      /* onclose follows and handles the retry */
    }
  }

  function handle(m) {
    switch (m.type) {
      case 'HELLO':
        decoder = createDecoder(m)
        heartbeatMs = m.heartbeatIntervalMs ?? heartbeatMs
        store.setServerTime(m.t)
        store.setThresholds(m.freshness)
        onStatus({ source: m.source, feed: m.feed, limits: m.limits })
        break
      case 'SNAPSHOT': {
        if (m.subId !== currentSubId || !decoder) return // reply for an old viewport
        lastSeq = m.seq
        const { aircraft, dropped } = decoder.decodeAll(m.aircraft)
        if (dropped) console.warn(`AeroTrack: dropped ${dropped} invalid aircraft from SNAPSHOT`)
        store.applySnapshot(aircraft, m.t)
        onStatus({ feed: m.feed, lastMessageAt: Date.now(), truncated: m.truncated })
        break
      }
      case 'UPDATE': {
        if (m.subId !== currentSubId || m.seq <= lastSeq || !decoder) return
        lastSeq = m.seq
        const { aircraft, dropped } = decoder.decodeAll(m.upserts)
        if (dropped) console.warn(`AeroTrack: dropped ${dropped} invalid aircraft from UPDATE`)
        store.applyUpdate(aircraft, m.removes, m.t)
        onStatus({ lastMessageAt: Date.now() })
        break
      }
      case 'HEARTBEAT':
        store.setServerTime(m.t)
        onStatus({ feed: m.feed, lastHeartbeatAt: Date.now() })
        break
      case 'ERROR':
        console.warn(`AeroTrack server: ${m.code}: ${m.message}`)
        onStatus({ error: `${m.code}: ${m.message}` })
        break
    }
  }

  function subscribe() {
    currentSubId = `s${++subCounter}`
    lastSeq = 0
    ws.send(JSON.stringify({ type: 'SUBSCRIBE', subId: currentSubId, bbox, zoom }))
  }

  function armWatchdog() {
    clearTimeout(watchdogTimer)
    watchdogTimer = setTimeout(() => ws?.close(4000, 'No data or heartbeat'), heartbeatMs * 2.5)
  }

  return {
    transport: 'websocket',
    start: connect,
    setViewport(b, z) {
      bbox = b
      zoom = Number.isFinite(z) ? Math.round(z * 10) / 10 : null
      if (ws?.readyState === WebSocket.OPEN) subscribe()
    },
    stop() {
      stopped = true
      clearTimeout(reconnectTimer)
      clearTimeout(watchdogTimer)
      ws?.close(1000, 'Page closed')
    },
  }
}

function defaultUrl() {
  const scheme = window.location.protocol === 'https:' ? 'wss' : 'ws'
  return `${scheme}://${window.location.host}/ws/aircraft`
}
