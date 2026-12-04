/**
 * Shareable links: `?aircraft=<icao24>` or `?airport=<code>` opens the map on that aircraft or airport. Anything
 * that does not look like one is ignored.
 */
const ICAO24 = /^~?[0-9a-f]{6}$/i
const AIRPORT = /^[A-Z0-9-]{2,16}$/i

export function readShare(search) {
  const p = new URLSearchParams(search)
  const aircraft = p.get('aircraft')
  const airport = p.get('airport')
  if (aircraft && ICAO24.test(aircraft)) return { aircraft: aircraft.toLowerCase(), airport: null }
  if (airport && AIRPORT.test(airport)) return { aircraft: null, airport: airport.toUpperCase() }
  return { aircraft: null, airport: null }
}

/** `href` with the selection in its query; other parameters (bench, transport) are kept, the #fragment is not. */
export function shareUrl(href, { aircraft = null, airport = null } = {}) {
  const url = new URL(href)
  url.searchParams.delete('aircraft')
  url.searchParams.delete('airport')
  if (aircraft) url.searchParams.set('aircraft', aircraft)
  else if (airport) url.searchParams.set('airport', airport)
  url.hash = ''
  return url.toString()
}
