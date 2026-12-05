import { useCallback, useState } from 'react'
import { ArrowLeft } from 'lucide-react'
import { Navigate } from 'react-router'
import { api } from '@/api/endpoints'
import { useQuery } from '@/api/hooks'
import { useSession } from '@/app/session'
import { useMobileBar } from '@/components/layout/MobileBar'
import { StudentContainer } from '@/components/layout/StudentLayout'
import { Button } from '@/components/ui/Button'
import { Breadcrumb, Card, Divider, Note, ProgressBar, Steps } from '@/components/ui/Display'
import { ErrorState, LoadingState } from '@/components/ui/States'
import { cx } from '@/lib/cx'
import { formatVnd } from '@/lib/format'
import { t, tr, tx } from '@/i18n'

// SCR-APP-01 Application Wizard — shared shell for every step.
// The answers are kept as a draft in this browser tab until the Application is submitted.

const titles = {
  term: 'Term and eligibility',
  room: 'Room preference',
  roommate: 'Roommate',
  personal: 'Personal info',
  review: 'Review and submit',
}

export const stepPaths = {
  term: '/student/apply/term',
  room: '/student/apply/room',
  roommate: '/student/apply/roommate',
  personal: '/student/apply/personal',
  review: '/student/apply/review',
}

const DRAFT_KEY = 'campusstay-application-draft'

export const emptyDraft = {
  roomTypeId: null,
  roomClassId: null,
  roommate: { mode: 'invite', code: '', verifiedCode: null, rejected: false, checksLeft: null, preferencesOn: false, preferences: {} },
  consent: { matching: false, rules: false },
  stayTerms: 1, // stay length: the Terms the student wants to stay (1 to the maximum the eligibility answer gives)
}

function readDraft() {
  try {
    return { ...emptyDraft, ...JSON.parse(sessionStorage.getItem(DRAFT_KEY)) }
  } catch {
    return emptyDraft
  }
}

/** Whether this tab holds a started application (Home offers to continue it, QA B20). */
export function hasDraft() {
  const d = readDraft()
  return Boolean(d.roomTypeId || d.roomClassId || d.consent.matching || d.consent.rules)
}

/** Statuses that still hold the student's one Application per Term (the API's ApplicationStore.LIVE, without Draft). */
export const LIVE_APPLICATION = ['Awaiting Roommate', 'Awaiting Deposit', 'Submitted', 'Under Review', 'Approved', 'Waitlisted', 'Not placed', 'Allocated']

export function clearDraft() {
  try {
    sessionStorage.removeItem(DRAFT_KEY)
  } catch {
    // ignore
  }
}

/** Catalog of the Term being applied for: Room Types, Room Classes, prices, deposit rate, form options. */
export function useCatalog() {
  const { term } = useSession()
  return useQuery(['catalog', term?.id], ({ signal }) => api.catalog.get({ termId: term?.id }, { signal }), { enabled: Boolean(term) })
}

/** Helpers over the catalog response. */
export function catalogHelpers(catalog) {
  const roomType = (id) => catalog?.roomTypes?.find((t) => t.id === id) ?? null
  const roomClass = (id) => catalog?.roomClasses?.find((c) => c.id === id) ?? null
  const termPrice = (typeId, classId) => catalog?.prices?.find((p) => p.roomTypeId === typeId && p.roomClassId === classId)?.termPrice ?? null
  const fromPrice = (typeId) => {
    const list = (catalog?.prices ?? []).filter((p) => p.roomTypeId === typeId).map((p) => p.termPrice)
    return list.length ? Math.min(...list) : null
  }
  const breakdown = (typeId, classId) => {
    const price = termPrice(typeId, classId)
    if (price == null) return { price: null, deposit: null, balance: null }
    const deposit = Math.round(price * (catalog?.depositRate ?? 0))
    return { price, deposit, balance: price - deposit }
  }
  return { roomType, roomClass, termPrice, fromPrice, breakdown }
}

/** A Room Type with two Beds lets the student name or be matched with one roommate. */
export const isTwoBed = (roomType) => roomType?.beds === 2

export function wizardSteps(roomType) {
  return isTwoBed(roomType) ? ['term', 'room', 'roommate', 'personal', 'review'] : ['term', 'room', 'personal', 'review']
}

