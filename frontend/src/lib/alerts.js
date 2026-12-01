import { useCallback, useEffect, useRef, useState } from 'react'
import { getJson, sendJson } from './api.js'

export const POLL_MS = 20_000

const problem = (res) =>
  res.data?.detail ?? (res.status === 0 ? 'Network error. Please try again.' : `Something went wrong (${res.status}).`)

/**
 * The signed-in user's alert rules and fired alerts. Polls for new alerts every 20 s while signed in (cheap: the
 * server answers from memory when nothing new has fired). `onNew(events)` is called with alerts that arrive
 * after the first load, newest first, for toasts and desktop notifications.
 */
export function useAlerts(userId, onNew) {
  const [rules, setRules] = useState([])
  const [events, setEvents] = useState([])
  const [unread, setUnread] = useState(0)
  const lastIdRef = useRef(null)
  const onNewRef = useRef(onNew)
  onNewRef.current = onNew

  useEffect(() => {
    setRules([])
    setEvents([])
    setUnread(0)
    lastIdRef.current = null
    if (userId == null) return
    let cancelled = false

    const poll = async () => {
      const after = lastIdRef.current
      const res = await getJson(`/api/v1/me/alerts/events${after == null ? '' : `?after=${after}`}`)
      if (cancelled || !res.ok) return
      const fresh = res.data.events
      if (fresh.length) {
        lastIdRef.current = Math.max(after ?? 0, ...fresh.map((e) => e.id))
        setEvents((list) => [...fresh, ...list.filter((e) => !fresh.some((f) => f.id === e.id))].slice(0, 100))
        if (after != null) onNewRef.current?.(fresh)
      } else if (after == null) {
        lastIdRef.current = 0
      }
      if (res.data.unread != null) setUnread(res.data.unread)
    }

    getJson('/api/v1/me/alerts').then((res) => {
      if (!cancelled && res.ok) setRules(res.data)
    })
    poll()
    const t = setInterval(poll, POLL_MS)
    return () => {
      cancelled = true
      clearInterval(t)
    }
  }, [userId])

  const addRule = useCallback(async (rule) => {
    const res = await sendJson('POST', '/api/v1/me/alerts', rule)
    if (!res.ok) return problem(res)
    setRules((list) => [...list.filter((r) => r.id !== res.data.id), res.data])
    return null
  }, [])

  const deleteRule = useCallback(async (id) => {
    const res = await sendJson('DELETE', `/api/v1/me/alerts/${id}`)
    if (!res.ok && res.status !== 404) return problem(res)
    setRules((list) => list.filter((r) => r.id !== id))
    return null
  }, [])

  const markAllRead = useCallback(async () => {
    const upTo = lastIdRef.current
    if (!upTo) return
    const res = await sendJson('POST', '/api/v1/me/alerts/events/read', { upTo })
    if (!res.ok) return
    setUnread(0)
    setEvents((list) => list.map((e) => (e.id <= upTo ? { ...e, read: true } : e)))
  }, [])

  return { enabled: userId != null, rules, events, unread, addRule, deleteRule, markAllRead }
}

/** Shows a desktop notification while the tab is in the background, if the user allowed it. */
export function notifyDesktop(events) {
  if (typeof Notification === 'undefined' || Notification.permission !== 'granted' || !document.hidden) return
  for (const e of events.slice(0, 3)) {
    try {
      new Notification('AeroTrack alert', { body: e.message, tag: `aerotrack-${e.id}` })
    } catch {
      /* some browsers only allow notifications from a service worker */
    }
  }
}

export const KIND_LABEL = {
  takeoff: 'Takes off',
  landing: 'Lands',
  appears: 'Appears (tracked again)',
  near_airport: 'Comes near an airport',
}

export function describeRule(r) {
  if (r.kind === 'near_airport') return `Within ${r.radiusNm} nm of ${r.airportCode}`
  return KIND_LABEL[r.kind] ?? r.kind
}
