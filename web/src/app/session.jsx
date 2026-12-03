import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import { Navigate, Outlet, useLocation } from 'react-router'
import { api } from '@/api/endpoints'
import { readSession, sessionOf, writeSession } from '@/api/client'
import { useQuery } from '@/api/hooks'
import { useI18n } from '@/i18n'
import { clearAssistantHistory } from '@/lib/assistantHistory'

/*
 * Signed-in user and the working context every screen shares:
 *  - session: { session, user } with the HttpOnly cookie, or { token, user } where the browser refused it (ADR-32); user: { id, name, email, role, studentCode?, title?, blocks?, locale, passwordSet, verification? } }
 *  - account setup (ADR-26): an account from Google sign-up sets a password first, and a student the student list
 *    does not know sends the sign-up form; until then every portal page leads to that step
 *  - language: the account's language takes over at sign-in; setLanguage changes the screen and saves it
 *    on the account (ADR-25)
 *  - term: the Term picked in the top bar (back office) or the current Term (student)
 *  - block: the Block scope picked in the top bar (Staff and Manager)
 */

const SessionContext = createContext(null)
const TERM_KEY = 'campusstay-term'

// Development only: VITE_SKIP_AUTH=true lets every portal open without signing in.
const skipAuth = import.meta.env.DEV && import.meta.env.VITE_SKIP_AUTH === 'true'

export const homeFor = { student: '/student', staff: '/staff', manager: '/manager', admin: '/admin' }

export function SessionProvider({ children }) {
  const { setLang } = useI18n()
  const [session, setSession] = useState(readSession)
  const [termId, setTermIdState] = useState(() => localStorage.getItem(TERM_KEY))
  const [block, setBlock] = useState(null)

  useEffect(() => {
    const sync = () => setSession(readSession())
    window.addEventListener('campusstay:session', sync)
    window.addEventListener('storage', sync)
    return () => {
      window.removeEventListener('campusstay:session', sync)
      window.removeEventListener('storage', sync)
    }
  }, [])

  const terms = useQuery(['terms'], ({ signal }) => api.terms.list({ signal }), { enabled: Boolean(session) || skipAuth })
  const termList = terms.data?.items ?? []
  const term = termList.find((t) => t.id === termId) ?? termList.find((t) => t.current) ?? termList[0] ?? null

  const setTermId = useCallback((id) => {
    setTermIdState(id)
    try {
      localStorage.setItem(TERM_KEY, id)
    } catch {
      // ignore
    }
  }, [])

  /** A new sign-in starts on the current Term (backend answer Q10); the picker still keeps a choice within it. */
  const resetTerm = useCallback(() => {
    setTermIdState(null)
    try {
      localStorage.removeItem(TERM_KEY)
    } catch {
      // ignore
    }
  }, [])

  const signIn = useCallback(async (email, password, remember) => {
    const result = await api.auth.signIn({ email, password, remember })
    resetTerm()
    writeSession(await sessionOf(result), Boolean(remember))
    setLang(result.user.locale)
    return result.user
  }, [setLang, resetTerm])

  /** `redirectUri` only after Google's redirect flow (the popup was blocked): the page it returned to. */
  const signInWithGoogle = useCallback(async (code, remember, redirectUri) => {
    const result = await api.auth.google({ code, remember, redirectUri })
    resetTerm()
    writeSession(await sessionOf(result), Boolean(remember))
    setLang(result.user.locale)
    return result.user
  }, [setLang, resetTerm])

  /** Reads the signed-in user again (after setting the first password or sending the sign-up form). */
  const refreshUser = useCallback(async () => {
    const current = readSession()
    if (!current) return null
    const fresh = await api.auth.me()
    writeSession({ ...current, user: fresh })
    return fresh
  }, [])

  useEffect(() => {
    const reload = () => refreshUser().catch(() => {})
    window.addEventListener('campusstay:setup-required', reload)
    return () => window.removeEventListener('campusstay:setup-required', reload)
  }, [refreshUser])

  /** Changes the screen's language and, when signed in, the account's (notifications, push and emails). */
  const setLanguage = useCallback(
    (lang) => {
      setLang(lang)
      const current = readSession()
      if (!current?.user) return
      writeSession({ ...current, user: { ...current.user, locale: lang } })
      api.auth.setLocale({ locale: lang }).catch(() => {
        // The screen already changed; the account keeps its language until the next change.
      })
    },
    [setLang],
  )

  const signOut = useCallback(async () => {
    try {
      await api.auth.signOut()
    } catch {
      // Signing out locally is enough when the server cannot be reached.
    }
    // The assistant's conversation holds the student's data: the next person on this computer must not see it.
    clearAssistantHistory()
    writeSession(null)
  }, [])

  const user = session?.user ?? null
  const blocks = user?.blocks ?? []
  const value = useMemo(
    () => ({
      user,
      signedIn: Boolean(user),
      signIn,
      signInWithGoogle,
      refreshUser,
      signOut,
      setLanguage,
      terms: termList,
      termsState: terms,
      term,
      setTermId,
      blocks,
      block: block ?? (blocks.length === 1 ? blocks[0] : null),
      setBlock,
    }),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [user, signIn, signInWithGoogle, refreshUser, signOut, setLanguage, terms.data, terms.error, terms.loading, term, setTermId, block, blocks.join()],
  )
  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>
}

export function useSession() {
  const ctx = useContext(SessionContext)
  if (!ctx) throw new Error('useSession must be used inside <SessionProvider>')
  return ctx
}

/** Where a signed-in user must go before anything else: set a password, then (students) send the sign-up form. */
export function setupPath(user) {
  if (user?.passwordSet === false) return '/account/password'
  if (user?.role === 'student' && user.verification === 'Profile needed') return '/student/verification'
  return null
}

/** Where the user lands after signing in: the setup step, or the user's portal. */
export function landingFor(user) {
  return setupPath(user) ?? homeFor[user?.role] ?? '/signin'
}

/**
 * Route guard: the signed-in user must have this role, otherwise go to Sign In (or the user's own portal). An
 * account that has not finished its setup goes to that step (the API answers nothing else meanwhile).
 */
export function RequireRole({ role }) {
  const { user } = useSession()
  const location = useLocation()
  if (skipAuth) return <Outlet />
  if (!user) return <Navigate to="/signin" replace state={{ from: location.pathname }} />
  if (user.role !== role) return <Navigate to={homeFor[user.role] ?? '/signin'} replace />
  const setup = setupPath(user)
  if (setup && setup !== location.pathname) return <Navigate to={setup} replace />
  return <Outlet />
}

/** Query parameters every term- and block-scoped list sends. */
export function useScopeQuery() {
  const { term, block } = useSession()
  return { termId: term?.id, block: block ?? undefined }
}
