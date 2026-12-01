import { useCallback, useEffect, useMemo, useState } from 'react'
import { getJson, sendJson } from './api.js'
import { NO_FILTER, normalizeFilter } from '../live/filters.js'

const FILTER_KEY = 'aerotrack.filter'

/** The filter on the map right now. Kept in this browser (localStorage), signed in or not. */
export function useCurrentFilter() {
  const [filter, setFilterState] = useState(() => {
    try {
      return normalizeFilter(JSON.parse(localStorage.getItem(FILTER_KEY)))
    } catch {
      return NO_FILTER
    }
  })
  const setFilter = useCallback((f) => {
    const next = normalizeFilter(f)
    setFilterState(next)
    try {
      localStorage.setItem(FILTER_KEY, JSON.stringify(next))
    } catch {
      /* storage full or blocked: the filter still works for this visit */
    }
  }, [])
  return [filter, setFilter]
}

const problem = (res) =>
  res.data?.detail ?? (res.status === 0 ? 'Network error. Please try again.' : `Something went wrong (${res.status}).`)

/**
 * The signed-in user's saved filters and watchlist (stored with the account). Empty and inactive when nobody is
 * signed in. Every action returns null on success or an error message for the user.
 */
export function useSaved(userId) {
  const [filters, setFilters] = useState([])
  const [watchlist, setWatchlist] = useState([])

  useEffect(() => {
    setFilters([])
    setWatchlist([])
    if (userId == null) return
    let cancelled = false
    Promise.all([getJson('/api/v1/me/filters'), getJson('/api/v1/me/watchlist')]).then(([f, w]) => {
      if (cancelled) return
      if (f.ok) setFilters(f.data)
      if (w.ok) setWatchlist(w.data)
    })
    return () => {
      cancelled = true
    }
  }, [userId])

  const saveFilter = useCallback(async (name, filter) => {
    const res = await sendJson('POST', '/api/v1/me/filters', { ...normalizeFilter(filter), name })
    if (!res.ok) return problem(res)
    setFilters((list) => [...list.filter((f) => f.id !== res.data.id), res.data].sort((a, b) => a.name.localeCompare(b.name)))
    return null
  }, [])

  const deleteFilter = useCallback(async (id) => {
    const res = await sendJson('DELETE', `/api/v1/me/filters/${id}`)
    if (!res.ok && res.status !== 404) return problem(res)
    setFilters((list) => list.filter((f) => f.id !== id))
    return null
  }, [])

  const addWatch = useCallback(async (kind, ref, label) => {
    const res = await sendJson('POST', '/api/v1/me/watchlist', { kind, ref, label })
    if (!res.ok) return problem(res)
    setWatchlist((list) => [...list.filter((w) => w.id !== res.data.id), res.data])
    return null
  }, [])

  const removeWatch = useCallback(async (id) => {
    const res = await sendJson('DELETE', `/api/v1/me/watchlist/${id}`)
    if (!res.ok && res.status !== 404) return problem(res)
    setWatchlist((list) => list.filter((w) => w.id !== id))
    return null
  }, [])

  const watchedAircraft = useMemo(
    () => new Set(watchlist.filter((w) => w.kind === 'aircraft').map((w) => w.ref)),
    [watchlist],
  )
  const findWatch = useCallback(
    (kind, ref) => watchlist.find((w) => w.kind === kind && w.ref === (kind === 'aircraft' ? ref?.toLowerCase() : ref?.toUpperCase())),
    [watchlist],
  )

  return { enabled: userId != null, filters, watchlist, watchedAircraft, saveFilter, deleteFilter, addWatch, removeWatch, findWatch }
}
