/**
 * Phase 1 transport: polls GET /api/v1/aircraft for the current viewport. Kept as a fallback and for
 * debugging (open the app with ?transport=rest). Phase 2 uses the WebSocket feed instead.
 */
export function createRestPollingFeed({ store, onStatus, intervalMs = 2000 }) {
  let bbox = null
  let timer = null
  let healthTimer = null
  let controller = null
  let stopped = false

  async function poll() {
    if (stopped) return
    if (bbox) {
      controller = new AbortController()
      try {
        const q = `${bbox.west},${bbox.south},${bbox.east},${bbox.north}`
        const res = await fetch(`/api/v1/aircraft?bbox=${q}&limit=10000`, { signal: controller.signal })
        if (!res.ok) throw new Error(`HTTP ${res.status}`)
        const body = await res.json()
        store.applySnapshot(body.aircraft, body.serverTime)
        onStatus({ connection: 'open', source: body.source, lastMessageAt: Date.now(), error: null })
      } catch (e) {
        if (e.name !== 'AbortError') onStatus({ connection: 'reconnecting', error: e.message })
      }
    }
    if (!stopped) timer = setTimeout(poll, intervalMs)
  }

  async function pollHealth() {
    try {
      const res = await fetch('/api/v1/health')
      if (res.ok) {
        const body = await res.json()
        onStatus({ feed: body.feed, source: body.feed.source })
      }
    } catch {
      /* connection state is reported by poll() */
    }
  }

  return {
    transport: 'rest',
    start() {
      onStatus({ transport: 'rest', connection: 'connecting' })
      poll()
      pollHealth()
      healthTimer = setInterval(pollHealth, 5000)
    },
    setViewport(b) {
      bbox = b
      clearTimeout(timer)
      controller?.abort()
      poll()
    },
    stop() {
      stopped = true
      clearTimeout(timer)
      clearInterval(healthTimer)
      controller?.abort()
    },
  }
}
