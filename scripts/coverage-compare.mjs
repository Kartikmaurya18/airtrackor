#!/usr/bin/env node
/**
 * Phase 0 source comparison: which free ADS-B source actually covers India?
 *
 * Polls several providers for the same circle at the same moment and compares what each one sees.
 * Counts only positions inside the circle, and separates them by position age:
 *   fresh   <= 15 s   (LIVE in the app)
 *   usable  <= 60 s   (LIVE or STALE; the app shows these)
 *   ignored >  60 s   (the app would drop these)
 * "Share" is the fraction of all fresh aircraft (seen by any source in that poll) that a source saw.
 *
 * Usage (from the repo root):
 *   node scripts/coverage-compare.mjs                        5 min around Mumbai, 100 nm, every 20 s
 *   node scripts/coverage-compare.mjs --minutes 10 --radius 250
 *   node scripts/coverage-compare.mjs --cities               one pass over 6 metro airports, 2 rounds
 *   node scripts/coverage-compare.mjs --report               combine all saved runs in scripts/out/
 *   options: --lat --lon --radius <nm, max 250> --minutes --interval <s, min 10> --sources adsbfi,adsblol,opensky
 *
 * Request budget (checked 28 Nov 2026): adsb.fi 1 request/s; adsb.lol 500 requests/day; OpenSky anonymous
 * 400 credits/day (1 credit per area up to 25 square degrees, 2 up to 100). A default run uses 15 requests per
 * source. airplanes.live returned HTTP 403 ("contact us") for anonymous API use and is skipped unless named.
 *
 * Terms: these feeds are for personal, non-commercial use. Only counts are saved, not positions.
 */
import { mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const OUT_DIR = join(dirname(fileURLToPath(import.meta.url)), 'out')
const USER_AGENT = 'aerotrack-prototype (coverage check)'
const FRESH_S = 15
const USABLE_S = 60

const CITIES = {
  Mumbai: [19.0896, 72.8656],
  Delhi: [28.5562, 77.1],
  Bengaluru: [13.1986, 77.7066],
  Chennai: [12.9941, 80.1709],
  Kolkata: [22.6547, 88.4467],
  Hyderabad: [17.2403, 78.4294],
}

// ---------- sources ----------

/** readsb-style JSON (adsb.fi, adsb.lol, airplanes.live): list under "aircraft" or "ac"; seen_pos = age in s. */
function parseReadsb(body) {
  const list = body.aircraft ?? body.ac ?? []
  return list
    .filter((a) => a.hex && a.lat != null && a.lon != null)
    .map((a) => ({ hex: a.hex.toLowerCase(), lat: a.lat, lon: a.lon, ageS: a.seen_pos ?? null }))
}

/** OpenSky state vectors: [icao24, callsign, country, time_position, last_contact, lon, lat, ...]. */
function parseOpenSky(body) {
  return (body.states ?? [])
    .filter((s) => s[3] != null && s[5] != null && s[6] != null)
    .map((s) => ({ hex: s[0].toLowerCase(), lat: s[6], lon: s[5], ageS: body.time - s[3] }))
}

function openSkyBox(lat, lon, radiusNm) {
  const dLat = radiusNm / 60
  const dLon = radiusNm / (60 * Math.cos((lat * Math.PI) / 180))
  return { lamin: lat - dLat, lamax: lat + dLat, lomin: lon - dLon, lomax: lon + dLon, sqDeg: 4 * dLat * dLon }
}

const f4 = (v) => v.toFixed(4)
const SOURCES = {
  adsbfi: {
    name: 'adsb.fi',
    url: (lat, lon, r) => `https://opendata.adsb.fi/api/v2/lat/${lat}/lon/${lon}/dist/${r}`,
    parse: parseReadsb,
  },
  adsblol: {
    name: 'adsb.lol',
    url: (lat, lon, r) => `https://api.adsb.lol/v2/point/${lat}/${lon}/${r}`,
    parse: parseReadsb,
  },
  opensky: {
    name: 'OpenSky',
    url: (lat, lon, r) => {
      const b = openSkyBox(lat, lon, r)
      return `https://opensky-network.org/api/states/all?lamin=${f4(b.lamin)}&lomin=${f4(b.lomin)}&lamax=${f4(b.lamax)}&lomax=${f4(b.lomax)}`
    },
    parse: parseOpenSky,
  },
  airplaneslive: {
    name: 'airplanes.live',
    url: (lat, lon, r) => `https://api.airplanes.live/v2/point/${lat}/${lon}/${r}`,
    parse: parseReadsb,
  },
}
const DEFAULT_SOURCES = ['adsbfi', 'adsblol', 'opensky']

// ---------- helpers ----------

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const istTime = (d = new Date()) => d.toLocaleTimeString('en-GB', { timeZone: 'Asia/Kolkata', hour12: false })
const istStamp = (d = new Date()) => {
  const p = Object.fromEntries(
    new Intl.DateTimeFormat('en-GB', {
      timeZone: 'Asia/Kolkata', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false,
    }).formatToParts(d).map((x) => [x.type, x.value]),
  )
  return `${p.year}${p.month}${p.day}-${p.hour}${p.minute}`
}
const median = (xs) => {
  if (!xs.length) return null
  const s = [...xs].sort((a, b) => a - b)
  return s.length % 2 ? s[(s.length - 1) / 2] : (s[s.length / 2 - 1] + s[s.length / 2]) / 2
}
const avg = (xs) => (xs.length ? xs.reduce((a, b) => a + b, 0) / xs.length : null)
const fmt = (v, d = 1) => (v == null || Number.isNaN(v) ? '-' : Number(v).toFixed(d))
const pct = (v) => (v == null ? '-' : `${Math.round(v * 100)}%`)

function distanceNm(lat1, lon1, lat2, lon2) {
  const r = Math.PI / 180
  const a = Math.sin(((lat2 - lat1) * r) / 2) ** 2
    + Math.cos(lat1 * r) * Math.cos(lat2 * r) * Math.sin(((lon2 - lon1) * r) / 2) ** 2
  return 2 * 3440.065 * Math.asin(Math.min(1, Math.sqrt(a)))
}

function table(headers, rows) {
  const widths = headers.map((h, i) => Math.max(h.length, ...rows.map((r) => String(r[i]).length)))
  const line = (cells) => cells.map((c, i) => String(c).padEnd(widths[i])).join('  ')
  console.log(line(headers))
  console.log(widths.map((w) => '-'.repeat(w)).join('  '))
  rows.forEach((r) => console.log(line(r)))
}

function parseArgs(argv) {
  const args = { lat: CITIES.Mumbai[0], lon: CITIES.Mumbai[1], radius: 100, minutes: 5, interval: 20, rounds: 2, place: 'Mumbai' }
  for (let i = 0; i < argv.length; i++) {
    const k = argv[i].replace(/^--/, '')
    if (['cities', 'report'].includes(k)) args[k] = true
    else args[k] = argv[++i]
  }
  for (const k of ['lat', 'lon', 'radius', 'minutes', 'interval', 'rounds']) args[k] = Number(args[k])
  if (argv.includes('--lat') || argv.includes('--lon')) args.place = `${args.lat},${args.lon}`
  if (!(args.radius >= 1 && args.radius <= 250)) throw new Error('--radius must be 1-250 nm')
  if (!(args.interval >= 10)) throw new Error('--interval must be at least 10 s')
  args.sources = (args.sources ?? DEFAULT_SOURCES.join(',')).split(',').map((s) => s.trim())
  for (const s of args.sources) if (!SOURCES[s]) throw new Error(`unknown source ${s}; use ${Object.keys(SOURCES).join(', ')}`)
  return args
}

// ---------- polling ----------

/** One request: aircraft inside the circle, classified by age. Never throws. */
async function poll(key, lat, lon, radius) {
  const src = SOURCES[key]
  const started = performance.now()
  try {
    const res = await fetch(src.url(lat, lon, radius), {
      headers: { 'User-Agent': USER_AGENT, Accept: 'application/json' },
      signal: AbortSignal.timeout(15_000),
    })
    const remaining = res.headers.get('x-ratelimit-remaining') ?? res.headers.get('x-rate-limit-remaining')
    if (!res.ok) {
      return { ok: false, status: res.status, error: `HTTP ${res.status}`, fatal: [401, 403].includes(res.status), remaining }
    }
    const inside = src.parse(await res.json()).filter((a) => distanceNm(lat, lon, a.lat, a.lon) <= radius)
    const usable = inside.filter((a) => a.ageS != null && a.ageS <= USABLE_S)
    return {
      ok: true,
      latencyMs: Math.round(performance.now() - started),
      remaining,
      total: inside.length,
      fresh: new Set(inside.filter((a) => a.ageS != null && a.ageS <= FRESH_S).map((a) => a.hex)),
      usable: new Set(usable.map((a) => a.hex)),
      ignored: inside.length - usable.length,
      ages: usable.map((a) => a.ageS),
    }
  } catch (e) {
    return { ok: false, error: e.name === 'TimeoutError' ? 'timeout' : e.message }
  }
}

/** Polls every active source once, one after another (at least 1.1 s apart). */
async function pollAll(active, lat, lon, radius) {
  const out = {}
  for (const key of [...active]) { // copy: a source refusing access is removed from `active` below
    out[key] = await poll(key, lat, lon, radius)
    if (out[key].fatal) {
      console.log(`  ${SOURCES[key].name}: ${out[key].error}; skipping it for the rest of this run`)
      active.splice(active.indexOf(key), 1)
    }
    await sleep(1100)
  }
  return out
}

function freshUnion(results) {
  const u = new Set()
  for (const r of Object.values(results)) if (r.ok) r.fresh.forEach((h) => u.add(h))
  return u
}

// ---------- mode: single point over time ----------

async function runPoint(args) {
  const startedIst = istStamp()
  const active = [...args.sources]
  const polls = Math.max(1, Math.floor((args.minutes * 60) / args.interval))
  const box = openSkyBox(args.lat, args.lon, args.radius)
  console.log(`Coverage around ${args.place} (${args.lat}, ${args.lon}), radius ${args.radius} nm: ${polls} polls, every ${args.interval} s.`)
  console.log(`Sources: ${active.map((k) => SOURCES[k].name).join(', ')}. Requests per source: ${polls}` +
    (active.includes('opensky') ? ` (OpenSky: ${box.sqDeg <= 25 ? 1 : box.sqDeg <= 100 ? 2 : 3} credit(s) each)` : '') + '.')
  console.log(`Counts are aircraft inside the circle: fresh = position <= ${FRESH_S} s old; share = fraction of all fresh aircraft any source saw.\n`)

  const stats = Object.fromEntries(active.map((k) => [k, {
    okPolls: 0, errors: [], fresh: [], usable: [], ignored: [], shares: [], ages: [], latency: [], seen: new Set(), remaining: null,
  }]))
  const unionSizes = []
  const allSeen = new Set()

  for (let i = 1; i <= polls; i++) {
    const cycleStart = Date.now()
    const results = await pollAll(active, args.lat, args.lon, args.radius)
    const union = freshUnion(results)
    unionSizes.push(union.size)
    const cells = []
    for (const [key, r] of Object.entries(results)) {
      const s = stats[key]
      if (r.remaining != null) s.remaining = r.remaining
      if (!r.ok) {
        s.errors.push(r.error)
        cells.push(`${SOURCES[key].name} ${r.error}`)
        continue
      }
      s.okPolls++
      s.fresh.push(r.fresh.size)
      s.usable.push(r.usable.size)
      s.ignored.push(r.ignored)
      s.ages.push(...r.ages)
      s.latency.push(r.latencyMs)
      r.usable.forEach((h) => { s.seen.add(h); allSeen.add(h) })
      if (union.size) s.shares.push([...r.fresh].filter((h) => union.has(h)).length / union.size)
      cells.push(`${SOURCES[key].name} ${r.fresh.size}/${r.usable.size}/${r.total}`)
    }
    console.log(`${istTime()}  poll ${String(i).padStart(2)}/${polls}  any-source fresh=${String(union.size).padEnd(3)} | ${cells.join(' | ')}   (fresh/usable/all)`)
    if (i < polls) await sleep(Math.max(0, args.interval * 1000 - (Date.now() - cycleStart)))
  }

  const summary = Object.entries(stats).map(([key, s]) => {
    const onlyHere = [...s.seen].filter((h) => Object.entries(stats).every(([k2, s2]) => k2 === key || !s2.seen.has(h))).length
    return {
      source: key, name: SOURCES[key].name, okPolls: s.okPolls, polls: s.okPolls + s.errors.length, errors: s.errors.length, firstError: s.errors[0] ?? null,
      avgFresh: avg(s.fresh), avgUsable: avg(s.usable), avgIgnored: avg(s.ignored),
      medianAgeS: median(s.ages), avgShare: avg(s.shares), distinct: s.seen.size, onlyHere,
      latencyP50Ms: median(s.latency), rateLimitRemaining: s.remaining,
    }
  })
  printPointSummary(summary, avg(unionSizes), allSeen.size)
  save({
    mode: 'point', place: args.place, lat: args.lat, lon: args.lon, radiusNm: args.radius,
    startedIst, polls, intervalS: args.interval, avgFreshUnion: avg(unionSizes), distinctAll: allSeen.size, summary,
  })
}

function printPointSummary(summary, avgUnion, distinctAll) {
  console.log(`\nSummary. Any source, per poll: ${fmt(avgUnion)} fresh aircraft on average; ${distinctAll} distinct aircraft over the run.\n`)
  table(
    ['Source', 'OK polls', 'Avg fresh', 'Avg usable', 'Avg >60s', 'Median age', 'Share of fresh', 'Distinct', 'Only here', 'Latency', 'Quota left'],
    [...summary].sort((a, b) => (b.avgShare ?? -1) - (a.avgShare ?? -1)).map((s) => [
      s.name, `${s.okPolls}/${s.polls}`, fmt(s.avgFresh), fmt(s.avgUsable), fmt(s.avgIgnored),
      s.medianAgeS == null ? '-' : `${fmt(s.medianAgeS)} s`, pct(s.avgShare), s.distinct, s.onlyHere,
      s.latencyP50Ms == null ? '-' : `${s.latencyP50Ms} ms`, s.rateLimitRemaining ?? '-',
    ]),
  )
  console.log('\nShare of fresh: of all aircraft any source had a fresh position for, the average fraction this source had.')
  console.log('Only here: aircraft (usable, <= 60 s) that no other source showed during the run.')
}

// ---------- mode: India cities snapshot ----------

async function runCities(args) {
  const startedIst = istStamp()
  const active = [...args.sources]
  const radius = Math.min(args.radius, 100)
  console.log(`India snapshot: ${Object.keys(CITIES).length} airports, ${radius} nm each, ${args.rounds} round(s), sources: ${active.map((k) => SOURCES[k].name).join(', ')}.\n`)
  const acc = {} // city -> source -> {fresh: [], share: []}, plus union
  for (let round = 1; round <= args.rounds; round++) {
    for (const [city, [lat, lon]] of Object.entries(CITIES)) {
      const results = await pollAll(active, lat, lon, radius)
      const union = freshUnion(results)
      acc[city] ??= { union: [] }
      acc[city].union.push(union.size)
      for (const [key, r] of Object.entries(results)) {
        acc[city][key] ??= { fresh: [], share: [], errors: 0 }
        if (!r.ok) { acc[city][key].errors++; continue }
        acc[city][key].fresh.push(r.fresh.size)
        if (union.size) acc[city][key].share.push([...r.fresh].filter((h) => union.has(h)).length / union.size)
      }
      console.log(`${istTime()}  round ${round}  ${city.padEnd(10)} any-source fresh=${String(union.size).padEnd(3)} | ` +
        Object.entries(results).map(([k, r]) => `${SOURCES[k].name} ${r.ok ? r.fresh.size : r.error}`).join(' | '))
    }
    if (round < args.rounds) await sleep(30_000)
  }
  const keys = args.sources
  console.log('\nAverage fresh aircraft per airport (share of any-source fresh in brackets):\n')
  table(['Airport', 'Any source', ...keys.map((k) => SOURCES[k].name)], Object.entries(acc).map(([city, a]) => [
    city, fmt(avg(a.union)), ...keys.map((k) => (a[k] && a[k].fresh.length ? `${fmt(avg(a[k].fresh))} (${pct(avg(a[k].share))})` : 'error')),
  ]))
  const overall = Object.fromEntries(keys.map((k) => [k, avg(Object.values(acc).flatMap((a) => a[k]?.share ?? []))]))
  console.log(`\nOverall share across airports: ${keys.map((k) => `${SOURCES[k].name} ${pct(overall[k])}`).join(', ')}`)
  save({
    mode: 'cities', radiusNm: radius, rounds: args.rounds, startedIst,
    cities: Object.fromEntries(Object.entries(acc).map(([city, a]) => [city, {
      avgFreshUnion: avg(a.union),
      sources: Object.fromEntries(keys.map((k) => [k, { avgFresh: avg(a[k]?.fresh ?? []), avgShare: avg(a[k]?.share ?? []), errors: a[k]?.errors ?? 0 }])),
    }])),
    overallShare: overall,
  })
}

// ---------- mode: report over saved runs ----------

function runReport() {
  let files = []
  try {
    files = readdirSync(OUT_DIR).filter((f) => /^coverage-.*\.json$/.test(f)).sort()
  } catch { /* no folder yet */ }
  if (!files.length) {
    console.log(`No saved runs in ${OUT_DIR}. Run the script first.`)
    return
  }
  const runs = files.map((f) => JSON.parse(readFileSync(join(OUT_DIR, f), 'utf8')))
  const points = runs.filter((r) => r.mode === 'point')
  if (points.length) {
    const keys = [...new Set(points.flatMap((r) => r.summary.map((s) => s.source)))]
    console.log('Point runs (avg fresh aircraft per poll; share of any-source fresh in brackets):\n')
    table(['Started (IST)', 'Place', 'Radius', 'Any source', ...keys.map((k) => SOURCES[k]?.name ?? k)], points.map((r) => [
      r.startedIst, r.place, `${r.radiusNm} nm`, fmt(r.avgFreshUnion),
      ...keys.map((k) => {
        const s = r.summary.find((x) => x.source === k)
        return s && s.okPolls ? `${fmt(s.avgFresh)} (${pct(s.avgShare)})` : s ? 'errors' : '-'
      }),
    ]))
    console.log(`\nAverage share over ${points.length} point run(s): ` + keys.map((k) => {
      const shares = points.flatMap((r) => r.summary.filter((s) => s.source === k && s.avgShare != null).map((s) => s.avgShare))
      return `${SOURCES[k]?.name ?? k} ${pct(avg(shares))}`
    }).join(', '))
  }
  const cityRuns = runs.filter((r) => r.mode === 'cities')
  for (const r of cityRuns) {
    console.log(`\nIndia snapshot ${r.startedIst} (${r.radiusNm} nm): ` +
      Object.entries(r.cities).map(([c, v]) => `${c} ${fmt(v.avgFreshUnion)}`).join(', ') +
      ` | overall share: ` + Object.entries(r.overallShare).map(([k, v]) => `${SOURCES[k]?.name ?? k} ${pct(v)}`).join(', '))
  }
}

function save(data) {
  mkdirSync(OUT_DIR, { recursive: true })
  const file = join(OUT_DIR, `coverage-${data.mode}-${data.startedIst}.json`)
  writeFileSync(file, JSON.stringify(data, null, 2))
  console.log(`\nSaved ${file}`)
}

// ---------- main ----------

const args = parseArgs(process.argv.slice(2))
if (args.report) runReport()
else if (args.cities) await runCities(args)
else await runPoint(args)
