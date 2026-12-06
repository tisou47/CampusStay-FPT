import { useState } from 'react'
import { Flag, ShieldCheck } from 'lucide-react'
import { api } from '@/api/endpoints'
import { useMutation } from '@/api/hooks'
import { useToast } from '@/app/toast'
import { Button } from '@/components/ui/Button'
import { Alert } from '@/components/ui/Display'
import { Field, Input, Select, Textarea } from '@/components/ui/Field'
import { formatDateTime } from '@/lib/format'
import { parseReading } from '@/lib/numbers'
import { t } from '@/i18n'

const CONDITIONS = ['Good', 'Worn', 'Damaged', 'Missing']

/**
 * After the student checked out alone (spec 2026-12-06 R6): Staff flag the report for verification, then verify it
 * with their own record (meters and furniture); the settlement is corrected by difference.
 */
export function VerificationSection({ allocationId, data }) {
  const { notify, notifyError } = useToast()
  const flag = data?.flag
  const [note, setNote] = useState('')
  const [electricity, setElectricity] = useState('')
  const [water, setWater] = useState('')
  const [items, setItems] = useState({})

  const flagIt = useMutation(() => api.checkOutFurniture.flag(allocationId, { note }), {
    invalidates: ['check-out', 'check-out-furniture', 'refunds'],
    onSuccess: () => notify({ title: t('Report flagged'), message: t('The refund waits for your verification.') }),
    onError: (e) => notifyError(e, 'Could not flag the report'),
  })
  const verify = useMutation(
    () =>
      api.checkOutFurniture.verify(allocationId, {
        electricity: electricity === '' ? null : parseReading(electricity),
        water: water === '' ? null : parseReading(water),
        items: Object.keys(items).length
          ? (data?.items ?? []).map((l) => ({
              itemId: l.itemId,
              condition: items[l.itemId] ?? l.atCheckOut,
              // Keep what Staff or the student wrote, and an amount Staff set by hand.
              note: l.note ?? undefined,
              ...(l.source === 'OVERRIDE' ? { amount: l.amount, overrideReason: l.note } : {}),
            }))
          : null,
      }),
    {
      invalidates: ['check-out', 'check-out-furniture', 'refunds'],
      onSuccess: () => notify({ title: t('Report verified'), message: t('The settlement was corrected by the difference.') }),
      onError: (e) => notifyError(e, 'Could not verify the report'),
    },
  )

  return (
    <section className="flex flex-col gap-4 rounded-lg border border-line bg-surface p-6">
      <div className="flex items-center gap-2 border-b border-line pb-3">
        <ShieldCheck size={18} strokeWidth={1.5} aria-hidden="true" className="text-fg-brand" />
        <div>
          <h2 className="text-h3 font-semibold text-fg">{t('Verification')}</h2>
          <p className="text-xs text-fg-secondary">
            {t('Flag the student’s report when it looks wrong, then record the Room yourself.')}
          </p>
        </div>
      </div>

      {!flag && (
        <div className="flex flex-col gap-3">
          <Field label="What should Staff check?">
            {(id) => <Textarea id={id} rows={2} value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} />}
          </Field>
          <div>
            <Button icon={Flag} disabled={!note.trim() || flagIt.pending} onClick={() => flagIt.run()}>
              {t('Flag for verification')}
            </Button>
          </div>
        </div>
      )}

      {flag && (
        <Alert type={flag.verifiedAt ? 'success' : 'warning'}>
          {flag.verifiedAt
            ? t('Verified on {date}.', { date: formatDateTime(flag.verifiedAt) })
            : t('Flagged on {date}: {note}', { date: formatDateTime(flag.flaggedAt), note: flag.note })}
        </Alert>
      )}

      {flag && !flag.verifiedAt && (
        <div className="flex flex-col gap-3">
          <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
            <Field label="Electricity (kWh)" helper={t('Leave empty to keep the student’s reading.')}>
              {(id) => <Input id={id} value={electricity} inputMode="decimal" onChange={(e) => setElectricity(e.target.value)} />}
            </Field>
            <Field label="Water (m³)" helper={t('Leave empty to keep the student’s reading.')}>
              {(id) => <Input id={id} value={water} inputMode="decimal" onChange={(e) => setWater(e.target.value)} />}
            </Field>
          </div>
          {(data?.items ?? []).map((l) => (
            <Field key={l.itemId} label={`${l.assetCode} · ${l.type}`}>
              {(id) => (
                <Select
                  id={id}
                  value={items[l.itemId] ?? l.atCheckOut ?? 'Good'}
                  options={(data?.conditionLevels?.map((c) => c.name) ?? CONDITIONS).map((c) => ({ value: c, label: c }))}
                  onChange={(e) => setItems((m) => ({ ...m, [l.itemId]: e.target.value }))}
                />
              )}
            </Field>
          ))}
          <div>
            <Button variant="primary" icon={ShieldCheck} disabled={verify.pending} onClick={() => verify.run()}>
              {t('Verify with my record')}
            </Button>
          </div>
        </div>
      )}
    </section>
  )
}
