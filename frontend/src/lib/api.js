/**
 * Small fetch wrapper. Returns { ok, status, data, disabled } and never throws for HTTP errors.
 * `disabled` is true when the backend answers 503 because a database feature is switched off or unavailable,
 * so the UI can hide that feature instead of showing an error.
 */
/** The CSRF token the backend sets in the XSRF-TOKEN cookie (GET /api/v1/me issues it). */
function csrfToken() {
  const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/)
  return m ? decodeURIComponent(m[1]) : ''
}

/**
 * POST/PUT/DELETE with the CSRF header the backend requires. Same result shape as getJson (data may be null,
 * e.g. for 204 No Content).
 */
export async function sendJson(method, url, body) {
  try {
    const headers = { Accept: 'application/json', 'X-XSRF-TOKEN': csrfToken() }
    if (body !== undefined) headers['Content-Type'] = 'application/json'
    const res = await fetch(url, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
    const data = res.status === 204 ? null : await res.json().catch(() => null)
    return { ok: res.ok, status: res.status, data, disabled: res.status === 503 }
  } catch (e) {
    return { ok: false, status: 0, data: null, disabled: false, error: e.message }
  }
}

export async function getJson(url, { signal } = {}) {
  try {
    const res = await fetch(url, { signal, headers: { Accept: 'application/json' } })
    const data = await res.json().catch(() => null)
    return { ok: res.ok, status: res.status, data, disabled: res.status === 503 }
  } catch (e) {
    if (e.name === 'AbortError') throw e
    return { ok: false, status: 0, data: null, disabled: false, error: e.message }
  }
}
