/**
 * Converts MapLibre bounds to a bbox the backend accepts: clamped to valid coordinates, no antimeridian
 * crossing, and no wider than maxSpanDeg (shrunk around the map centre when zoomed far out).
 */
export function toBbox(bounds, center, maxSpanDeg = 60) {
  let west = Math.max(-180, bounds.getWest())
  let east = Math.min(180, bounds.getEast())
  let south = Math.max(-90, bounds.getSouth())
  let north = Math.min(90, bounds.getNorth())

  if (east - west > maxSpanDeg) {
    const half = maxSpanDeg / 2
    west = Math.max(-180, center.lng - half)
    east = Math.min(180, center.lng + half)
  }
  if (north - south > maxSpanDeg) {
    const half = maxSpanDeg / 2
    south = Math.max(-90, center.lat - half)
    north = Math.min(90, center.lat + half)
  }
  const r = (v) => Math.round(v * 1e5) / 1e5
  return { north: r(north), south: r(south), east: r(east), west: r(west) }
}
