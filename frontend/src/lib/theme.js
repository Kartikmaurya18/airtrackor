import { useSyncExternalStore } from 'react'

/**
 * Light or dark. The choice is remembered in this browser; the first time it follows the system setting.
 * The page gets a "dark" class on <html> (panel colours are in index.css); the map switches to a dark base map.
 */
const KEY = 'aerotrack-theme'
const listeners = new Set()

function initial() {
  try {
    const saved = localStorage.getItem(KEY)
    if (saved === 'dark' || saved === 'light') return saved
  } catch {
    /* storage blocked: fall through to the system setting */
  }
  return globalThis.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
}

let current = initial()

export function applyTheme(theme) {
  if (typeof document === 'undefined') return
  document.documentElement.classList.toggle('dark', theme === 'dark')
  document.documentElement.style.colorScheme = theme
}

export function setTheme(theme) {
  current = theme === 'dark' ? 'dark' : 'light'
  try {
    localStorage.setItem(KEY, current)
  } catch {
    /* not remembered, still applied */
  }
  applyTheme(current)
  listeners.forEach((l) => l())
}

export function getTheme() {
  return current
}

/** [theme, toggle] */
export function useTheme() {
  const theme = useSyncExternalStore(
    (l) => {
      listeners.add(l)
      return () => listeners.delete(l)
    },
    () => current,
  )
  return [theme, () => setTheme(theme === 'dark' ? 'light' : 'dark')]
}

applyTheme(current)
