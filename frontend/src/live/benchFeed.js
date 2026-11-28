/**
 * Phase 1 map test (HLD 4.5): N synthetic aircraft generated in the browser, each updated once per second,
 * with no backend involved. Open the app with ?bench=5000 and read the FPS meter while panning and zooming.
 */
export function createBenchFeed({ store, onStatus, count = 5000 }) {
  const fleet = []
  let timer = null
  let version = 0
  // Spread over India, roughly 8N-34N, 68E-97E.
  for (let i = 0; i < count; i++) {
    fleet.push({
      icao24: `e${(0x10000 + i).toString(16).padStart(5, '0')}`,
      callsign: `BENCH${i}`,
      lat: 8 + Math.random() * 26,
      lon: 68 + Math.random() * 29,
      track: Math.random() * 360,
      speed: 250 + Math.random() * 250,
      alt: Math.round(Math.random() * 40) * 1000,
    })
  }

  function step() {
    version++
    const now = new Date().toISOString()
    const upserts = fleet.map((a) => {
      a.track = (a.track + (Math.random() - 0.5) * 4 + 360) % 360
      const nm = a.speed / 3600
      const rad = (a.track * Math.PI) / 180
      a.lat += (nm / 60) * Math.cos(rad)
      a.lon += ((nm / 60) * Math.sin(rad)) / Math.cos((a.lat * Math.PI) / 180)
      return {
        icao24: a.icao24, callsign: a.callsign, lat: a.lat, lon: a.lon, trackDeg: a.track,
        altitudeBaroFt: a.alt, onGround: null, groundSpeedKt: a.speed, positionTime: now, version,
        synthetic: true, source: 'bench',
      }
    })
    store.applyUpdate(upserts, [], now)
    onStatus({ lastMessageAt: Date.now() })
  }

  return {
    transport: 'bench',
    start() {
      onStatus({
        transport: 'bench',
        connection: 'open',
        source: {
          id: 'bench',
          label: `Browser benchmark: ${count} simulated aircraft`,
          synthetic: true,
          attribution: 'Generated in the browser for the map benchmark',
        },
        feed: { status: 'OK' },
      })
      step()
      timer = setInterval(step, 1000)
    },
    setViewport() {},
    stop() {
      clearInterval(timer)
    },
  }
}
