import { useState } from 'react'
import { Check, ChevronRight, Clock, FastForward } from 'lucide-react'
import { api } from '@/api/endpoints'
import { invalidateAll, useMutation, useQuery } from '@/api/hooks'
import { useToast } from '@/app/toast'
import { Button } from '@/components/ui/Button'
import { Alert, Card } from '@/components/ui/Display'
import { Field, Input } from '@/components/ui/Field'
import { ErrorState, LoadingState } from '@/components/ui/States'
import { cx } from '@/lib/cx'
import { formatDateTime } from '@/lib/format'
import { getLang, t } from '@/i18n'

// Spec "demo clock" §5.4, Admin › System › Demo data (demo servers only).
// GET /admin/demo/clock → { offsetSeconds, demoNow, realNow, milestones: [{ key, termCode, label, labelVi, at, passed }],
//   last: { at, by, target } } · POST /admin/demo/clock { to: key | "+1h" | "+1d", confirm: "TUA" } →
//   { demoNow, jobs: [{ job, processed, ok, error }] }
export default function DemoClockCard() {
  const { notify } = useToast()
  const query = useQuery(['admin', 'demo', 'clock'], ({ signal }) => api.admin.demo.clock(undefined, { signal }))
  const [target, setTarget] = useState(null)
  const [confirm, setConfirm] = useState('')
  const [jobs, setJobs] = useState(null)
  const jump = useMutation((to) => api.admin.demo.jump({ to, confirm }), {
    onSuccess: (res) => {
      setConfirm('')
      setTarget(null)
      setJobs(res.jobs)
      invalidateAll()
      notify({ title: t('Demo time is now {at}', { at: formatDateTime(res.demoNow) }) })
    },
  })
  if (!query.data) return query.error ? <ErrorState error={query.error} onRetry={query.reload} /> : <LoadingState variant="form" />
  const d = query.data
  const vi = getLang() === 'vi'
  const next = d.milestones.find((m) => !m.passed)
  const label = (key) => {
    if (key === '+1h') return t('+1 hour')
    if (key === '+1d') return t('+1 day')
    const m = d.milestones.find((x) => x.key === key)
    return m ? `${m.termCode} · ${vi ? m.labelVi : m.label}` : key
  }
  const days = Math.floor(d.offsetSeconds / 86400)
  return (
    <Card padding="lg" className="flex shrink-0 flex-col gap-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex flex-col gap-1">
          <h2 className="flex items-center gap-2 text-h3 font-semibold text-fg">
            <Clock size={18} aria-hidden="true" /> {t('Demo clock')}
          </h2>
          <p className="text-sm text-fg-secondary">
            {t('Real time {real} · demo time {demo}', { real: formatDateTime(d.realNow), demo: formatDateTime(d.demoNow) })}
            {d.offsetSeconds > 0 && ` (${t('+{days} days', { days })})`}
          </p>
        </div>
        <div className="flex gap-2">
          <Button size="sm" icon={FastForward} onClick={() => setTarget('+1h')}>{t('+1 hour')}</Button>
          <Button size="sm" icon={FastForward} onClick={() => setTarget('+1d')}>{t('+1 day')}</Button>
        </div>
      </div>
      {d.milestones.length === 0 ? (
        <p className="text-sm text-fg-tertiary">{t('No published Term has milestones ahead. Load a stage first.')}</p>
      ) : (
        <ol className="flex flex-col divide-y divide-line">
          {d.milestones.map((m) => (
            <li key={m.key} className={cx('flex items-center gap-3 py-2', m.passed && 'text-fg-tertiary')}>
              <span className="grid size-5 shrink-0 place-items-center" aria-hidden="true">
                {m.passed ? <Check size={16} /> : m === next ? <ChevronRight size={16} className="text-primary" /> : null}
              </span>
              <span className="w-16 shrink-0 text-sm font-medium">{m.termCode}</span>
              <span className="min-w-0 flex-1 text-base">{vi ? m.labelVi : m.label}</span>
              <span className="w-40 shrink-0 text-sm tabular-nums">{formatDateTime(m.at)}</span>
              <span className="w-28 shrink-0 text-right">
                {!m.passed && <Button size="sm" variant={m === next ? 'primary' : 'default'} onClick={() => setTarget(m.key)}>{t('Go here')}</Button>}
              </span>
            </li>
          ))}
        </ol>
      )}
      {target && (
        <Alert type="warning" title={t('Move the demo clock to: {target}', { target: label(target) })} onClose={() => setTarget(null)}>
          <p className="mb-3">{t('It cannot go back. To return, reset a stage. Every scheduled job then runs, day by day, for every user.')}</p>
          {jump.error && <p className="mb-3 text-error-fg">{jump.error.message}</p>}
          <div className="flex items-end gap-3">
            <Field label="Type TUA to confirm" className="w-56" error={jump.error?.fields?.confirm ?? jump.error?.fields?.to}>
              {(id) => <Input id={id} value={confirm} onChange={(e) => setConfirm(e.target.value)} />}
            </Field>
            <Button variant="danger" icon={FastForward} disabled={confirm.trim() !== 'TUA' || jump.pending} onClick={() => jump.run(target)}>
              {jump.pending ? t('Running the jobs…') : t('Move the clock')}
            </Button>
          </div>
        </Alert>
      )}
      {jobs && (
        <div className="flex flex-col gap-1">
          <h3 className="text-base font-semibold text-fg">{t('Jobs run after the jump')}</h3>
          <ul className="flex flex-wrap gap-x-4 gap-y-1 text-sm">
            {jobs.map((j) => (
              <li key={j.job} className={cx(j.ok ? 'text-fg-secondary' : 'font-medium text-error-fg')}>
                {j.job} · {j.ok ? j.processed : t('failed ({error})', { error: j.error })}
              </li>
            ))}
          </ul>
        </div>
      )}
      {d.last && (
        <p className="text-sm text-fg-tertiary">
          {t('Last jump: {target}, {at}, by {by}.', { target: label(d.last.target), at: formatDateTime(d.last.at), by: d.last.by })}
        </p>
      )}
    </Card>
  )
}
