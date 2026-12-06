import { useCallback, useEffect, useRef, useState } from 'react'

/*
 * Small data hooks (no cache library):
 *   useQuery(key, fetcher)  → { data, error, loading, reload }
 *     options: enabled, keepPrevious, refetchInterval (ms: fetch again quietly while the tab is visible, and when it
 *     becomes visible again; no loading state, a failed refresh keeps the data shown)
 *   useMutation(fn)         → { run, pending, error }
 *   invalidate(name)        → refetches every mounted query whose key starts with `name`
 *   invalidateAll()         → refetches every mounted query
 *
 * A key is an array: ['maintenance', { status, page }]. The first item names the resource.
 * A mutation that fails with 409 STALE_DATA (someone else changed the record) reloads every mounted query,
 * so the screen shows the current data next to the error message.
 */

const listeners = new Set()

// The data each mounted query shows, by key. When the language changes the screens are rebuilt (i18n
// LanguageScope); the rebuilt queries start from this data instead of a loading state, then refresh.
const shown = new Map()
let reusing = false

/** Runs `render` (a synchronous rebuild of the screens) letting new queries start from the data shown now. */
export function reuseScreenData(render) {
  reusing = true
  try {
    render()
  } finally {
    reusing = false
  }
}

export function invalidate(...names) {
  for (const listener of listeners) listener(names)
}

export function invalidateAll() {
  for (const listener of listeners) listener(null)
}

export function useQuery(key, fetcher, { enabled = true, keepPrevious = true, refetchInterval = 0 } = {}) {
  const hash = JSON.stringify(key)
  const [state, setState] = useState(() => {
    const data = reusing && enabled ? shown.get(hash) : undefined
    return data === undefined ? { data: undefined, error: null, loading: enabled } : { data, error: null, loading: false }
  })
  const [version, setVersion] = useState(0)
  const fetcherRef = useRef(fetcher)
  fetcherRef.current = fetcher

  useEffect(() => {
    if (!enabled) {
      setState((s) => ({ ...s, loading: false }))
      return undefined
    }
    const controller = new AbortController()
    setState((s) => ({ data: keepPrevious ? s.data : undefined, error: null, loading: true }))
    Promise.resolve()
      .then(() => fetcherRef.current({ signal: controller.signal }))
      .then(
        (data) => !controller.signal.aborted && setState({ data, error: null, loading: false }),
        (error) => !controller.signal.aborted && error?.name !== 'AbortError' && setState((s) => ({ data: s.data, error, loading: false })),
      )
    return () => controller.abort()
  }, [hash, enabled, version, keepPrevious])

  // Live screens (a desk waiting for what students send from the app) refresh quietly on a timer.
  useEffect(() => {
    if (!enabled || !refetchInterval) return undefined
    let controller = null
    const tick = () => {
      if (document.visibilityState !== 'visible') return
      controller?.abort()
      const current = new AbortController()
      controller = current
      Promise.resolve()
        .then(() => fetcherRef.current({ signal: current.signal }))
        .then(
          (data) => !current.signal.aborted && setState((s) => (s.loading ? s : { data, error: null, loading: false })),
          () => {},
        )
    }
    const timer = setInterval(tick, refetchInterval)
    const onVisible = () => document.visibilityState === 'visible' && tick()
    document.addEventListener('visibilitychange', onVisible)
    return () => {
      clearInterval(timer)
      document.removeEventListener('visibilitychange', onVisible)
      controller?.abort()
    }
  }, [hash, enabled, refetchInterval])

  useEffect(() => {
    if (state.data === undefined) return undefined
    shown.set(hash, state.data)
    return () => shown.get(hash) === state.data && shown.delete(hash)
  }, [hash, state.data])

  useEffect(() => {
    const name = key[0]
    const listener = (names) => (names === null || names.includes(name)) && setVersion((v) => v + 1)
    listeners.add(listener)
    return () => listeners.delete(listener)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key[0]])

  const reload = useCallback(() => setVersion((v) => v + 1), [])
  // Right after a query is enabled (or its key changes) the effect has not run yet: report it as loading.
  const loading = state.loading || (enabled && state.data === undefined && !state.error)
  return { ...state, loading, reload }
}

export function useMutation(fn, options = {}) {
  const [state, setState] = useState({ pending: false, error: null })
  const ref = useRef({ fn, options })
  ref.current = { fn, options }

  // run() resolves with the result, or with undefined after onError handled the failure.
  const run = useCallback(async (...args) => {
    const { fn: call, options: { invalidates = [], onSuccess, onError } } = ref.current
    setState({ pending: true, error: null })
    try {
      const result = await call(...args)
      setState({ pending: false, error: null })
      // A change that touched data also changes the menu counts (QA B17): read the work summary again at once.
      if (invalidates.length) invalidate(...invalidates, 'work-summary')
      onSuccess?.(result, ...args)
      return result
    } catch (error) {
      setState({ pending: false, error })
      if (error?.code === 'STALE_DATA') invalidateAll()
      if (onError) {
        onError(error, ...args)
        return undefined
      }
      throw error
    }
  }, [])
  return { ...state, run }
}
