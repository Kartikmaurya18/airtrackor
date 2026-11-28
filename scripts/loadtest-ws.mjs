#!/usr/bin/env node
/**
 * WebSocket load test for /ws/aircraft (HLD 4.5 "Live delivery" and "slow clients / reconnect storm").
 * Test YOUR OWN backend only, never a public provider.
 *
 * Simulates N browsers with a realistic mix of viewports:
 *   70% city view (about 1.5 degrees, zoom 9), 20% regional (6 degrees, zoom 6), 10% country (25 degrees, zoom 4.2).
 * 20% of clients pan every 30 s (new SUBSCRIBE, new snapshot).
 *
 * Measures per viewport tier: payload bytes per client per second, message rate, and delivery delay
 * (receive time minus the message's serverTime; client and server share this PC's clock). The backend also
 * batches changes for up to one batch interval before sending, which is not included in that delay.
 * Messages are not JSON-parsed (only `type` and `serverTime` are read), so the load generator stays cheap.
 *
 * Usage: node scripts/loadtest-ws.mjs --clients 1000 --duration 60 [--workers 4] [--url ws://localhost:8081/ws/aircraft]
 *        [--center 21,79] [--spread 10]
 * Start the backend with enough synthetic aircraft and sessions, e.g.:
 *   --aerotrack.synthetic.aircraft-count=5000 --aerotrack.synthetic.center-lat=21 --aerotrack.synthetic.center-lon=79
 *   --aerotrack.synthetic.radius-nm=900 --aerotrack.realtime.max-sessions=2000
 */
import { Worker, isMainThread, parentPort, workerData } from 'node:worker_threads'
import { fileURLToPath } from 'node:url'

const TIERS = [
  { name: 'city', share: 0.7, span: 1.5, zoom: 9 },
  { name: 'regional', share: 0.2, span: 6, zoom: 6 },
  { name: 'country', share: 0.1, span: 25, zoom: 4.2 },
]

function parseArgs(argv) {
  const a = { clients: 100, duration: 60, workers: 4, url: 'ws://localhost:8081/ws/aircraft', center: '21,79', spread: 10, ramp: 10 }
  for (let i = 0; i < argv.length; i += 2) a[argv[i].replace(/^--/, '')] = argv[i + 1]
  for (const k of ['clients', 'duration', 'workers', 'spread', 'ramp']) a[k] = Number(a[k])
  const [lat, lon] = a.center.split(',').map(Number)
  return { ...a, lat, lon }
}

