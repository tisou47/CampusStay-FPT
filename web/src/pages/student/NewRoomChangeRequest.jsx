import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router'
import { api } from '@/api/endpoints'
import { useMutation, useQuery } from '@/api/hooks'
import { useToast } from '@/app/toast'
import { allowLeave, useUnsavedChanges } from '@/app/unsaved'
import { Button } from '@/components/ui/Button'
import { Checkbox, Radio } from '@/components/ui/Choice'
import { Alert, Card } from '@/components/ui/Display'
import { Field, Select, StaticField, Textarea } from '@/components/ui/Field'
import { ErrorState, LoadingState } from '@/components/ui/States'
import { formatDateTime, formatVnd } from '@/lib/format'
import { StudentPage } from './shared'
import { t, tr } from '@/i18n'

// SCR-REQ-02 New Room-Change Request (Figma 59:1743) — next Term only (Change Spec v2 phase 6, spec §6.10, D-14).
// GET /room-changes/options → { currentRoom: { room, bed, roomTypeId, roomTypeName, roomClassId, roomClassName } (your Bed
//   for the next Term), roomTypes: [{ id, name }], roomClasses: [{ id, name, surchargeRate }],
//   prices: [{ roomTypeId, roomClassId, termPrice }] (the next Term's), window: { termId, termName, closesAt,
//   decisionsDueAt } | null, reasons: [string], hasOpenRequest, canAsk, unavailable,
//   myRequest: { id, kind, roomTypeId, reason, details } | null (your Submitted request while you can still change it) }
// POST /room-changes { termId, kind, roomTypeId, roomClassId, reason, details } → { id }
// PUT /room-changes/:id (same body) → { id }: before the request deadline (M3) you change your one request of the Term.
// The change takes effect in the next Term: you keep living in your Room this Term and pay the next Term's price of
// the new Bed with the next-Term fee. Nothing is charged or refunded now.

const changeTypes = [
  ['same', 'Same room type, different room'],
  ['type', 'Different room type'],
]

