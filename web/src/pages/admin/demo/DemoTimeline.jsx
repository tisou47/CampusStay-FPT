import { FastForward } from 'lucide-react'
import { Button } from '@/components/ui/Button'
import { Card } from '@/components/ui/Display'
import { cx } from '@/lib/cx'
import { nowPct, placeMilestones } from '@/lib/demoTimeline'
import { formatDateTime, formatShortDate } from '@/lib/format'
import { getLang, t } from '@/i18n'

// The Term timeline the audience reads (spec "demo page redesign" §5.3): Term N's last milestones and Term N+1's, passed
// ones filled, a "Now" marker at the demo time, and the jump to the next milestone.
export default function DemoTimeline({ status, busy, onJump }) {
  const vi = getLang() === 'vi'
  const terms = status.timeline ?? []
  const all = terms.flatMap((term) => term.milestones.map((m) => ({ ...m, role: term.role })))
  // 52 px per milestone at least (the axis scrolls on a narrow screen); labels (96 px) alternate rows, so two neighbours need
  // half a label (48 px) between them.
  const minWidth = all.length * 52
  const placed = placeMilestones(all, all.length > 0 ? (48 / minWidth) * 100 : 6)
  const now = new Date(status.demoNow)
  const nowAt = nowPct(placed, now)
  const next = placed.find((m) => !m.passed)
  const termN = terms.find((x) => x.role === 'N')
  const termN1 = terms.find((x) => x.role === 'N1')
  return (
    <Card padding="lg" className="flex flex-col gap-4">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="text-h3 font-semibold text-fg">{t('Term timeline')}</h2>
        <p className="text-base text-fg-secondary">
          {termN && t('{name} (in stay)', { name: termN.name })}
          {termN && termN1 && ' → '}
          {termN1 && t('{name} (registration)', { name: termN1.name })}
          {!termN && !termN1 && t('No published Term yet. Load a stage first (Tools below).')}
        </p>
      </div>
      {placed.length > 0 && (
        <div className="-mx-2 overflow-x-auto px-2">
        <div className="relative mx-12 mt-24 mb-16 h-1.5 rounded-full bg-line" style={{ minWidth }} role="img" aria-label={t('Now: {at}', { at: formatDateTime(now) })}>
          <div className="absolute inset-y-0 left-0 rounded-full bg-primary" style={{ width: `${nowAt}%` }} />
          {placed.map((m) => (
            <div key={m.key} className="absolute top-1/2" style={{ left: `${m.leftPct}%` }}>
              <span
                className={cx(
                  'absolute -translate-x-1/2 -translate-y-1/2 rounded-full border-2',
                  m.passed ? 'size-3.5 border-primary bg-primary' : 'size-3.5 border-line-strong bg-surface',
                  m === next && 'size-4.5 border-[3px] border-warning-fg',
                )}
              />
              <span
                className={cx(
                  'absolute w-24 -translate-x-1/2 text-center text-sm leading-tight',
                  m.row === 0 ? 'top-3' : 'bottom-3',
                  m.passed ? 'text-fg-secondary' : 'font-medium text-fg',
                )}
              >
                {vi ? m.labelVi : m.label}
                <span className="block text-fg-tertiary">{formatShortDate(m.at)}</span>
              </span>
            </div>
          ))}
          <div className="absolute top-1/2" style={{ left: `${nowAt}%` }}>
            <span className="absolute bottom-0 h-20 w-0.5 -translate-x-1/2 translate-y-1 bg-warning-fg" />
            <span className="absolute -top-[5.75rem] -translate-x-1/2 rounded-full bg-warning-bg px-2 py-0.5 text-sm font-semibold whitespace-nowrap text-warning-fg">
              {t('Now')}
            </span>
          </div>
        </div>
        </div>
      )}
      <div className="flex flex-wrap items-center gap-2">
        {next && (
          <Button variant="primary" icon={FastForward} disabled={busy} onClick={() => onJump(next.key)}>
            {t('Next milestone: {label} · {day}', { label: vi ? next.labelVi : next.label, day: formatShortDate(next.at) })}
          </Button>
        )}
        <Button icon={FastForward} disabled={busy} onClick={() => onJump('+1h')}>{t('+1 hour')}</Button>
        <Button icon={FastForward} disabled={busy} onClick={() => onJump('+1d')}>{t('+1 day')}</Button>
      </div>
    </Card>
  )
}
