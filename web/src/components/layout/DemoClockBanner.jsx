import { useEffect, useState } from 'react'
import { Clock } from 'lucide-react'
import { demoOffset, subscribeDemoOffset } from '@/lib/demoTime'
import { formatTime, formatWeekdayDate } from '@/lib/format'
import { t } from '@/i18n'

// Spec "demo clock" §5.4: every screen says when the demo clock runs ahead of real time (X-Demo-Offset).
export default function DemoClockBanner() {
  const [offset, setOffset] = useState(demoOffset())
  const [, tick] = useState(0)
  useEffect(() => subscribeDemoOffset(setOffset), [])
  useEffect(() => {
    if (!offset) return undefined
    const id = setInterval(() => tick((n) => n + 1), 30_000)
    return () => clearInterval(id)
  }, [offset])
  if (!offset) return null
  const now = new Date()
  const days = Math.floor(offset / 86400)
  const hours = Math.round((offset % 86400) / 3600)
  const ahead = days > 0
    ? t('+{days} days ahead of real time', { days }) + (hours ? t(', {hours} h', { hours }) : '')
    : t('+{hours} h ahead of real time', { hours: Math.max(1, hours) })
  return (
    <div role="status" className="flex shrink-0 items-center gap-2 border-b border-warning bg-warning-bg px-4 py-1.5 text-sm text-fg">
      <Clock size={16} aria-hidden="true" className="shrink-0 text-warning-fg" />
      <span className="font-medium">{t('Demo time: {day} {time}', { day: formatWeekdayDate(now), time: formatTime(now) })}</span>
      <span className="text-fg-secondary">({ahead})</span>
    </div>
  )
}
