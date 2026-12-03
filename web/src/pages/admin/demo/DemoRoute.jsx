import { CircleCheck, FastForward, RotateCcw } from 'lucide-react'
import { Button } from '@/components/ui/Button'
import { Card } from '@/components/ui/Display'
import { Tag } from '@/components/ui/Tag'
import { cx } from '@/lib/cx'
import { formatNumber, formatShortDate } from '@/lib/format'
import { getLang, t } from '@/i18n'
import { DemoScenarios } from './DemoScenarioLine'

// The demo route the presenter follows (spec "demo page redesign" §5.2–5.3): one step per moment of the Term, what
// happens, who to sign in as and where; a passed step shows the evidence of the jump that reached it.
export default function DemoRoute({ route = [], busy, onJump, onLoadStage, groups = new Map(), ongoing = [] }) {
  const vi = getLang() === 'vi'
  const lastPassed = [...route].reverse().find((s) => s.passed)
  return (
    <Card padding="none" className="flex flex-col">
      <h2 className="px-5 pt-4 pb-2 text-h3 font-semibold text-fg">{t('Demo route')}</h2>
      <ol className="flex flex-col">
        {route.map((s) => {
          const evidence = (s.evidence ?? []).filter((r) => r.processed > 0)
          return (
            <li
              key={s.step}
              data-route-last-passed={s === lastPassed ? '' : undefined}
              className={cx('grid grid-cols-[2.5rem_1fr_auto] items-start gap-3 border-t border-line px-5 py-3', s.next && 'bg-warning-bg')}
            >
              <span
                aria-hidden="true"
                className={cx(
                  'mt-0.5 grid size-8 place-items-center rounded-full text-sm font-semibold',
                  s.passed ? 'bg-primary text-fg-on-brand' : s.next ? 'border-[3px] border-warning-fg bg-surface text-fg' : 'border-2 border-line-strong bg-surface text-fg-secondary',
                )}
              >
                {s.step}
              </span>
              <div className="flex min-w-0 flex-col gap-1">
                <p className="flex flex-wrap items-center gap-2 text-base font-semibold text-fg">
                  {vi ? s.titleVi : s.title}
                  {s.at && <span className="font-normal text-fg-secondary">· {formatShortDate(s.at)}</span>}
                  {s.kind === 'stage' && <Tag tone="neutral" dot={false}>{t('Stage {stage}', { stage: s.stage })}</Tag>}
                  {s.next && <Tag tone="warning" dot={false}>{t('Next')}</Tag>}
                </p>
                <p className="text-base text-fg-secondary">{vi ? s.happensVi : s.happens}</p>
                <p className="text-sm text-fg-tertiary">{t('See: {where}', { where: vi ? s.seeVi : s.see })}</p>
                <DemoScenarios scenarios={groups.get(s.step)} />
                {s.passed && evidence.length > 0 && (
                  <p className="flex flex-wrap items-center gap-x-3 gap-y-1 rounded-md bg-success-bg px-2.5 py-1.5 text-sm text-success-fg">
                    <CircleCheck size={16} aria-hidden="true" />
                    {evidence.map((r) => (
                      <span key={r.job} className="tabular-nums">
                        {vi ? r.labelVi : r.labelEn} · <span className="font-semibold">{formatNumber(r.processed)}</span>
                      </span>
                    ))}
                  </p>
                )}
                {s.passed && evidence.length === 0 && s.passedBy && (
                  <p className="flex items-center gap-1.5 text-sm text-success-fg">
                    <CircleCheck size={16} aria-hidden="true" />
                    {t('Passed in the jump to {target}', { target: vi ? s.passedBy : s.passedByEn })}
                  </p>
                )}
                {s.kind === 'milestone' && !s.milestoneKey && (
                  <p className="text-sm text-fg-tertiary">{t('Load stage A first: no Term has this milestone yet.')}</p>
                )}
              </div>
              <div className="pt-0.5">
                {s.kind === 'milestone' && s.milestoneKey && !s.passed && (
                  <Button size="sm" variant={s.next ? 'primary' : 'default'} icon={FastForward} disabled={busy} onClick={() => onJump(s.milestoneKey)}>
                    {t('Go here')}
                  </Button>
                )}
                {s.kind === 'stage' && (
                  <Button size="sm" variant="danger-text" icon={RotateCcw} disabled={busy} onClick={() => onLoadStage(s.stage)}>
                    {t('Load stage {stage}', { stage: s.stage })}
                  </Button>
                )}
              </div>
            </li>
          )
        })}
        {ongoing.length > 0 && (
          <li className="grid grid-cols-[2.5rem_1fr_auto] items-start gap-3 border-t border-line px-5 py-3">
            <span aria-hidden="true" className="mt-0.5 grid size-8 place-items-center rounded-full border-2 border-dashed border-line-strong text-sm font-semibold text-fg-secondary">…</span>
            <div className="flex min-w-0 flex-col gap-1">
              <p className="text-base font-semibold text-fg">{t('All through the Term')}</p>
              <p className="text-base text-fg-secondary">{t('Repairs and SLA, utility and debt, rooms and door codes, inspections, check-in inventories, furniture charges, accounts and overview: show them at any step.')}</p>
              <DemoScenarios scenarios={ongoing} />
            </div>
            <div />
          </li>
        )}
      </ol>
    </Card>
  )
}