// ---------------- worker: runs a share of the clients ----------------
function runWorker({ ids, url, lat, lon, spread, duration, ramp, clientsTotal }) {
  const stats = Object.fromEntries(TIERS.map((t) => [t.name, { clients: 0, bytes: 0, messages: 0, updates: 0, delays: [], snapshots: 0, snapshotMs: [], closes: 0, errors: 0 }]))
  const sockets = []
  const endAt = Date.now() + ramp * 1000 + duration * 1000
  const measureFrom = Date.now() + ramp * 1000 + 5000 // ignore warm-up

  const tierFor = (id) => {
    const r = ((id * 2654435761) % 1000) / 1000 // deterministic spread over tiers
    let acc = 0
    for (const t of TIERS) {
      acc += t.share
      if (r < acc) return t
    }
    return TIERS[0]
  }
  const bboxFor = (tier) => {
    const cLat = lat + (Math.random() * 2 - 1) * (tier.name === 'country' ? 2 : spread)
    const cLon = lon + (Math.random() * 2 - 1) * (tier.name === 'country' ? 2 : spread)
    const h = tier.span / 2
    const r = (v) => Math.round(v * 1e4) / 1e4
    return { north: r(Math.min(85, cLat + h)), south: r(Math.max(-85, cLat - h)), east: r(Math.min(180, cLon + h)), west: r(Math.max(-180, cLon - h)) }
  }

  ids.forEach((id, n) => {
    setTimeout(() => {
      const tier = tierFor(id)
      const s = stats[tier.name]
      s.clients++
      let sub = 0
      let subscribedAt = 0
      const ws = new WebSocket(url)
      sockets.push(ws)
      const subscribe = () => {
        subscribedAt = Date.now()
        ws.send(JSON.stringify({ type: 'SUBSCRIBE', subId: `c${id}s${++sub}`, bbox: bboxFor(tier), zoom: tier.zoom }))
      }
      ws.onmessage = (ev) => {
        const now = Date.now()
        const data = ev.data
        const head = typeof data === 'string' ? data.slice(0, 160) : ''
        const type = /"type":"([A-Z]+)"/.exec(head)?.[1]
        if (type === 'HELLO') {
          subscribe()
          if (id % 5 === 0) setInterval(() => ws.readyState === 1 && subscribe(), 30_000) // 20% pan
          return
        }
        if (type === 'SNAPSHOT') s.snapshotMs.push(now - subscribedAt) // always, including the connect storm
        if (now < measureFrom) return
        s.messages++
        s.bytes += typeof data === 'string' ? Buffer.byteLength(data) : data.byteLength ?? 0
        if (type === 'SNAPSHOT') {
          s.snapshots++
        } else if (type === 'UPDATE') {
          s.updates++
          const st = /"serverTime":"([^"]+)"/.exec(head)?.[1] ?? /"t":(\d+)/.exec(head)?.[1]
          const t = st == null ? NaN : /^\d+$/.test(st) ? Number(st) : Date.parse(st)
          if (!Number.isNaN(t) && s.delays.length < 200_000) s.delays.push(now - t)
        }
      }
      ws.onerror = () => s.errors++
      ws.onclose = () => s.closes++
    }, (n / ids.length) * ramp * 1000)
  })

  setTimeout(() => {
    sockets.forEach((ws) => ws.readyState === 1 && ws.close(1000))
    parentPort.postMessage(stats)
  }, endAt - Date.now())
}

