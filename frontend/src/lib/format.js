const DASH = '—'

export const fmt = {
  altitude(a) {
    if (a.onGround) return 'Ground'
    return a.altitudeBaroFt == null ? DASH : `${a.altitudeBaroFt.toLocaleString('en-IN')} ft`
  },
  speed: (v) => (v == null ? DASH : `${Math.round(v)} kt`),
  track: (v) => (v == null ? DASH : `${Math.round(v)}°`),
  verticalRate(v) {
    if (v == null) return DASH
    if (v === 0) return 'Level'
    return `${v > 0 ? '+' : ''}${v.toLocaleString('en-IN')} ft/min`
  },
  text: (v) => (v == null || v === '' ? DASH : v),
  age(ms) {
    if (ms == null || !Number.isFinite(ms)) return DASH
    const s = Math.round(ms / 1000)
    if (s < 60) return `${s} s`
    return `${Math.floor(s / 60)} min ${s % 60} s`
  },
  coord: (v) => (v == null ? DASH : v.toFixed(4)),
}
