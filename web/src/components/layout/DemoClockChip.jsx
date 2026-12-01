import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import { Clock } from 'lucide-react'
import { cx } from '@/lib/cx'
import { demoOffset, isDemoServer, subscribeDemoOffset } from '@/lib/demoTime'
import { formatShortDate, formatTime, formatWeekdayDate } from '@/lib/format'
import { t } from '@/i18n'

// Spec "demo page redesign" §5.3: on a demo server (the API sends X-Demo-Offset) every top bar shows the system clock,
// so the audience sees where on the Term's timeline the demo is. Neutral at real time, amber while the clock runs ahead.
// `compact`: the phone bar ("05/12 17:01 · +5d"); `to`: where a click goes (the Admin's Demo data page).
export default function DemoClockChip({ compact = false, to }) {
  const [state, setState] = useState({ seconds: demoOffset(), demoServer: isDemoServer() })
  const [, tick] = useState(0)
  useEffect(() => {
    // An API answer may land between the first render and this effect (the page is still loading): read it again.
    setState({ seconds: demoOffset(), demoServer: isDemoServer() })
    return subscribeDemoOffset(setState)
  }, [])
  useEffect(() => {
    if (!state.demoServer) return undefined
    const id = setInterval(() => tick((n) => n + 1), 30_000)
    return () => clearInterval(id)
  }, [state.demoServer])
  if (!state.demoServer) return null
  const now = new Date()
  const ahead = state.seconds > 0
  const days = Math.floor(state.seconds / 86400)
  const hours = Math.round((state.seconds % 86400) / 3600)
  const shift = days > 0 ? t('+{days} d', { days }) : t('+{hours} h', { hours: Math.max(1, hours) })
  const label = compact
    ? `${formatShortDate(now)} ${formatTime(now)}`
    : `${formatWeekdayDate(now)} ${formatTime(now)}`
  const title = ahead
    ? t('System time on this demo server, {shift} ahead of real time', { shift })
    : t('System time on this demo server (real time)')
  const className = cx(
    'flex shrink-0 items-center gap-1.5 rounded-full px-2.5 py-1 text-sm font-semibold whitespace-nowrap tabular-nums shadow-card',
    ahead ? 'bg-warning-bg text-warning-fg' : 'bg-surface text-fg',
  )
  const body = (
    <>
      <Clock size={16} aria-hidden="true" className="shrink-0" />
      <span>{label}</span>
      {ahead && <span className="font-medium">· {compact ? shift : t('demo {shift}', { shift })}</span>}
    </>
  )
  return to ? (
    <Link to={to} title={title} aria-label={title} className={cx(className, 'hover:opacity-90')}>
      {body}
    </Link>
  ) : (
    <span role="status" title={title} aria-label={title} className={className}>
      {body}
    </span>
  )
}