// ---------------- main: start workers, merge stats, print ----------------
async function main() {
  const a = parseArgs(process.argv.slice(2))
  const workers = Math.max(1, Math.min(a.workers, a.clients))
  console.log(`Load test: ${a.clients} clients over ${workers} workers, ramp ${a.ramp} s, measure ${a.duration - 5} s, ${a.url}`)
  const httpBase = a.url.replace(/^ws/, 'http').replace(/\/ws\/aircraft$/, '')
  const metric = async (name, tag) => {
    try {
      const r = await fetch(`${httpBase}/actuator/metrics/${name}${tag ? `?tag=${tag}` : ''}`)
      if (!r.ok) return null
      const m = await r.json()
      return Object.fromEntries(m.measurements.map((x) => [x.statistic, x.value]))
    } catch {
      return null
    }
  }
  const cpuSamples = []
  const cpuTimer = setInterval(async () => {
    const c = await metric('process.cpu.usage')
    if (c) cpuSamples.push(c.VALUE)
  }, 2000)

  // Server-side view of the same window (available when the backend exposes aerotrack.ws.payload.bytes).
  const serverBytes = async () => (await metric('aerotrack.ws.payload.bytes'))?.COUNT ?? null
  let serverBytesStart = null
  let serverBytesEnd = null
  setTimeout(async () => { serverBytesStart = await serverBytes() }, (a.ramp + 5) * 1000)
  setTimeout(async () => { serverBytesEnd = await serverBytes() }, (a.ramp + a.duration) * 1000 - 200)

  const ids = [...Array(a.clients).keys()]
  const parts = await Promise.all([...Array(workers).keys()].map((w) => new Promise((resolve, reject) => {
    const worker = new Worker(fileURLToPath(import.meta.url), {
      workerData: { ids: ids.filter((i) => i % workers === w), url: a.url, lat: a.lat, lon: a.lon, spread: a.spread, duration: a.duration, ramp: a.ramp, clientsTotal: a.clients },
    })
    worker.on('message', resolve)
    worker.on('error', reject)
  })))
  clearInterval(cpuTimer)

  const seconds = a.duration - 5
  const pctl = (xs, p) => {
    if (!xs.length) return null
    const s = [...xs].sort((x, y) => x - y)
    return s[Math.min(s.length - 1, Math.floor((p / 100) * s.length))]
  }
  console.log('')
  const rows = []
  let totalBytes = 0
  const allDelays = []
  for (const t of TIERS) {
    const m = { clients: 0, bytes: 0, messages: 0, updates: 0, delays: [], snapshots: 0, snapshotMs: [], closes: 0, errors: 0 }
    for (const p of parts) {
      const s = p[t.name]
      for (const k of ['clients', 'bytes', 'messages', 'updates', 'snapshots', 'closes', 'errors']) m[k] += s[k]
      m.delays.push(...s.delays)
      m.snapshotMs.push(...s.snapshotMs)
    }
    totalBytes += m.bytes
    allDelays.push(...m.delays)
    const kbps = m.clients ? m.bytes / m.clients / seconds / 1024 : 0
    rows.push([t.name, m.clients, `${kbps.toFixed(1)} KB/s`, m.clients ? (m.updates / m.clients / seconds).toFixed(2) : '-',
      `${pctl(m.delays, 50) ?? '-'} / ${pctl(m.delays, 95) ?? '-'} ms`, `${pctl(m.snapshotMs, 50) ?? '-'} / ${pctl(m.snapshotMs, 95) ?? '-'} ms`,
      m.closes - m.clients > 0 ? m.closes - m.clients : 0, m.errors])
  }
  const headers = ['Tier', 'Clients', 'Payload per client', 'Updates/s per client', 'Delay p50 / p95', 'Snapshot p50 / p95', 'Early closes', 'Errors']
  const widths = headers.map((h, i) => Math.max(h.length, ...rows.map((r) => String(r[i]).length)))
  const line = (c) => c.map((v, i) => String(v).padEnd(widths[i])).join('  ')
  console.log(line(headers))
  console.log(widths.map((w) => '-'.repeat(w)).join('  '))
  rows.forEach((r) => console.log(line(r)))

  const within2s = allDelays.length ? allDelays.filter((d) => d <= 2000).length / allDelays.length : null
  const batch = await metric('aerotrack.ingest.batch.processing')
  const mem = await metric('jvm.memory.used', 'area:heap')
  console.log(`\nTotal payload: ${(totalBytes / seconds / 1024 / 1024).toFixed(2)} MB/s (${((totalBytes * 8) / seconds / 1e6).toFixed(1)} Mbit/s) before WebSocket compression`)
  if (serverBytesStart != null && serverBytesEnd != null) {
    const secs = a.duration - 5 - 0.2
    console.log(`Server sent: ${((serverBytesEnd - serverBytesStart) / secs / 1024 / 1024).toFixed(2)} MB/s payload (its own counter; compare with what clients received to spot a saturated load generator)`)
  }
  console.log(`Updates delivered within 2 s of being sent: ${within2s == null ? '-' : (within2s * 100).toFixed(1) + '%'} (HLD target 95% within 2 s of backend receipt; batching adds up to 1 batch interval)`)
  console.log(`Backend CPU (process, 0-1): avg ${cpuSamples.length ? (cpuSamples.reduce((x, y) => x + y, 0) / cpuSamples.length).toFixed(2) : '-'}, max ${cpuSamples.length ? Math.max(...cpuSamples).toFixed(2) : '-'}`)
  console.log(`Backend heap used now: ${mem ? (mem.VALUE / 1024 / 1024).toFixed(0) + ' MB' : '-'}; ingest batch processing max: ${batch?.MAX != null ? (batch.MAX * 1000).toFixed(1) + ' ms' : '-'}`)
  process.exit(0)
}

if (isMainThread) await main()
else runWorker(workerData)
