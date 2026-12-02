import { useCallback, useEffect, useRef, useState } from 'react'
import { getJson, sendJson } from '../lib/api.js'

/** Loads who is signed in (GET /api/v1/me). `me` is null while loading. */
export function useAccount() {
  const [me, setMe] = useState(null)
  const refresh = useCallback(async () => {
    const res = await getJson('/api/v1/me')
    setMe(res.ok ? res.data : { accountsAvailable: false, signIn: [], user: null })
  }, [])
  useEffect(() => {
    refresh()
  }, [refresh])
  return { me, refresh }
}

function initials(name) {
  const parts = (name ?? '?').trim().split(/\s+/)
  return ((parts[0]?.[0] ?? '?') + (parts.length > 1 ? parts.at(-1)[0] : '')).toUpperCase()
}

/**
 * Sign in / account menu. Shows nothing when the server has no accounts (no database). Accounts are optional:
 * the map works the same without one.
 */
export default function AccountMenu({ account }) {
  const { me, refresh } = account
  const [open, setOpen] = useState(false)
  const [confirmDelete, setConfirmDelete] = useState(false)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState(null)
  const ref = useRef(null)

  useEffect(() => {
    const onDoc = (e) => {
      if (ref.current && !ref.current.contains(e.target)) {
        setOpen(false)
        setConfirmDelete(false)
      }
    }
    document.addEventListener('mousedown', onDoc)
    return () => document.removeEventListener('mousedown', onDoc)
  }, [])

  if (!me?.accountsAvailable) return null

  async function act(fn, done) {
    setBusy(true)
    setMessage(null)
    const res = await fn()
    setBusy(false)
    if (!res.ok) {
      setMessage(`Something went wrong (${res.status || 'network error'}). Please try again.`)
      return
    }
    setOpen(false)
    setConfirmDelete(false)
    if (done) setMessage(done)
    refresh()
  }

  if (!me.user) {
    return (
      <div className="flex flex-col gap-1" ref={ref}>
        {me.signIn.map((o) =>
          o.id === 'dev' ? (
            <button
              key={o.id}
              type="button"
              disabled={busy}
              onClick={() => act(() => sendJson('POST', o.url, { name: 'Test user', email: 'test.user@example.test' }))}
              className="rounded bg-white/10 px-2 py-0.5 text-left text-[11px] hover:bg-white/20"
            >
              {o.label}
            </button>
          ) : (
            <a key={o.id} href={o.url} className="rounded bg-white px-2 py-0.5 text-[11px] font-medium text-gray-900 hover:bg-gray-100">
              {o.label}
            </a>
          ),
        )}
        {message && <p className="max-w-48 text-[11px] text-amber-300">{message}</p>}
      </div>
    )
  }

  const u = me.user
  return (
    <div className="relative" ref={ref}>
      <button
        type="button"
        onClick={() => setOpen((v) => !v)}
        className="flex items-center gap-1.5 rounded bg-white/10 px-1.5 py-0.5 text-[11px] hover:bg-white/20"
        aria-haspopup="menu"
        aria-expanded={open}
        aria-label="Account menu"
      >
        <span className="flex h-5 w-5 items-center justify-center rounded-full bg-sky-600 text-[10px] font-semibold">
          {initials(u.name)}
        </span>
        <span className="max-w-28 truncate">{u.name ?? 'Account'}</span>
      </button>
      {open && (
        <div role="menu" className="absolute top-8 left-0 z-40 w-64 rounded-lg bg-white p-3 text-xs text-gray-700 shadow-xl ring-1 ring-black/10">
          <p className="font-semibold text-gray-900">{u.name}</p>
          {u.email && <p className="truncate text-gray-500">{u.email}</p>}
          <p className="mt-1 text-[11px] text-gray-400">
            Signed in with {u.provider === 'google' ? 'Google' : u.provider} · member since{' '}
            {new Date(u.memberSince).toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric' })}
          </p>
          <div className="mt-3 flex flex-col gap-1.5">
            <button
              type="button"
              role="menuitem"
              disabled={busy}
              onClick={() => act(() => sendJson('POST', '/api/v1/auth/logout'))}
              className="rounded bg-gray-900 px-2 py-1 text-white hover:bg-gray-700"
            >
              Sign out
            </button>
            {!confirmDelete ? (
              <button type="button" role="menuitem" onClick={() => setConfirmDelete(true)} className="rounded px-2 py-1 text-red-700 hover:bg-red-50">
                Delete my account…
              </button>
            ) : (
              <div className="rounded bg-red-50 p-2">
                <p className="text-red-900">
                  This permanently deletes your account and everything saved with it, and signs you out on every
                  device.
                </p>
                <div className="mt-2 flex gap-2">
                  <button
                    type="button"
                    disabled={busy}
                    onClick={() => act(() => sendJson('DELETE', '/api/v1/me'), 'Your account has been deleted.')}
                    className="rounded bg-red-700 px-2 py-1 text-white hover:bg-red-600"
                  >
                    Delete permanently
                  </button>
                  <button type="button" onClick={() => setConfirmDelete(false)} className="rounded px-2 py-1 hover:bg-gray-100">
                    Cancel
                  </button>
                </div>
              </div>
            )}
          </div>
          {message && <p className="mt-2 text-red-700">{message}</p>}
        </div>
      )}
      {!open && message && <p className="mt-1 max-w-48 text-[11px] text-amber-300">{message}</p>}
    </div>
  )
}
