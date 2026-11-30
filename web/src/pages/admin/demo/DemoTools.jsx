import { useState } from 'react'
import { Download, FileText, RotateCcw } from 'lucide-react'
import { api } from '@/api/endpoints'
import { invalidateAll, useMutation, useQuery } from '@/api/hooks'
import { useToast } from '@/app/toast'
import { Button } from '@/components/ui/Button'
import { Alert, Card } from '@/components/ui/Display'
import { Field, Input } from '@/components/ui/Field'
import { ErrorState, LoadingState } from '@/components/ui/States'
import { Table, TBody, THead, Td, Th, Tr } from '@/components/ui/Table'
import { Tag } from '@/components/ui/Tag'
import { cx } from '@/lib/cx'
import { formatDateTime } from '@/lib/format'
import { getLang, t, tr } from '@/i18n'

// Admin › Demo data › Tools (spec "demo page redesign" §5.3): reset to a stage, sample files, scenario accounts. Folded by
// default under the timeline and the route; the content is the former Demo data page (SCR-CFG-27, spec §15).
// GET /admin/demo → { enabled, stages: [{ code, title, description }], scenarios: [{ id, stages, account, role, scenario,
//   where, scenarioVi, whereVi }], files: [{ kind, name, title, use }], lastReset: { stage, at, by } }
// POST /admin/demo/reset { stage, confirm: "RESET" } → { stage, at, counts } · GET /admin/demo/files/:kind (CSV)