export function useWizard() {
  const [draft, setDraftState] = useState(readDraft)
  const catalog = useCatalog()
  const helpers = catalogHelpers(catalog.data)
  const roomType = helpers.roomType(draft.roomTypeId)
  const steps = wizardSteps(roomType)

  const setDraft = useCallback((patch) => {
    setDraftState((d) => {
      const next = typeof patch === 'function' ? patch(d) : { ...d, ...patch }
      try {
        sessionStorage.setItem(DRAFT_KEY, JSON.stringify(next))
      } catch {
        // ignore
      }
      return next
    })
  }, [])

  const next = (key) => stepPaths[steps[steps.indexOf(key) + 1]]
  const prev = (key) => stepPaths[steps[steps.indexOf(key) - 1]]
  return { draft, setDraft, catalog, helpers, roomType, steps, next, prev }
}

// Missing selections read "Not selected" (tertiary); missing prices read "—".
function SummaryRow({ label, value, empty = 'Not selected', brand }) {
  let tone = 'text-fg'
  if (value) tone = brand ? 'font-medium text-fg-brand' : 'text-fg'
  else if (brand) tone = 'font-medium text-fg-tertiary'
  else if (empty !== '—') tone = 'text-fg-tertiary'
  return (
    <div className="flex items-start justify-between gap-3 text-base">
      <span className="shrink-0 text-fg-secondary">{tx(label)}</span>
      <span className={cx('min-w-0 text-right', tone)}>{tx(value || empty)}</span>
    </div>
  )
}

export function classLabel(roomClass) {
  return roomClass ? tr(roomClass.name) : null // the price is per Room Type and tier: no surcharge percent (QA B04)
}

export function roommateLabel(draft, roomType) {
  if (!isTwoBed(roomType)) return t('Matched automatically')
  if (draft.roommate.mode === 'auto') return draft.roommate.preferencesOn ? t('Automatic · with preferences') : t('Match automatically')
  return draft.roommate.verifiedCode ? t('Invite · {code}', { code: draft.roommate.verifiedCode }) : null
}

export function SelectionSummary({ wizard }) {
  const { draft, catalog, helpers, roomType } = wizard
  const { term } = useSession()
  const { price, deposit, balance } = helpers.breakdown(draft.roomTypeId, draft.roomClassId)
  const depositRate = catalog.data?.depositRate
  return (
    <Card padding="lg" className="flex flex-col gap-3">
      <h2 className="text-h3 font-semibold text-fg">{t('Your selection')}</h2>
      <SummaryRow label="Term" value={term?.name} />
      <SummaryRow label="Room type" value={roomType?.name} />
      <SummaryRow label="Room tier" value={classLabel(helpers.roomClass(draft.roomClassId))} />
      {isTwoBed(roomType) && <SummaryRow label="Roommate" value={roommateLabel(draft, roomType)} empty="Not set" />}
      <Divider />
      <SummaryRow label="Term price per bed" value={price != null && formatVnd(price)} empty="—" />
      <SummaryRow label={depositRate != null ? t('Deposit due on submit ({rate}%)', { rate: Math.round(depositRate * 100) }) : t('Deposit due on submit')} value={deposit != null && formatVnd(deposit)} empty="—" brand />
      <SummaryRow label="Balance after allocation" value={balance != null && formatVnd(balance)} empty="—" />
      <SummaryRow label="Utility deposit before check-in" value={catalog.data?.utilityDeposit != null && formatVnd(catalog.data.utilityDeposit)} empty="—" />
      <Note>The dormitory assigns your room and bed after review. You cannot pick a specific room.</Note>
    </Card>
  )
}

/**
 * One-screen wizard frame: title and steps on top; the step content scrolls inside its column
 * if it is taller than the window; Back / Continue stay pinned under it; the summary sits on the right.
 */
