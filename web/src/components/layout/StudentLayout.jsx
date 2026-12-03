import { Link, Outlet, useLocation } from 'react-router'
import { Calendar, ShieldAlert } from 'lucide-react'
import { isNavActive, studentNav } from '@/app/navigation'
import { useSession } from '@/app/session'
import { t } from '@/i18n'
import { cx } from '@/lib/cx'
import { AssistantChat } from './AssistantChat'
import { AccountMenu } from './AccountMenu'
import { Logo } from './Logo'
import { MobileAppBar, MobileBarProvider, MobileBottomNav } from './MobileBar'
import { NotificationsButton } from './Notifications'
import DemoClockChip from './DemoClockChip'

/**
 * Content column used by every student page: 1200 px at 1440 (120 px side padding). Below 1024 px
 * (phone shell) 16 px sides, and on a portrait tablet the single column stays at most 680 px wide.
 */
export function StudentContainer({ className, children }) {
  return <div className={cx('mx-auto w-full max-w-170 px-4 lg:max-w-[1248px] lg:px-6', className)}>{children}</div>
}

// Figma: 02 Components › Shell/Student Top Bar.
function StudentTopBar() {
  const { pathname } = useLocation()
  const { user, term } = useSession()
  return (
    <header data-band className="z-30 hidden shrink-0 border-b border-band-line bg-band lg:block">
      {/* Full-width top bar: flex layout prevents 1fr column inflation so the student name never overflows the right edge. */}
      <div className="flex h-16 w-full items-center justify-between gap-4 px-4 lg:px-6">
        <Link to="/student" aria-label={t('Home')} className="shrink-0">
          <Logo tone="band" subtitle={null} />
        </Link>
        <nav aria-label={t('Main')} className="flex min-w-0 flex-1 items-center justify-center gap-0.5 xl:gap-1">
          {studentNav.map((item) => {
            const active = isNavActive(item, pathname)
            return (
              <Link
                key={item.to}
                to={item.to}
                aria-current={active ? 'page' : undefined}
                className={cx(
                  'flex h-9 items-center rounded-md px-2.5 text-sm font-semibold whitespace-nowrap transition-colors xl:px-3 xl:text-base',
                  active ? 'bg-surface text-fg-brand shadow-card' : 'text-band-fg hover:bg-band-hover',
                )}
              >
                {t(item.label)}
              </Link>
            )
          })}
        </nav>
        <div className="flex shrink-0 items-center gap-2.5 xl:gap-3.5">
          <span className="hidden 2xl:block"><DemoClockChip /></span>
          <span className="2xl:hidden"><DemoClockChip compact /></span>
          <NotificationsButton onBand />
          {/* The Term, the language and the name are in the account menu (user decision 01/12/2026). */}
          <AccountMenu
            profileTo="/student/profile"
            subtitle={user?.studentCode ?? user?.email}
            note={term && (
              <span className="flex items-center gap-1.5">
                <Calendar size={14} aria-hidden="true" />
                {term.name}
              </span>
            )}
          />
        </div>
      </div>
    </header>
  )
}

/** While a Manager has not verified the account the student can look around but not apply (ADR-26). */
function VerificationBanner() {
  const { user } = useSession()
  const { pathname } = useLocation()
  if (user?.verification !== 'Pending verification' || pathname === '/student/verification') return null
  return (
    <div className="shrink-0 border-b border-orange-200 bg-warning-bg">
      <StudentContainer className="flex items-center gap-2 py-2 text-sm text-warning-fg">
        <ShieldAlert size={16} aria-hidden="true" className="shrink-0" />
        <span className="min-w-0 flex-1">{t('Your account is waiting for a manager to verify it. You can look around; you can apply once it is verified.')}</span>
        <Link to="/student/verification" className="shrink-0 font-semibold underline">
          {t('See my details')}
        </Link>
      </StudentContainer>
    </div>
  )
}

// One-screen shell: the window never scrolls; each page fills the area under the top bar.
// On a phone the App Bar and Bottom Nav stay in place and the page scrolls between them.
export function StudentLayout() {
  const { user } = useSession()
  return (
    <MobileBarProvider>
      <div className="fixed inset-0 flex flex-col overflow-hidden bg-canvas">
        <StudentTopBar />
        <MobileAppBar />
        <VerificationBanner />
        {/* pb: the last card and button scroll clear of the assistant's floating button */}
        <main className={cx('flex min-h-0 flex-1 flex-col overflow-y-auto', user && 'max-lg:pb-20')}>
          <Outlet />
        </main>
        <MobileBottomNav />
        {user && <AssistantChat key={user.id} userId={user.id} />}
      </div>
    </MobileBarProvider>
  )
}
