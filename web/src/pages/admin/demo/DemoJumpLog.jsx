import { Card } from '@/components/ui/Display'
import { Tag } from '@/components/ui/Tag'
import { formatDateTime, formatDuration, formatNumber } from '@/lib/format'
import { getLang, t } from '@/i18n'

const TONE = { Running: 'warning', Done: 'success', Failed: 'error' }

// Every jump since the last stage reset, newest first (spec "demo page redesign" G4): where it went, how long it took
// and what each job did — the record that the system acted on each milestone.
export default function DemoJumpLog({ jumps = [] }) {
  const vi = getLang() === 'vi'
  return (
    <Card padding="lg" className="flex flex-col gap-3">
      <h2 className="text-h3 font-semibold text-fg">{t('Jump log')}</h2>
      {jumps.length === 0 ? (
        <p className="text-base text-fg-secondary">{t('No jump since the last stage reset.')}</p>
      ) : (
        <ol className="flex flex-col divide-y divide-line">
          {jumps.map((j) => (
            <li key={j.id} className="flex flex-col gap-1 py-2.5">
              <p className="flex flex-wrap items-center gap-2 text-base font-semibold text-fg">
                → {vi ? j.labelVi : j.labelEn}
                <Tag tone={TONE[j.status] ?? 'neutral'} dot={false}>{t(j.status)}</Tag>
                <span className="font-normal text-fg-secondary">
                  {t('{from} → {to} demo time', { from: formatDateTime(j.fromAt), to: formatDateTime(j.toAt) })}
                  {j.finishedAt && ` · ${formatDuration(new Date(j.finishedAt) - new Date(j.startedAt))}`}
                  {j.by && ` · ${j.by}`}
                </span>
              </p>
              <p className="flex flex-wrap gap-x-4 gap-y-1 text-base text-fg-secondary">
                {j.results.filter((r) => r.processed > 0 || !r.ok).map((r) => (
                  <span key={r.job} className={r.ok ? 'tabular-nums' : 'font-medium text-error-fg'}>
                    {vi ? r.labelVi : r.labelEn} · {r.ok ? formatNumber(r.processed) : t('failed ({error})', { error: r.error })}
                  </span>
                ))}
              </p>
            </li>
          ))}
        </ol>
      )}
    </Card>
  )
}
