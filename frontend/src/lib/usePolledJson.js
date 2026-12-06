import { useEffect, useState } from 'react'
import { getJson } from './api.js'

/**
 * Fetches a JSON endpoint now and again every `everyMs` while the component is on screen.
 * `off` means the server answered 404 or 503: the feature is switched off (or needs a database) there.
 */
export function usePolledJson(url, everyMs) {
  const [state, setState] = useState({ data: null, error: null, off: false })
  useEffect(() => {
    let stop = false
    let timer
    const controller = new AbortController()
    const load = async () => {
      try {
        const res = await getJson(url, { signal: controller.signal })
        if (stop) return
        if (res.ok) setState({ data: res.data, error: null, off: false })
        else if (res.status === 404 || res.disabled) setState({ data: null, error: null, off: true })
        else setState((s) => ({ ...s, error: `The server answered ${res.status || 'nothing'}.` }))
      } catch {
        return
      }
      if (!stop) timer = setTimeout(load, everyMs)
    }
    load()
    return () => {
      stop = true
      clearTimeout(timer)
      controller.abort()
    }
  }, [url, everyMs])
  return state
}
