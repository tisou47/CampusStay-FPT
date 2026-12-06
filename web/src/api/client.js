/*
 * HTTP client for the CampusStay API.
 *
 * Base URL: VITE_API_BASE_URL (default "/api"; in development Vite proxies /api to VITE_API_PROXY_TARGET).
 * Auth: an HttpOnly cookie scripts cannot read, named by "X-Session-Cookie: <session id>" (ADR-32), so each tab keeps
 *   its own account; a browser that refuses the cookie falls back to "Authorization: Bearer <token>". A 401 clears
 *   the session.
 * Errors: every non-2xx response, network failure or non-JSON body throws an ApiError.
 *   400 VALIDATION_FAILED carries details.fields = { fieldName: message }: forms show error.fields under their
 *   inputs, and error.message also lists them, so screens that only show the message still say what to fix.
 * Language: every request sends Accept-Language with the language in use (ADR-25), so the API answers its
 *   messages in Vietnamese or English; the client's own messages go through t().
 */

import { sessionStore } from '@/lib/sessionStore'
import { getLang, t } from '@/i18n'
import { parseSse } from '@/lib/sse'
import { setDemoOffset } from '@/lib/demoTime'

const BASE_URL = (import.meta.env.VITE_API_BASE_URL ?? '/api').replace(/\/$/, '')
const SESSION_KEY = 'campusstay-session'

export class ApiError extends Error {
  constructor(message, { status = 0, code, details, summary } = {}) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.details = details
    /** Per-field messages of a validation error: { fieldName: message }. */
    this.fields = details?.fields ?? {}
    /** The server's message without the field messages (for forms that show those under the inputs). */
    this.summary = summary ?? message
  }
}

const store = sessionStore(globalThis.localStorage, globalThis.sessionStorage, SESSION_KEY)

export function readSession() {
  return store.read()
}

/** How a request says who is signed in: fetch options to spread, `headers` apart. */
function authOf(session = readSession()) {
  if (session?.session) return { credentials: 'include', headers: { 'X-Session-Cookie': session.session } }
  return { headers: session?.token ? { Authorization: `Bearer ${session.token}` } : {} }
}

/** What to keep of a sign-in answer: its session id once the cookie is proven to work, else its token. */
export async function sessionOf({ token, session, user }) {
  try {
    const auth = authOf({ session })
    if (session && (await fetch(buildUrl('/auth/me'), auth)).ok) return { session, user }
  } catch {
    /* the cookie did not work: keep the token */
  }
  return { token, user }
}

/** @param remember true/false at sign-in ("Remember me"); left out, the session stays in the store it is in */
export function writeSession(session, remember) {
  if (!session) {
    try {
      sessionStorage.removeItem(SHIFT_ACK_KEY)
    } catch {
      /* ignore */
    }
  }
  store.write(session, remember)
  window.dispatchEvent(new Event('campusstay:session'))
}

function buildUrl(path, query) {
  const url = new URL(`${BASE_URL}${path}`, window.location.origin)
  for (const [key, value] of Object.entries(query ?? {})) {
    if (value == null || value === '') continue
    if (Array.isArray(value)) value.forEach((v) => url.searchParams.append(key, v))
    else url.searchParams.set(key, value)
  }
  return url
}

/*
 * A Staff member's change outside their shift or their work answers 428 SHIFT_CONFIRM_REQUIRED: the back office
 * registers a confirmer (a dialog) that resolves true to send the change again with X-Shift-Acknowledged.
 */
