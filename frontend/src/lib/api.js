/**
 * Small fetch wrapper. Returns { ok, status, data, disabled } and never throws for HTTP errors.
 * `disabled` is true when the backend answers 503 because a database feature is switched off or unavailable,
 * so the UI can hide that feature instead of showing an error.
 */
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