export default function DemoTools() {
  const { notify } = useToast()
  const query = useQuery(['admin', 'demo'], ({ signal }) => api.admin.demo.status(undefined, { signal }))
  // The clock panel's answer (same cache): a reset waits for a running jump, so the button waits too.
  const clock = useQuery(['admin', 'demo', 'clock'], ({ signal }) => api.admin.demo.clock(undefined, { signal }), { enabled: Boolean(query.data?.enabled) })
  const jumpRunning = Boolean(clock.data?.running)
  const [stage, setStage] = useState('A')
  const [confirm, setConfirm] = useState('')
  const reset = useMutation(() => api.admin.demo.reset({ stage, confirm }), {
    onSuccess: (res) => {
      setConfirm('')
      invalidateAll()
      notify({
        title: t('Stage {stage} loaded', { stage: res.stage }),
        message: t('{terms} terms, {applications} applications, {allocations} allocations, {invoices} invoices.', res.counts),
      })
    },
  })
  const download = useMutation((f) => api.admin.demo.file(f.kind, f.name), {
    onError: (err) => notify({ type: 'error', title: t('Download failed'), message: err.message }),
  })
  if (!query.data) return query.error ? <ErrorState error={query.error} onRetry={query.reload} /> : <LoadingState variant="form" />
  const d = query.data
  const vi = getLang() === 'vi'
  const scenarios = d.scenarios.filter((s) => s.stages.includes(stage))
  return (
    <details className="group shrink-0 rounded-lg border border-line bg-surface">
      <summary className="cursor-pointer px-5 py-3 text-h3 font-semibold text-fg">
        {t('Tools: reset to a stage, sample files, scenario accounts')}
      </summary>
      <div className="flex flex-col gap-4 border-t border-line p-4">
        <div className="grid shrink-0 grid-cols-1 gap-4 lg:grid-cols-5">
          <Card padding="lg" className="flex flex-col gap-4 lg:col-span-3">
            <h2 className="text-h3 font-semibold text-fg">{t('Choose a stage')}</h2>
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2" role="radiogroup" aria-label={t('Stage')}>
              {d.stages.map((s) => (
                <button
                  key={s.code}
                  type="button"
                  role="radio"
                  aria-checked={stage === s.code}
                  onClick={() => setStage(s.code)}
                  className={cx(
                    'flex flex-col gap-1 rounded-lg border p-3 text-left transition-colors',
                    stage === s.code ? 'border-primary bg-primary-subtle' : 'border-line hover:border-line-strong',
                  )}
                >
                  <span className="flex items-center gap-2 text-base font-medium text-fg">
                    <span className={cx('grid size-6 shrink-0 place-items-center rounded-full text-sm font-semibold', stage === s.code ? 'bg-primary text-fg-on-brand' : 'bg-subtle text-fg-secondary')}>
                      {s.code}
                    </span>
                    {tr(s.title)}
                  </span>
                  <span className="text-sm text-fg-secondary">{tr(s.description)}</span>
                </button>
              ))}
            </div>
            {reset.error && <Alert type="error" title="Could not reset the demo data">{reset.error.message}</Alert>}
            <div className="flex items-end gap-3">
              <Field label="Type RESET to confirm" className="w-56" error={reset.error?.fields?.confirm}>
                {(id) => <Input id={id} value={confirm} disabled={!d.enabled} onChange={(e) => setConfirm(e.target.value)} />}
              </Field>
              <Button variant="danger" icon={RotateCcw} disabled={!d.enabled || jumpRunning || confirm.trim() !== 'RESET' || reset.pending} onClick={() => reset.run()}>
                {reset.pending ? t('Loading the stage…') : t('Reset to stage {stage}', { stage })}
              </Button>
            </div>
            {jumpRunning && <p className="text-base text-warning-fg">{t('A jump of the demo clock is running: reset when it ends.')}</p>}
            <p className="text-sm text-fg-tertiary">
              {d.lastReset
                ? t('Last reset: stage {stage}, {at}, by {by}.', { stage: d.lastReset.stage, at: formatDateTime(d.lastReset.at), by: d.lastReset.by })
                : t('Not reset yet on this server.')}{' '}
              {t('Every business record is replaced, for every user. The reset is written to the audit log.')}
            </p>
          </Card>
          <Card padding="lg" className="flex flex-col gap-3 lg:col-span-2">
            <h2 className="text-h3 font-semibold text-fg">{t('Sample files')}</h2>
            <p className="text-sm text-fg-tertiary">{t('Made from the stage loaded now; download them again after a reset.')}</p>
            <ul className="flex flex-col divide-y divide-line">
              {d.files.map((f) => (
                <li key={f.kind} className="flex items-start gap-3 py-2.5">
                  <FileText size={18} aria-hidden="true" className="mt-0.5 shrink-0 text-fg-tertiary" />
                  <div className="flex min-w-0 flex-1 flex-col">
                    <span className="text-base font-medium text-fg">{tr(f.title)}</span>
                    <span className="text-sm text-fg-secondary">{tr(f.use)}</span>
                  </div>
                  <Button size="sm" icon={Download} disabled={download.pending} onClick={() => download.run(f)}>
                    CSV
                  </Button>
                </li>
              ))}
            </ul>
          </Card>
        </div>
        <Card padding="none" className="flex shrink-0 flex-col">
          <div className="flex items-center justify-between gap-3 px-5 pt-4 pb-3">
            <h2 className="text-h3 font-semibold text-fg">{t('Scenario accounts of stage {stage}', { stage })}</h2>
            <span className="text-sm text-fg-tertiary">{t('Password of every demo account: 123')}</span>
          </div>
          <Table>
            <THead>
              <tr>
                <Th className="w-16">ID</Th>
                <Th className="w-56">Account</Th>
                <Th className="w-32">Role</Th>
                <Th className="min-w-112">Scenario</Th>
                <Th className="w-64">Where</Th>
              </tr>
            </THead>
            <TBody>
              {scenarios.map((s) => (
                <Tr key={s.id}>
                  <Td className="font-medium">{s.id}</Td>
                  <Td className="break-words">{s.account}</Td>
                  <Td>
                    <Tag tone={s.role === 'Student' ? 'info' : s.role === 'Admin' ? 'brand' : 'neutral'} dot={false}>
                      {s.role}
                    </Tag>
                  </Td>
                  <Td wrap className="min-w-112">{vi ? s.scenarioVi : s.scenario}</Td>
                  <Td wrap className="text-fg-secondary">{vi ? s.whereVi : s.where}</Td>
                </Tr>
              ))}
            </TBody>
          </Table>
        </Card>
      </div>
    </details>
  )
}
