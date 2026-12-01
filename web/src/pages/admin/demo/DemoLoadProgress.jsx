import { Card } from '@/components/ui/Display'
import { getLang, t } from '@/i18n'

// A stage loading in the background (GET /admin/demo/clock → load): the step running now, out of how many. The last
// step cleans the database up, so the system is quick again once the card goes.
export default function DemoLoadProgress({ load }) {
  const vi = getLang() === 'vi'
  const share = load.steps > 0 ? Math.round((load.step / load.steps) * 100) : 0
  return (
    <Card padding="lg" className="flex flex-col gap-3 border-warning bg-warning-bg">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="text-h3 font-semibold text-fg" aria-live="polite">
          {t('Loading stage {stage}', { stage: load.stage })}
        </h2>
        <span className="text-base font-semibold text-fg tabular-nums">{t('Step {step} of {steps}', { step: load.step, steps: load.steps })}</span>
      </div>
      <div className="h-2.5 overflow-hidden rounded-full bg-surface" role="progressbar" aria-valuemin={0} aria-valuemax={100} aria-valuenow={share}>
        <div className="h-full rounded-full bg-primary transition-[width] duration-500" style={{ width: `${share}%` }} />
      </div>
      <p className="text-base text-fg-secondary">
        {vi ? load.labelVi : load.label}. {t('The system is slower until the load ends.')}
      </p>
    </Card>
  )
}
