import { useState } from 'react'
import { useNavigate, useParams } from 'react-router'
import { api } from '@/api/endpoints'
import { useMutation, useQuery } from '@/api/hooks'
import { useToast } from '@/app/toast'
import { Button } from '@/components/ui/Button'
import { Switch } from '@/components/ui/Choice'
import { Alert, Card } from '@/components/ui/Display'
import { Field, Select } from '@/components/ui/Field'
import { ErrorState, LoadingState } from '@/components/ui/States'
import { formatDateTime, formatVnd } from '@/lib/format'
import { typeName } from '@/lib/furniture'
import { OptionCard, catalogHelpers, isTwoBed, useCatalog } from './apply/wizard'
import { StudentPage } from './shared'
import { t, tr } from '@/i18n'

// The Round-2 form of a Not-placed student (spec 2026-12-04 D6, A-85): Room Type, Room Class and, for 2-bed
// Rooms, matching preferences, prefilled from the Application; the paid Deposit carries over.
// POST /applications/:id/round2 { roomTypeId, roomClassId, preferences? } → { applicationId, termPrice, depositPaid }
function Form({ app, catalog }) {
  const navigate = useNavigate()
  const { notify, notifyError } = useToast()
  const helpers = catalogHelpers(catalog)
  const byName = (list, name) => list?.find((x) => x.name === name)?.id ?? null
  const given = app.roommate?.preferences ?? null
  const [choice, setChoice] = useState({
    roomTypeId: byName(catalog.roomTypes, app.roomTypeName),
    roomClassId: byName(catalog.roomClasses, app.roomClassName),
    preferencesOn: Boolean(given),
    preferences: given ?? {},
  })
  const set = (patch) => setChoice((c) => ({ ...c, ...patch }))
  const roomType = helpers.roomType(choice.roomTypeId)
  const twoBed = isTwoBed(roomType)
  const price = choice.roomTypeId && choice.roomClassId ? helpers.termPrice(choice.roomTypeId, choice.roomClassId) : null
  const deposit = app.notPlaced?.depositPaid ?? 0
  const options = catalog.preferenceOptions ?? {}
  const prefs = choice.preferences
  const setPref = (key) => (e) => set({ preferences: { ...prefs, [key]: e.target.value } })
  const prefsComplete = !twoBed || !choice.preferencesOn || ['region', 'semester', 'major'].every((k) => prefs[k])

  const submit = useMutation(() => api.applications.toRound2(app.id, {
    roomTypeId: choice.roomTypeId,
    roomClassId: choice.roomClassId,
    preferences: twoBed && choice.preferencesOn ? prefs : undefined,
  }), {
    invalidates: ['applications', 'home'],
    onSuccess: () => {
      notify({ type: 'success', title: 'You are in Round 2', message: t('Your deposit carries over. We notify you when the Round 2 results are published.') })
      navigate(`/student/applications/${app.id}`)
    },
    onError: (e) => notifyError(e, 'Could not move to Round 2'),
  })

  return (
    <>
      <Alert type="info" title="Round 2" className="shrink-0">
        {t('Round 2 fills free beds in rooms others keep, then empty rooms. Choose by {date}; your deposit of {amount} carries over.', { date: formatDateTime(app.notPlaced.chooseBy), amount: formatVnd(deposit) })}
      </Alert>

      <Card padding="lg" className="flex shrink-0 flex-col gap-3">
        <h2 className="text-h3 font-semibold text-fg">{t('Room type')}</h2>
        <div className="flex flex-col gap-3 lg:flex-row lg:items-stretch lg:gap-4" role="radiogroup" aria-label={t('Room type')}>
          {(catalog.roomTypes ?? []).map((rt) => {
            const from = helpers.fromPrice(rt.id)
            return (
              <OptionCard key={rt.id} name="roomType" value={rt.id} selected={choice.roomTypeId === rt.id}
                onSelect={(v) => set({ roomTypeId: v })} title={rt.name}
                price={from != null ? t('from {price}', { price: formatVnd(from) }) : null} lines={rt.description ? [rt.description] : []} />
            )
          })}
        </div>
      </Card>

      <Card padding="lg" className="flex shrink-0 flex-col gap-3">
        <h2 className="text-h3 font-semibold text-fg">{t('Room tier')}</h2>
        <div className="flex flex-col gap-3 lg:flex-row lg:items-stretch lg:gap-4" role="radiogroup" aria-label={t('Room tier')}>
          {(catalog.roomClasses ?? []).map((c) => {
            const p = choice.roomTypeId ? helpers.termPrice(choice.roomTypeId, c.id) : null
            return (
              <OptionCard key={c.id} name="roomClass" value={c.id} selected={choice.roomClassId === c.id}
                onSelect={(v) => set({ roomClassId: v })} title={c.name}
                price={p != null ? formatVnd(p) : 'Choose a Room Type'} lines={(c.furniture ?? []).map((l) => `${l.quantity} × ${typeName(l)}`)} />
            )
          })}
        </div>
      </Card>

      {twoBed && (
        <Card padding="lg" className="flex shrink-0 flex-col gap-4">
          <div className="flex items-start gap-4">
            <div className="flex min-w-0 flex-1 flex-col gap-0.5">
              <h2 className="text-h3 font-semibold text-fg">{t('Roommate preferences')}</h2>
              <p className="text-base text-fg-secondary">{t('Optional: they raise the match score; they are not guaranteed.')}</p>
            </div>
            <Switch aria-label={t('Use roommate preferences')} checked={choice.preferencesOn} onChange={(on) => set({ preferencesOn: on })} />
          </div>
          {choice.preferencesOn && (
            <div className="flex flex-col gap-3 lg:flex-row lg:items-start lg:gap-4">
              {['region', 'semester', 'major'].map((key) => (
                <Field key={key} label={key === 'region' ? 'Region' : key === 'semester' ? 'Semester' : 'Major'} className="flex-1">
                  {(id) => <Select id={id} size="lg" value={prefs[key] ?? ''} onChange={setPref(key)} options={[{ value: '', label: 'Choose…', disabled: true }, ...(options[key] ?? [])]} />}
                </Field>
              ))}
            </div>
          )}
        </Card>
      )}

      <Card padding="lg" className="flex shrink-0 flex-col gap-2">
        <div className="flex justify-between text-base"><span className="text-fg-secondary">{t('Term price')}</span><span className="font-semibold tabular">{price != null ? formatVnd(price) : '—'}</span></div>
        <div className="flex justify-between text-base"><span className="text-fg-secondary">{t('Deposit carried over')}</span><span className="tabular">{formatVnd(deposit)}</span></div>
        <div className="flex justify-between text-base"><span className="text-fg-secondary">{t('Balance to pay if placed')}</span><span className="font-semibold tabular">{price != null ? formatVnd(Math.max(0, price - deposit)) : '—'}</span></div>
        <div className="mt-2 flex justify-end gap-2">
          <Button to={`/student/applications/${app.id}`}>Back</Button>
          <Button variant="primary" disabled={!price || !prefsComplete || submit.pending} onClick={() => submit.run()}>
            {submit.pending ? t('Sending…') : t('Go to Round 2')}
          </Button>
        </div>
      </Card>
    </>
  )
}

export default function Round2Choice() {
  const { id } = useParams()
  const query = useQuery(['applications', id], ({ signal }) => api.applications.get(id, { signal }))
  const catalog = useCatalog()
  const app = query.data
  return (
    <StudentPage
      breadcrumb={[{ label: 'Application', to: '/student/applications' }, { label: id, to: `/student/applications/${id}` }, { label: 'Round 2' }]}
      title={t('Go to Round 2')}
      description={app ? [app.id, tr(app.termName)].filter(Boolean).join(' · ') : null}
    >
      {(app === undefined && query.loading) || (catalog.data === undefined && catalog.loading) ? (
        <LoadingState />
      ) : app === undefined || catalog.data === undefined ? (
        <ErrorState error={query.error ?? catalog.error} onRetry={() => { query.reload(); catalog.reload() }} />
      ) : app.status !== 'Not placed' || !app.notPlaced || new Date(app.notPlaced.chooseBy) <= new Date() ? (
        <Alert type="info" title="Round 2 is not open for this application">
          {t('Only a Not-placed application can move to Round 2, until Round 2 registration closes.')}
        </Alert>
      ) : (
        <Form app={app} catalog={catalog.data} />
      )}
    </StudentPage>
  )
}
