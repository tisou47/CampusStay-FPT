import { createContext, useContext, useEffect, useState } from 'react'
import { Link, useLocation } from 'react-router'
import { ArrowLeft, Bell, Calendar } from 'lucide-react'
import { isNavActive, studentTabs } from '@/app/navigation'
import { useSession } from '@/app/session'
import { cx } from '@/lib/cx'
import { t, tx } from '@/i18n'
import { AccountMenu } from './AccountMenu'
import { useNotifications } from './Notifications'
import DemoClockChip from './DemoClockChip'

// Student shell below lg (1024 px, phones and tablets in portrait): Figma 09 Android – Student › App Bar
// (64 dp) and Bottom Nav (80 dp). The desktop top bar and two-column pages need at least 1024 px.
// Each page names itself with useMobileBar; a page with `back` is a detail page and hides the Bottom Nav.

const MobileBarContext = createContext({ bar: null, setBar: () => {} })

export function MobileBarProvider({ children }) {
  const [bar, setBar] = useState(null)
  return <MobileBarContext.Provider value={{ bar, setBar }}>{children}</MobileBarContext.Provider>
}

/** Title and optional back target shown in the App Bar while the calling page is mounted. */
export function useMobileBar(title, back) {
  const { setBar } = useContext(MobileBarContext)
  useEffect(() => {
    setBar({ title, back })
    return () => setBar(null)
  }, [setBar, title, back])
}

export function MobileAppBar() {
  const { bar } = useContext(MobileBarContext)
  const { user, term } = useSession()
  const { unread } = useNotifications()
  return (
    <header data-band className="z-30 flex h-16 shrink-0 items-center gap-2 border-b border-band-line bg-band px-4 lg:hidden">
      {bar?.back && (
        <Link to={bar.back} aria-label={t('Back')} className="-ml-2.5 flex size-11 shrink-0 items-center justify-center rounded-md text-band-fg hover:bg-band-hover">
          <ArrowLeft size={24} aria-hidden="true" />
        </Link>
      )}
      <p className="min-w-0 flex-1 truncate text-h2 font-bold tracking-tight text-band-fg">{tx(bar?.title) ?? 'CampusStay'}</p>
      <DemoClockChip compact />
      <Link
        to="/student/notifications"
        aria-label={unread ? t('Notifications, {n} unread', { n: unread }) : t('Notifications')}
        className="relative flex size-11 shrink-0 items-center justify-center text-band-fg"
      >
        <Bell size={24} aria-hidden="true" />
        {unread > 0 && <span aria-hidden="true" className="absolute top-2.5 left-6 size-2.5 rounded-full border-[1.5px] border-surface bg-error" />}
      </Link>
      <AccountMenu
        className="-mr-1.5"
        profileTo="/student/profile"
        subtitle={user?.studentCode ?? user?.email}
        note={term && (
          <span className="flex items-center gap-1.5">
            <Calendar size={14} aria-hidden="true" />
            {term.name}
          </span>
        )}
      />
    </header>
  )
}

export function MobileBottomNav() {
  const { pathname } = useLocation()
  const { bar } = useContext(MobileBarContext)
  if (bar?.back) return null
  return (
    <nav aria-label={t('Main')} className="flex h-20 shrink-0 border-t border-line bg-surface lg:hidden">
      {studentTabs.map((tab) => {
        const active = isNavActive(tab, pathname)
        const Glyph = tab.icon
        return (
          <Link
            key={tab.to}
            to={tab.to}
            aria-current={active ? 'page' : undefined}
            className="flex min-w-0 flex-1 flex-col items-center justify-center gap-1"
          >
            <span className={cx('flex h-8 w-16 items-center justify-center rounded-full', active && 'bg-primary-subtle')}>
              <Glyph size={24} aria-hidden="true" className={active ? 'text-fg-brand' : 'text-fg-secondary'} />
            </span>
            <span className={cx('text-sm whitespace-nowrap', active ? 'font-semibold text-fg-brand' : 'text-fg-secondary')}>{t(tab.label)}</span>
          </Link>
        )
      })}
    </nav>
  )
}