let shiftConfirmer = null
// Changes refused at the same moment share one question, so a second one never replaces the first dialog.
let pendingConfirm = null
// Once confirmed, the question is not asked again in the same sign-in: later changes carry X-Shift-Acknowledged at
// once. The API still records each one as made outside the shift for the Managers. Kept per session, so a
// new sign-in (or another account) asks again.
const SHIFT_ACK_KEY = 'campusstay.shiftAck'
const ackKey = (session) => session?.session ?? session?.token?.slice(-24)
function shiftAcknowledged(session) {
  try {
    const key = ackKey(session)
    return !!key && sessionStorage.getItem(SHIFT_ACK_KEY) === key
  } catch {
    return false
  }
}
function rememberShiftAck(session) {
  try {
    const key = ackKey(session)
    if (key) sessionStorage.setItem(SHIFT_ACK_KEY, key)
  } catch {
    /* storage blocked: the dialog simply comes back next time */
  }
}

export function setShiftConfirmer(fn) {
  shiftConfirmer = fn
}

function confirmShift(details) {
  if (!pendingConfirm) {
    pendingConfirm = Promise.resolve(shiftConfirmer(details)).finally(() => {
      pendingConfirm = null
    })
  }
  return pendingConfirm
}

// Every API answer says how far the demo clock runs ahead (no header: real time), so the app's dates follow it.
async function apiFetch(url, init) {
  const res = await fetch(url, init)
  const offset = res.headers.get('X-Demo-Offset')
  setDemoOffset(Number(offset ?? 0), { demoServer: offset != null })
  return res
}

export async function request(path, { method = 'GET', query, body, signal, headers, newSession } = {}) {
  const session = readSession()
  // A sign-in asks for a cookie of its own (ADR-32).
  const auth = newSession ? { credentials: 'include', headers: { 'X-Session-Cookie': 'new' } } : authOf(session)
  const isForm = typeof FormData !== 'undefined' && body instanceof FormData
  let res
  try {
    res = await apiFetch(buildUrl(path, query), {
      ...auth,
      method,
      signal,
      headers: {
        Accept: 'application/json',
        'Accept-Language': getLang(),
        ...(body != null && !isForm && { 'Content-Type': 'application/json' }),
        ...auth.headers,
        ...(method !== 'GET' && shiftAcknowledged(session) && { 'X-Shift-Acknowledged': 'true' }),
        ...headers,
      },
      body: body == null ? undefined : isForm ? body : JSON.stringify(body),
    })
  } catch (err) {
    if (err.name === 'AbortError') throw err
    throw new ApiError(t('Cannot reach the CampusStay server. Check your connection and try again.'))
  }

  if (res.status === 401) writeSession(null)
  if (res.status === 204) return null

  const type = res.headers.get('content-type') ?? ''
  const data = type.includes('application/json') ? await res.json().catch(() => null) : null
  // The account must set its password or send the sign-up form first (ADR-26): the session reloads the user, so
  // the route guard opens that step.
  if (res.status === 403 && (data?.code === 'PASSWORD_REQUIRED' || data?.code === 'PROFILE_REQUIRED')) {
    window.dispatchEvent(new Event('campusstay:setup-required'))
  }
  if (res.status === 428 && data?.code === 'SHIFT_CONFIRM_REQUIRED' && shiftConfirmer && !headers?.['X-Shift-Acknowledged']) {
    if (await confirmShift({ message: data.message, ...data.details })) {
      rememberShiftAck(session)
      return request(path, { method, query, body, signal, headers: { ...headers, 'X-Shift-Acknowledged': 'true' } })
    }
    throw new ApiError(t('Cancelled: nothing was changed.'), { status: 428, code: 'SHIFT_CANCELLED' })
  }
  if (!res.ok) {
    const message = data?.message ?? (res.status >= 500 ? t('The server could not complete the request. Try again later.') : t('Request failed ({status}).', { status: res.status }))
    const fieldText = Object.values(data?.details?.fields ?? {}).filter(Boolean).join(' ')
    throw new ApiError(fieldText ? `${message} ${fieldText}` : message, { status: res.status, code: data?.code, details: data?.details, summary: message })
  }
  if (data == null && type && !type.includes('application/json')) {
    throw new ApiError(t('The server returned an unexpected response.'), { status: res.status })
  }
  return data
}