export function WizardLayout({ wizard, stepKey, actions, children, leaving = false }) {
  const { term } = useSession()
  const { catalog, steps } = wizard
  const current = steps.indexOf(stepKey)
  useMobileBar(t('New application'), '/student/applications')
  // Back after submitting, or a second visit, opens the Application already sent for this Term (QA B20).
  const mine = useQuery(['applications', 'mine', 'all'], ({ signal }) => api.me.applications({ page: 1, pageSize: 50 }, { signal }))
  const sent = (mine.data?.items ?? []).find((a) => a.termName === term?.name && LIVE_APPLICATION.includes(a.status))
  // leaving: the Application was sent just now and its payment page is opening.
  if (sent && !leaving) return <Navigate to={`/student/applications/${sent.id}`} replace />
  return (
    <StudentContainer className="flex flex-col gap-3 pt-2 pb-4 lg:h-full lg:min-h-0 lg:gap-4 lg:py-6">
      <div className="flex shrink-0 flex-col gap-1 max-lg:sr-only">
        <Breadcrumb items={[{ label: 'Application', to: '/student/applications' }, { label: 'New application' }]} />
        <h1 className="text-h1 font-bold tracking-tight text-fg">{t('Dormitory application')}{term ? ` · ${term.name}` : ''}</h1>
      </div>
      <Card padding="none" className="hidden h-16 shrink-0 items-center px-5 lg:flex">
        <Steps steps={steps.map((s) => t(titles[s]))} current={current} />
      </Card>
      {/* Phone: the five step labels do not fit, so the current step and a progress bar instead. */}
      <div className="flex flex-col gap-2 lg:hidden">
        <p className="text-sm font-medium text-fg-secondary">
          {t('Step {n} of {total}', { n: current + 1, total: steps.length })} · <span className="text-fg">{t(titles[stepKey])}</span>
        </p>
        <ProgressBar value={current + 1} max={steps.length} />
      </div>
      <div className="flex flex-col gap-3 lg:min-h-0 lg:flex-1 lg:flex-row lg:items-stretch lg:gap-6">
        <div className="flex min-w-0 flex-1 flex-col gap-4">
          <div className="flex flex-col gap-4">
            {catalog.data === undefined && catalog.loading ? (
              <LoadingState />
            ) : catalog.data === undefined && catalog.error ? (
              <ErrorState error={catalog.error} onRetry={catalog.reload} title="Could not load room types and prices" />
            ) : (
              children
            )}
          </div>
          <div className="shrink-0">{actions}</div>
        </div>
        <aside className="w-full shrink-0 lg:w-90">
          <SelectionSummary wizard={wizard} />
        </aside>
      </div>
    </StudentContainer>
  )
}

/** Back (or Cancel) on the left, primary Continue on the right. */
export function WizardActions({ backLabel = 'Back', backTo, onNext, nextLabel = 'Continue', nextDisabled, showBackIcon = true }) {
  return (
    <div className="flex items-center justify-between">
      <Button size="lg" to={backTo} icon={showBackIcon ? ArrowLeft : undefined}>
        {backLabel}
      </Button>
      <Button variant="primary" size="lg" onClick={onNext} disabled={nextDisabled}>
        {nextLabel}
      </Button>
    </div>
  )
}

/** Selectable option card used for Room Type and Room Class (selected: 2 px action/primary border). */
export function OptionCard({ name, value, selected, onSelect, title, price, lines = [] }) {
  return (
    <label
      className={cx(
        'flex min-w-0 flex-1 cursor-pointer flex-col gap-1.5 self-stretch rounded-lg transition-colors',
        selected ? 'border-2 border-primary bg-brand-subtle p-3.75' : 'border border-line bg-surface p-4 hover:border-line-strong',
      )}
    >
      <span className="flex items-start gap-2">
        <span className="flex h-6 w-4 shrink-0 items-center">
          <input
            type="radio"
            name={name}
            value={value}
            checked={selected}
            onChange={() => onSelect(value)}
            className="size-4 appearance-none rounded-full border border-line-strong bg-surface checked:border-[5px] checked:border-primary"
          />
        </span>
        <span className="text-h3 font-semibold whitespace-pre text-fg">{tx(title)}</span>
      </span>
      {price && <span className="text-base font-medium text-fg">{tx(price)}</span>}
      {lines.map((line) => (
        <span key={line} className="text-sm text-fg-secondary">
          {tx(line)}
        </span>
      ))}
    </label>
  )
}
