/**
 * Protocol v2 (docs/websocket-protocol.md): runtime checks and decoding for server messages. JavaScript has no
 * compile-time types here, so every message is checked before it touches the store (HLD 4.3).
 *
 * Aircraft arrive as compact arrays; HELLO says which field each position holds and lists the sources that
 * the per-aircraft `source` index refers to.
 */
export const PROTOCOL_VERSION = 2

const isObj = (v) => v !== null && typeof v === 'object' && !Array.isArray(v)
const isNum = (v) => typeof v === 'number' && Number.isFinite(v)
const isStr = (v) => typeof v === 'string'
const REQUIRED_FIELDS = ['icao24', 'lat', 'lon', 'positionTime', 'version']

/** Checks a decoded aircraft object. positionTime may be epoch ms (stream) or ISO-8601 (REST). */
export function checkAircraft(a) {
  if (!isObj(a)) return 'aircraft is not an object'
  if (!isStr(a.icao24) || !/^~?[0-9a-f]{6}$/.test(a.icao24)) return 'bad icao24'
  if (!isNum(a.lat) || a.lat < -90 || a.lat > 90) return `bad lat for ${a.icao24}`
  if (!isNum(a.lon) || a.lon < -180 || a.lon > 180) return `bad lon for ${a.icao24}`
  const t = a.positionTime
  if (!(isNum(t) || (isStr(t) && !Number.isNaN(Date.parse(t))))) return `bad positionTime for ${a.icao24}`
  if (!isNum(a.version)) return `bad version for ${a.icao24}`
  if (a.trackDeg != null && !isNum(a.trackDeg)) return `bad trackDeg for ${a.icao24}`
  return null
}

/** Checks the envelope of a server message (not the aircraft inside it). Returns null when usable. */
export function checkServerMessage(m) {
  if (!isObj(m)) return 'message is not an object'
  if (m.v !== PROTOCOL_VERSION) return `unsupported protocol version ${m.v}`
  switch (m.type) {
    case 'HELLO':
      if (!Array.isArray(m.fields) || !REQUIRED_FIELDS.every((f) => m.fields.includes(f))) return 'HELLO without usable fields'
      if (!Array.isArray(m.sources) || !isObj(m.freshness)) return 'HELLO without sources or freshness'
      return null
    case 'SNAPSHOT':
      if (!isStr(m.subId) || !isNum(m.seq)) return 'SNAPSHOT without subId or seq'
      return Array.isArray(m.aircraft) ? null : 'SNAPSHOT without aircraft'
    case 'UPDATE':
      if (!isStr(m.subId) || !isNum(m.seq)) return 'UPDATE without subId or seq'
      if (!Array.isArray(m.upserts)) return 'UPDATE without upserts'
      if (!Array.isArray(m.removes) || !m.removes.every((r) => isObj(r) && isStr(r.icao24))) return 'bad removes'
      return null
    case 'HEARTBEAT':
      return isObj(m.feed) ? null : 'HEARTBEAT without feed'
    case 'ERROR':
      return isStr(m.code) ? null : 'ERROR without code'
    default:
      return `unknown message type ${m.type}`
  }
}

/**
 * Builds a decoder from HELLO: array -> aircraft object (with source id and synthetic flag from the source
 * table). Returns { decode, decodeAll }; decodeAll drops invalid aircraft and reports how many it dropped.
 */
export function createDecoder(hello) {
  const fields = hello.fields
  const sources = hello.sources
  const decode = (arr) => {
    if (!Array.isArray(arr) || arr.length !== fields.length) return null
    const a = {}
    for (let i = 0; i < fields.length; i++) a[fields[i]] = arr[i]
    const src = sources[a.source]
    a.source = src?.id ?? 'unknown'
    a.synthetic = src?.synthetic ?? false
    return checkAircraft(a) ? null : a
  }
  return {
    decode,
    decodeAll(list) {
      const out = []
      let dropped = 0
      for (const arr of list) {
        const a = decode(arr)
        if (a) out.push(a)
        else dropped++
      }
      return { aircraft: out, dropped }
    },
  }
}