/** Downloads a file response (CSV/XLSX exports) and saves it with the server's file name. */
/** Calls an export endpoint without saving its file: the server still records the export in the Audit Log. */
export async function recordExport(path, { query } = {}) {
  const auth = authOf()
  let res
  try {
    res = await apiFetch(buildUrl(path, query), { ...auth, headers: { 'Accept-Language': getLang(), ...auth.headers } })
  } catch {
    throw new ApiError(t('Cannot reach the CampusStay server. Check your connection and try again.'))
  }
  if (!res.ok) throw new ApiError(t('Export failed ({status}).', { status: res.status }), { status: res.status })
  await res.blob()
}

export async function download(path, { query, fallbackName = 'export.csv' } = {}) {
  const auth = authOf()
  let res
  try {
    res = await apiFetch(buildUrl(path, query), { ...auth, headers: { 'Accept-Language': getLang(), ...auth.headers } })
  } catch {
    throw new ApiError(t('Cannot reach the CampusStay server. Check your connection and try again.'))
  }
  // An expired session signs out here too, as request() does (WEB-STU-14, WEB-ADM-15).
  if (res.status === 401) writeSession(null)
  if (!res.ok) throw new ApiError(t('Export failed ({status}).', { status: res.status }), { status: res.status })
  const name = /filename="?([^";]+)"?/.exec(res.headers.get('content-disposition') ?? '')?.[1] ?? fallbackName
  const url = URL.createObjectURL(await res.blob())
  const link = document.createElement('a')
  link.href = url
  link.download = name
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

/**
 * POSTs and reads a Server-Sent Events answer (D6): `onEvent(name, data)` gets each event with its JSON data.
 * Errors before the stream starts come back as JSON and throw an ApiError, as request() does.
 */
export async function stream(path, body, { signal, onEvent } = {}) {
  const auth = authOf()
  let res
  try {
    res = await apiFetch(buildUrl(path), {
      ...auth,
      method: 'POST',
      signal,
      headers: {
        Accept: 'text/event-stream, application/json',
        'Accept-Language': getLang(),
        'Content-Type': 'application/json',
        ...auth.headers,
      },
      body: JSON.stringify(body),
    })
  } catch (err) {
    if (err.name === 'AbortError') throw err
    throw new ApiError(t('Cannot reach the CampusStay server. Check your connection and try again.'))
  }
  if (res.status === 401) writeSession(null)
  const type = res.headers.get('content-type') ?? ''
  if (!type.includes('text/event-stream')) {
    const data = type.includes('application/json') ? await res.json().catch(() => null) : null
    if (!res.ok) {
      throw new ApiError(data?.message ?? t('Request failed ({status}).', { status: res.status }), { status: res.status, code: data?.code, details: data?.details })
    }
    return data
  }
  const reader = res.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  for (;;) {
    let chunk
    try {
      chunk = await reader.read()
    } catch (err) {
      // The connection dropped mid-stream: the browser's own words ("NetworkError when attempting…") mean nothing here.
      if (err.name === 'AbortError') throw err
      throw new ApiError(t('The answer was cut off. Ask again in a moment.'))
    }
    const { value, done } = chunk
    buffer += decoder.decode(value ?? new Uint8Array(), { stream: !done })
    const { events, rest } = parseSse(done ? `${buffer}\n\n` : buffer)
    buffer = rest
    for (const e of events) {
      let data = null
      try {
        data = e.data ? JSON.parse(e.data) : {}
      } catch {
        data = { text: e.data }
      }
      onEvent?.(e.event, data)
    }
    if (done) return null
  }
}

export const http = {
  get: (path, query, opts) => request(path, { ...opts, query }),
  post: (path, body, opts) => request(path, { ...opts, method: 'POST', body }),
  put: (path, body, opts) => request(path, { ...opts, method: 'PUT', body }),
  patch: (path, body, opts) => request(path, { ...opts, method: 'PATCH', body }),
  delete: (path, opts) => request(path, { ...opts, method: 'DELETE' }),
}