function Form({ opts }) {
  const navigate = useNavigate()
  const { notify } = useToast()
  const cur = opts.currentRoom
  const mine = opts.myRequest
  const [kind, setKind] = useState(mine?.kind === 'type' ? 'type' : 'same')
  const [newType, setNewType] = useState(
    mine?.kind === 'type' ? mine.roomTypeId : (opts.roomTypes.find((type) => type.id !== cur.roomTypeId)?.id ?? cur.roomTypeId),
  )
  const [reason, setReason] = useState(mine?.reason ?? '')
  const [details, setDetails] = useState(mine?.details ?? '')
  const [understood, setUnderstood] = useState(false)
  useUnsavedChanges(Boolean((!mine && (reason || details.trim())) || understood))

  const targetType = kind === 'type' ? newType : cur.roomTypeId
  // A room change keeps the room tier: only Managers set a room's tier per term.
  const targetClass = cur.roomClassId
  const price = (type, c) => opts.prices.find((p) => p.roomTypeId === type && p.roomClassId === c)?.termPrice ?? null
  const current = price(cur.roomTypeId, cur.roomClassId)
  const next = price(targetType, targetClass)
  const name = (list, id) => tr(list.find((x) => x.id === id)?.name) || '—'

  const submit = useMutation(
    () => {
      const body = { termId: opts.window?.termId, kind, roomTypeId: targetType, roomClassId: targetClass, reason, details: details.trim() || undefined }
      return mine ? api.roomChanges.update(mine.id, body) : api.roomChanges.create(body)
    },
    {
      invalidates: ['requests', 'home', 'allocation', 'room-change-options'],
      onSuccess: (r) => {
        notify(
          mine
            ? { title: 'Room-change request updated', message: t('{id} is saved. You can change it until the request deadline.', { id: mine.id }) }
            : { title: 'Room-change request submitted', message: t('{id} · it is approved only if a bed is free.', { id: r?.id ?? t('Your request') }) },
        )
        allowLeave()
        navigate('/student/requests?tab=room-changes')
      },
      onError: () => {},
    },
  )

  return (
    <div className="flex flex-col gap-3 lg:min-h-0 lg:flex-1 lg:flex-row lg:items-stretch lg:gap-6">
      <Card padding="lg" className="flex min-h-0 min-w-0 flex-1 flex-col gap-4">
        <div className="flex flex-col gap-4">
          {submit.error && (
            <Alert type="error" title="Could not submit the request">
              {submit.error.message}
            </Alert>
          )}
          {mine && (
            <Alert type="info" title={t('You are changing {id}', { id: mine.id })}>
              {t('You can change or cancel your request until {date}. Staff decide after that.', { date: formatDateTime(opts.window?.closesAt) })}
            </Alert>
          )}
          {!opts.canAsk && !mine && (
            <Alert type="warning" title="You cannot ask now">
              {tr(opts.unavailable)}
            </Alert>
          )}
          <Field label="Your bed next term">
            <StaticField size="lg" className="text-fg-disabled">
              {t('{room} · Bed {bed}', { room: cur.room, bed: cur.bed })} · {tr(cur.roomTypeName)} · {tr(cur.roomClassName)}
            </StaticField>
          </Field>

          <fieldset className="flex flex-col gap-2.5">
            <legend className="mb-3 text-base font-medium text-fg">{t('What do you want next term?')}</legend>
            {changeTypes.map(([value, label]) => (
              <Radio key={value} name="changeType" label={label} checked={kind === value} onChange={() => setKind(value)} />
            ))}
          </fieldset>

          <div className="flex flex-col gap-3 lg:flex-row lg:items-start lg:gap-4">
            <Field label={kind === 'type' ? 'New room type' : 'Room Type'} className="flex-1">
              {(id) => (
                <Select
                  id={id}
                  size="lg"
                  disabled={kind !== 'type'}
                  value={kind === 'type' ? newType : cur.roomTypeId}
                  onChange={(e) => setNewType(e.target.value)}
                  options={opts.roomTypes.map((type) => ({ value: type.id, label: type.name, disabled: kind === 'type' && type.id === cur.roomTypeId }))}
                />
              )}
            </Field>
            <Field label="Room Class" className="flex-1">
              {(id) => <Select id={id} size="lg" disabled value={cur.roomClassId} options={opts.roomClasses.map((c) => ({ value: c.id, label: tr(c.name) }))} />}
            </Field>
          </div>

          <Field label="Reason" required>
            {(id) => <Select id={id} size="lg" value={reason} onChange={(e) => setReason(e.target.value)} options={[{ value: '', label: 'Choose…', disabled: true }, ...(opts.reasons ?? [])]} />}
          </Field>
          <Field label="Details (optional)">{(id) => <Textarea id={id} size="lg" rows={2} value={details} onChange={(e) => setDetails(e.target.value)} />}</Field>

          <Checkbox label="I understand the change takes effect next term: I keep my room until then and pay the next term's price of the new bed." checked={understood} onChange={(e) => setUnderstood(e.target.checked)} />
        </div>

        <div className="flex shrink-0 justify-end gap-3">
          <Button size="lg" to="/student/requests?tab=room-changes">
            Cancel
          </Button>
          <Button variant="primary" size="lg" onClick={() => submit.run()} disabled={!understood || !reason || !(opts.canAsk || mine) || submit.pending}>
            {submit.pending ? t('Submitting…') : t(mine ? 'Save changes' : 'Submit request')}
          </Button>
        </div>
      </Card>

      <div className="flex w-full shrink-0 flex-col gap-3 lg:w-90 lg:gap-4">
        <Card padding="lg" className="flex shrink-0 flex-col gap-2.5">
          <h2 className="text-h3 font-semibold text-fg">{t('Next-term fee')}</h2>
          <div className="flex justify-between text-base">
            <span className="text-fg-secondary">{t('Your bed now · {cls}', { cls: tr(cur.roomClassName) })}</span>
            <span className="text-fg">{formatVnd(current)}</span>
          </div>
          <div className="flex justify-between text-base">
            <span className="text-fg-secondary">{t('New · {cls}', { cls: kind === 'type' ? `${name(opts.roomTypes, targetType)} ${name(opts.roomClasses, targetClass)}` : name(opts.roomClasses, targetClass) })}</span>
            <span className="font-medium text-fg-brand">{formatVnd(next)}</span>
          </div>
          <p className="text-sm text-fg-tertiary">{t('The price per bed in {term}. Nothing is charged or refunded now: the next-term fee is issued for the bed you hold next term.', { term: opts.window?.termName ?? t('the next term') })}</p>
        </Card>
        <Alert type="info" title="How room changes work" className="shrink-0">
          {t('One request per term, which you can change or cancel until {date}. Staff decide after that, by {due}, and pick a free bed; you move at the start of the next term.', {
            date: formatDateTime(opts.window?.closesAt),
            due: formatDateTime(opts.window?.decisionsDueAt),
          })}
        </Alert>
      </div>
    </div>
  )
}

export default function NewRoomChangeRequest() {
  const query = useQuery(['room-change-options'], ({ signal }) => api.roomChanges.options(undefined, { signal }))
  // Keep the form mounted while options refresh.
  const [opts, setOpts] = useState(null)
  useEffect(() => {
    if (query.data) setOpts(query.data)
  }, [query.data])

  return (
    <StudentPage breadcrumb={[{ label: 'Requests', to: '/student/requests' }, { label: 'Room change' }]} title="Request a room change for next term">
      {!opts && query.loading ? (
        <LoadingState />
      ) : !opts ? (
        <ErrorState error={query.error} onRetry={query.reload} title={query.error?.status === 409 ? 'Room changes are not available' : undefined} />
      ) : !opts.currentRoom ? (
        <Alert type="info" title="Room changes open with the requests window">
          {tr(opts.unavailable)}
        </Alert>
      ) : (
        <Form opts={opts} />
      )}
    </StudentPage>
  )
}
