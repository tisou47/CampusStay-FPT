import { Card } from '@/components/ui/Display'
import { formatNumber } from '@/lib/format'
import { getLang, t } from '@/i18n'

// A jump running in the background (spec "demo page redesign" G3): the day it reached, the job running now and what each
// job did so far.
export default function DemoProgress({ jump }) {
  const vi = getLang() === 'vi'
  const share = jump.stopsTotal > 0 ? Math.round((jump.stopsDone / jump.stopsTotal) * 100) : 0
  const current = jump.results.find((r) => r.job === jump.currentJob)
  return (
    <Card padding="lg" className="flex flex-col gap-3 border-warning bg-warning-bg">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="text-h3 font-semibold text-fg" aria-live="polite">
          {t('Moving the clock to "{target}"', { target: vi ? jump.labelVi : jump.labelEn })}
        </h2>
        <span className="text-base font-semibold text-fg tabular-nums">
          {t('Day {done} of {total}', { done: jump.stopsDone, total: jump.stopsTotal })}
        </span>
      </div>
      <div className="h-2.5 overflow-hidden rounded-full bg-surface" role="progressbar" aria-valuemin={0} aria-valuemax={100} aria-valuenow={share}>
        <div className="h-full rounded-full bg-primary transition-[width] duration-500" style={{ width: `${share}%` }} />
      </div>
      <ul className="flex flex-wrap gap-x-5 gap-y-1 text-base text-fg">
        {jump.results.filter((r) => r.processed > 0).map((r) => (
          <li key={r.job} className="tabular-nums">
            {vi ? r.labelVi : r.labelEn} · <span className="font-semibold">{formatNumber(r.processed)}</span>
          </li>
        ))}
      </ul>
      <p className="text-base text-fg-secondary">
        {current || jump.currentJob ? t('Running: {job}', { job: current ? (vi ? current.labelVi : current.labelEn) : jump.currentJob }) : t('Starting…')}
      </p>
    </Card>
  )
}
