import { useEffect, useRef, useState } from 'react'
import { useSearchParams } from 'react-router'
import {
  Bed,
  CalendarClock,
  BellRing,
  Check,
  CircleCheck,
  CircleX,
  ClipboardList,
  Clock,
  KeyRound,
  LogIn,
  Search,
  Send,
  UserX,
  Zap,
} from 'lucide-react'
import { api } from '@/api/endpoints'
import { useMutation, useQuery } from '@/api/hooks'
import { useScopeQuery, useSession } from '@/app/session'
import { useToast } from '@/app/toast'
import { PageHeader } from '@/components/layout/BackOfficeLayout'
import { Button } from '@/components/ui/Button'
import { Alert, Avatar, Card, ProgressBar } from '@/components/ui/Display'
import { Field, FilePicker, SearchInput, Textarea } from '@/components/ui/Field'
import { Modal } from '@/components/ui/Overlay'
import { EmptyBlock, ErrorState, LoadingState, QueryState } from '@/components/ui/States'
import { Tag } from '@/components/ui/Tag'
import { Segmented } from '@/components/ui/Tabs'
import { InfoTip } from '@/components/ui/Tooltip'
import { cx } from '@/lib/cx'
import { formatDate, formatDateTime, formatNumber, formatTime, formatVnd, toDateInput } from '@/lib/format'
import { t, tr } from '@/i18n'
import { DatePicker } from '@/components/ui/date-time'

// SCR-REQ-11 Check-in Desk (Figma 60:3026)
// GET /check-in/today?termId&block → { date, block, expected, checkedIn, waiting, blocked, recent: [{ name, bed, at }] }
// GET /check-in/lookup?termId&q → { student: { name, studentCode, room, bed, block, floor,
//   status: 'ready'|'blocked'|'checked-in'|'not-allocated', checks: [{ label, passed }], owes: { balance, utilityDeposit } | null,
//   checkedInAt } | null } (nothing is handed over at the desk: the student enters with the door code)
// POST /check-in { studentCode, items, note } → { checkedInAt }
// POST /late-check-ins (multipart) studentCode, reason, requestedFor (YYYY-MM-DD), termId?, evidence? → { id }
//   — for a student whose check-in window closed; a Manager decides it in Decisions › Late check-in

const statusTag = {
  ready: <Tag tone="success">Ready to check in</Tag>,
  blocked: <Tag tone="error">Check-in blocked</Tag>,
  'checked-in': <Tag tone="info">Checked in</Tag>,
  'not-allocated': <Tag tone="neutral">No bed yet</Tag>,
}

/** Visual green/red status tile for each check-in eligibility prerequisite. */
function EligibilityCheckTile({ ok, label, hint }) {
  const Glyph = ok ? CircleCheck : CircleX
  return (
    <div
      className={cx(
        'flex items-center gap-3 rounded-xl border px-3.5 py-3 transition-colors',
        ok ? 'border-success/20 bg-success-bg text-success-fg' : 'border-error/20 bg-error-bg text-error-fg',
      )}
    >
      <span
        className={cx(
          'flex size-8 shrink-0 items-center justify-center rounded-lg',
          ok ? 'bg-success text-white' : 'bg-error text-white',
        )}
      >
        <Glyph size={17} aria-hidden="true" />
      </span>
      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
        <span className="text-sm leading-snug font-semibold text-fg">{tr(label)}</span>
        {!ok && hint && <span className="text-xs leading-snug font-normal text-fg-secondary">{tr(hint)}</span>}
      </span>
    </div>
  )
}

function LateCheckInModal({ person, termId, period, onClose }) {
  const { notify } = useToast()
  const today = toDateInput(new Date())
  const [requestedFor, setRequestedFor] = useState(today)
  const [reason, setReason] = useState('')
  const [file, setFile] = useState(null)
  const checkInStart = period?.checkInStart
  const checkInEnd = period?.checkInEnd
  const latestAllowed = checkInEnd
    ? (() => {
      const dt = new Date(`${checkInEnd}T00:00:00Z`)
      dt.setUTCDate(dt.getUTCDate() + 14)
      return dt.toISOString().slice(0, 10)
    })()
    : null
  const exceedsAllowed = Boolean(requestedFor && latestAllowed && requestedFor > latestAllowed)
  const withinAllowedLate = Boolean(requestedFor && checkInEnd && requestedFor > checkInEnd && (!latestAllowed || requestedFor <= latestAllowed))
  const record = useMutation(
    () => {
      const data = new FormData()
      data.set('studentCode', person.studentCode)
      data.set('reason', reason.trim())
      data.set('requestedFor', requestedFor)
      if (termId) data.set('termId', termId)
      if (file) data.set('evidence', file)
      return api.desk.recordLateCheckIn(data)
    },
    {
      invalidates: ['approvals', 'dashboard', 'check-in', 'late-check-ins'],
      onSuccess: () => {
        notify({ title: 'Late check-in recorded', message: t('{name} arrives on {date}. A manager decides it in Decisions › Late check-in.', { name: person.name, date: formatDate(requestedFor) }) })
        onClose()
      },
      onError: () => { },
    },
  )

  return (
    <Modal
      open
      onClose={onClose}
      title="Record late check-in"
      description={`${person.name} · ${person.studentCode} · ${t('{room} · Bed {bed}', { room: person.room, bed: person.bed })}`}
      footer={
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="primary" icon={Check} disabled={!reason.trim() || !requestedFor || record.pending} onClick={() => record.run()}>
            {record.pending ? t('Recording…') : t('Record late check-in')}
          </Button>
        </>
      }
    >
      {record.error && <p className="rounded-md bg-error-bg px-3 py-2 text-base text-error-fg">{record.error.message}</p>}
      <Field
        label="Arrives on"
        required
        helper={
          checkInStart && checkInEnd
            ? `Đợt nhận phòng: ${formatDate(checkInStart)} – ${formatDate(checkInEnd)}${latestAllowed ? ` · Hạn gia hạn chuẩn tối đa (2 tuần): ${formatDate(latestAllowed)}` : ''}`
            : undefined
        }
      >
        {(id) => <DatePicker id={id} clearable minDate={today} maxDate={latestAllowed ?? undefined} value={requestedFor} onChange={setRequestedFor} />}
      </Field>
      {exceedsAllowed && (
        <Alert type="warning" title="Past the allowed late check-in period">
          Quá hạn tối đa ({formatDate(latestAllowed)}): vẫn được nhận phòng nhưng <strong>điện nước tính từ ngày đầu đợt ({formatDate(checkInStart)})</strong>.
        </Alert>
      )}
      {withinAllowedLate && (
        <Alert type="info" title="Within the allowed extension">
          Trong hạn {formatDate(latestAllowed)}: điện nước tính từ lúc chốt biên bản kiểm kê.
        </Alert>
      )}
      <Field label="Reason" required hint={`${reason.length}/500`}>
        {(id) => <Textarea id={id} rows={3} maxLength={500} value={reason} onChange={(e) => setReason(e.target.value)} placeholder="Why the student arrives after the check-in window" />}
      </Field>
      <FilePicker file={file} onChange={setFile} accept="image/jpeg,image/png,application/pdf" placeholder="Attach evidence (JPEG, PNG or PDF, optional)" />
    </Modal>
  )
}

/** Whole days from today (campus date) to a YYYY-MM-DD day; negative once it has passed. */
function daysUntil(day) {
  if (!day) return null
  const [y, m, d] = day.split('-').map(Number)
  const [ty, tm, td] = toDateInput(new Date()).split('-').map(Number)
  return Math.round((Date.UTC(y, m - 1, d) - Date.UTC(ty, tm - 1, td)) / 86_400_000)
}

/** The standard reminder, as the student reads it (NTF template CHECK_IN_REPORT_REMINDER). */
function standardReminder(period, room, one) {
  const start = period.checkInStart ? formatDate(period.checkInStart) : '—'
  const end = period.checkInEnd ? formatDate(period.checkInEnd) : '—'
  const term = period.termName ?? ''
  const targetRoom = room ?? t('(the student’s Room)')
  const owing = one ? [one.owes?.balance, one.owes?.utilityDeposit].filter((v) => v > 0).length : 0
  if (one?.lateStatus) {
    const lateDay = one.lateDeadline ? formatDate(one.lateDeadline) : one.lateRequestedFor ? formatDate(one.lateRequestedFor) : end
    if (owing > 0) {
      return `Thông báo nhận phòng muộn ${term} (hạn nhận phòng đến ngày ${lateDay}): Bạn vui lòng hoàn tất thanh toán tiền phòng còn lại / cọc điện nước cho phòng ${targetRoom} để nhận mã cửa và thực hiện các thủ tục biên bản kiểm kê nhận phòng khi đến KTX.`
    }
    return `Thông báo nhận phòng muộn ${term} (hạn nhận phòng đến ngày ${lateDay}): Khi đến KTX, hãy mở Phòng của tôi › Kiểm kê nhận phòng của phòng ${targetRoom} để nhận mã cửa, kiểm tra đối chiếu tình trạng phòng & chỉ số công tơ với biên bản kiểm tra trước đó rồi nộp trước hạn ${lateDay}.`
  }
  if (owing > 0) {
    return `Đợt nhận phòng ${term} từ ngày ${start} đến hết ngày ${end}. Bạn vui lòng hoàn tất thanh toán tiền phòng còn lại / cọc điện nước cho phòng ${targetRoom} để nhận mã cửa và tiến hành làm biên bản kiểm kê nhận phòng.`
  }
  if (one && !one.handoverId && one.handoverStatus !== 'Draft') {
    return `Đợt nhận phòng ${term} từ ngày ${start} đến hết ngày ${end}. Hãy mở Phòng của tôi › Kiểm kê nhận phòng của phòng ${targetRoom} để bắt đầu nhận mã cửa, khai tình trạng từng món và chỉ số công tơ rồi nộp trước ngày ${end}.`
  }
  return t(
    'The check-in period of {term} runs from {start} to {end}. Open My Room › Check-in inventory for Room {room}, answer every item and enter the meters, then submit. If nothing is filed by the end of {end}, the Room’s inspection by Staff (report 1) becomes your final report and Utility counts from when you received the door code.',
    {
      term,
      start,
      end,
      room: targetRoom,
    },
  )
}

/**
 * Staff do not confirm a check-in: the student's inventory does (report 1 once the period is over). The desk reminds
 * students who have not filed it: one (students = [person]) or every one of the Blocks still to file (students = null).
 */
function ReminderModal({ students, recipientCount, period, scope, onReminded, onClose }) {
  const { notify, notifyError } = useToast()
  const [mode, setMode] = useState('standard')
  const one = students?.length === 1 ? students[0] : null
  const preset = standardReminder(period, one?.room, one)
  const [text, setText] = useState(preset)
  const send = useMutation(
    () =>
      api.desk.checkInReminders({
        termId: scope.termId,
        block: scope.block,
        studentCodes: students ? students.map((s) => s.studentCode) : undefined,
        message: mode === 'custom' ? text.trim() : undefined,
      }),
    {
      invalidates: ['check-in'],
      onSuccess: (r) => {
        onReminded?.(students ? students.map((s) => s.studentCode).filter(Boolean) : null)
        notify({
          title: t('Reminder sent'),
          message: r.skipped
            ? t('{n} students reminded; {s} have nothing to file now.', { n: formatNumber(r.sent), s: formatNumber(r.skipped) })
            : t('{n} students reminded in the app.', { n: formatNumber(r.sent) }),
        })
        onClose()
      },
      onError: (e) => notifyError(e, 'Could not send the reminder'),
    },
  )
  return (
    <Modal
      open
      onClose={onClose}
      width={620}
      title="Remind to file the check-in inventory"
      description={
        one
          ? `${one.name} · ${one.studentCode}${one.room ? ` · ${one.room}` : ''}`
          : 'Tất cả sinh viên chưa nộp biên bản kiểm kê, chờ bắt đầu kiểm kê, nhận phòng muộn hoặc chưa hoàn tất thanh toán để nhận phòng.'
      }
      footer={
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="primary" icon={Send} disabled={send.pending || (mode === 'custom' && !text.trim())} onClick={() => send.run()}>
            {send.pending ? t('Sending…') : one ? t('Send reminder') : recipientCount != null ? `${t('Send to everyone')} (${formatNumber(recipientCount)})` : t('Send to everyone')}
          </Button>
        </>
      }
    >
      <Segmented
        fullWidth
        value={mode}
        onChange={setMode}
        options={[
          { value: 'standard', label: 'Standard reminder' },
          { value: 'custom', label: 'Write my own' },
        ]}
      />
      {mode === 'standard' ? (
        <div className="flex min-h-42 flex-col gap-2 rounded-lg border border-line bg-subtle/60 p-4">
          <span className="text-xs font-semibold tracking-wider text-fg-tertiary uppercase">{t('The student reads')}</span>
          <p className="text-sm leading-relaxed text-fg">{preset}</p>
        </div>
      ) : (
        <Field label="Message" required hint={`${text.length}/1000`}>
          {(id) => (
            <Textarea
              id={id}
              rows={6}
              maxLength={1000}
              placeholder={t('Write the reminder message for students…')}
              value={text}
              onChange={(e) => setText(e.target.value)}
            />
          )}
        </Field>
      )}
      <p className="text-xs leading-relaxed text-fg-secondary">{t('Sent as an in-app notification and a push to the phone. It opens My Room › Check-in inventory.')}</p>
    </Modal>
  )
}

/** The Term's check-in period (set by the Admin) and how long the student has left to file. */
function CheckInPeriod({ period, filed, onRemind, remindLabel, onRecordLate }) {
  const left = daysUntil(period.checkInEnd)
  const toStart = daysUntil(period.checkInStart)
  const state =
    period.checkInEnd == null
      ? null
      : left < 0
        ? { tone: 'neutral', label: t('Period over') }
        : toStart > 0
          ? { tone: 'info', label: t('Opens in {n} days', { n: toStart }) }
          : left === 0
            ? { tone: 'error', label: t('Last day today') }
            : { tone: left <= 2 ? 'warning' : 'success', label: t('{n} days left', { n: left }) }
  return (
    <section className="flex flex-col gap-3 rounded-xl border border-line p-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex items-start gap-2.5">
          <CalendarClock size={18} aria-hidden="true" className="mt-0.5 shrink-0 text-fg-brand" />
          <div className="flex flex-col gap-0.5">
            <p className="text-base font-semibold text-fg">{t('Check-in period')}</p>
            <p className="text-sm text-fg-secondary">
              {period.checkInStart && period.checkInEnd
                ? t('From {start} to the end of {end} (set by the Admin with the Term).', {
                  start: formatDate(period.checkInStart),
                  end: formatDate(period.checkInEnd),
                })
                : t('The Term has no check-in days.')}
            </p>
          </div>
        </div>
        {state && <Tag tone={state.tone}>{state.label}</Tag>}
      </div>
      <p className="text-sm text-fg-secondary">
        {filed
          ? t('The student has filed the check-in inventory: nothing to remind.')
          : t('Staff do not confirm the check-in: the student files the inventory in the app. If nothing is filed by the end of the period, report 1 becomes the final report and Utility counts from when the door code was received.')}
      </p>
      {(onRemind || onRecordLate) && (
        <div className="flex flex-wrap items-center gap-2">
          {onRemind && (
            <Button icon={BellRing} onClick={onRemind}>
              {remindLabel ?? t('Remind to file the inventory')}
            </Button>
          )}
          {onRecordLate && (
            <Button icon={CalendarClock} onClick={onRecordLate}>
              Ghi nhận nhận phòng muộn
            </Button>
          )}
        </div>
      )}
    </section>
  )
}

function StudentPanel({ person, period, scope, onReminded }) {
  const { term } = useSession()
  const [late, setLate] = useState(false)
  const [remind, setRemind] = useState(false)
  const termId = scope.termId
  const { notify, notifyError } = useToast()
  // An approved late check-in waits for the arrival day (user decision 02/12/2026); Staff open it when the student
  // turns up earlier.
  const arrived = useMutation(() => api.desk.lateArrival({ termId, studentCode: person.studentCode }), {
    invalidates: ['check-in', 'late-check-ins', 'handovers'],
    onSuccess: () => notify({ title: t('{name} can receive the Room now', { name: person.name }), message: 'The door code and the check-in inventory are open on the student app.' }),
    onError: (e) => notifyError(e, 'Could not open the check-in'),
  })

  const owing = [person.owes?.balance, person.owes?.utilityDeposit].filter((v) => v > 0).length
  const hStatus = person.handoverStatus
  const hasActiveHandover = Boolean(person.handoverId) || hStatus === 'Draft' || hStatus === 'Submitted' || hStatus === 'Verifying'
  const inRoomWithReport = person.status !== 'checked-in' && owing === 0 && hasActiveHandover
  const continuingResident = person.status !== 'checked-in' && owing === 0 && !hasActiveHandover && Boolean(person.doorCodeReleased)
  const awaitingStartInventory =
    person.status === 'blocked' && owing === 0 && !inRoomWithReport && (person.checks ?? []).some((c) => !c.passed && /inventory/i.test(c.label))
  // C-23: the checks are Bed allocated, Balance paid, Utility Deposit paid and the check-in window (passed while
  // a late check-in is approved). A failed check the unpaid amounts do not explain is the window; after the
  // Term's checkInEnd it has closed (before checkInStart it has not opened yet).
  const windowClosed =
    person.status === 'blocked' &&
    !inRoomWithReport &&
    !awaitingStartInventory &&
    (person.checks ?? []).filter((c) => !c.passed).length > owing &&
    Boolean(term?.checkInEnd) &&
    toDateInput(new Date()) > term.checkInEnd

  const headerBadge =
    person.status === 'checked-in' || hStatus === 'Final' ? (
      <Tag tone="success">{t('Checked in · Utility counting')}</Tag>
    ) : person.status === 'late' ? (
      <Tag tone="info">{t('Late check-in · arrives {date}', { date: formatDate(person.lateArrivalOn) })}</Tag>
    ) : inRoomWithReport ? (
      hStatus === 'Submitted' ? (
        <Tag tone="info">{t('Inventory submitted · Awaiting Staff review')}</Tag>
      ) : hStatus === 'Verifying' ? (
        <Tag tone="warning">{t('Room visit · Awaiting Final report')}</Tag>
      ) : (
        <Tag tone="warning">{t('In room · Filing inventory')}</Tag>
      )
    ) : continuingResident ? (
      <Tag tone="success">{t('Continuing resident · Door code active')}</Tag>
    ) : person.lateStatus === 'Approved' ? (
      <Tag tone="info">{person.lateDeadline ? `Nhận phòng muộn · Hạn ${formatDate(person.lateDeadline)}` : 'Đã duyệt nhận phòng muộn'}</Tag>
    ) : person.lateStatus === 'Pending' ? (
      <Tag tone="warning">Chờ duyệt nhận phòng muộn</Tag>
    ) : awaitingStartInventory ? (
      <Tag tone="warning">{t('Awaiting room inventory')}</Tag>
    ) : (
      statusTag[person.status]
    )
  // Filed = submitted, being checked in the Room or final: nothing left for the student to do.
  const filed = person.status === 'checked-in' || ['Submitted', 'Verifying', 'Final'].includes(hStatus)
  const hasLateWindow = person.lateStatus === 'Approved' || person.lateStatus === 'Pending'
  const canRemind =
    !filed &&
    !continuingResident &&
    person.status !== 'not-allocated' &&
    (hStatus === 'Draft' || owing > 0 || awaitingStartInventory || !person.doorCodeReleased || hasLateWindow) &&
    ((period.checkInEnd != null && daysUntil(period.checkInEnd) >= 0) || hasLateWindow)

  return (
    <Card padding="none" className="flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden">
      {/* 1. Pinned Student Identity Header */}
      <div className="flex shrink-0 flex-wrap items-center justify-between gap-4 border-b border-line bg-surface px-6 py-4">
        <div className="flex min-w-0 items-center gap-3.5">
          <Avatar name={person.name} size={48} />
          <div className="flex min-w-0 flex-col gap-1">
            <div className="flex flex-wrap items-center gap-2.5">
              <h2 className="truncate text-h2 font-semibold text-fg">{person.name}</h2>
              <span className="rounded-md bg-subtle px-2 py-0.5 font-mono text-sm font-semibold text-fg-secondary">
                {person.studentCode}
              </span>
            </div>
            {person.room && (
              <div className="flex flex-wrap items-center gap-2 text-sm text-fg-secondary">
                <span className="inline-flex items-center gap-1.5 rounded-md bg-brand-subtle px-2.5 py-0.5 font-semibold text-fg-brand">
                  <Bed size={14} aria-hidden="true" />
                  {t('{room} · Bed {bed}', { room: person.room, bed: person.bed })}
                </span>
                <span>
                  {[person.block && tr(person.block), person.floor != null && t('Floor {n}', { n: person.floor })]
                    .filter(Boolean)
                    .join(' · ')}
                </span>
              </div>
            )}
          </div>
        </div>
        <div className="shrink-0">{headerBadge}</div>
      </div>

      {/* 2. Scrollable Body: Visual Eligibility Checks & Large Hit-Target Asset Handover */}
      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-6 py-5">
        {person.status === 'not-allocated' ? (
          <Alert type="warning" title="No room and bed for this term yet">
            {t('This student has no confirmed allocation. Check-in opens after the assignment is committed and the balance is paid.')}
          </Alert>
        ) : (
          <section className="flex flex-col gap-2.5">
            <div className="flex items-center justify-between gap-2">
              <span className="text-xs font-semibold text-fg-tertiary">
                {t('Eligibility checks')}
              </span>
              <span className="text-xs font-medium text-fg-secondary">
                {t('{n} of {total} passed', {
                  n: (person.checks ?? []).filter((c) => c.passed).length,
                  total: (person.checks ?? []).length,
                })}
              </span>
            </div>
            <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
              {(person.checks ?? []).map((c) => (
                <EligibilityCheckTile key={c.label} ok={c.passed} label={c.label} hint={c.hint} />
              ))}
            </div>
          </section>
        )}

        {person.lateStatus && (() => {
          const checkInStart = period.checkInStart ?? term?.checkInStart
          const checkInEnd = period.checkInEnd ?? term?.checkInEnd
          const latestAllowed = checkInEnd
            ? (() => {
              const dt = new Date(`${checkInEnd}T00:00:00Z`)
              dt.setUTCDate(dt.getUTCDate() + 14)
              return dt.toISOString().slice(0, 10)
            })()
            : null
          const targetLateDay = person.lateDeadline ?? person.lateRequestedFor
          const exceedsAllowed = Boolean(targetLateDay && latestAllowed && targetLateDay > latestAllowed)
          return (
            <Alert
              type={exceedsAllowed ? 'warning' : person.lateStatus === 'Approved' ? 'info' : person.lateStatus === 'Pending' ? 'warning' : 'error'}
              action={
                person.status === 'late' ? (
                  <Button
                    variant="primary"
                    icon={LogIn}
                    tip="The student is at the desk before their day: their door code and check-in inventory open now."
                    disabled={arrived.pending}
                    onClick={() => arrived.run()}
                  >
                    Student arrived
                  </Button>
                ) : undefined
              }
              title={
                exceedsAllowed
                  ? `Nhận phòng muộn · Quá hạn (${formatDate(targetLateDay)})`
                  : person.lateStatus === 'Approved'
                    ? `Đã duyệt nhận phòng muộn${person.lateDeadline ? ` · Hạn ${formatDate(person.lateDeadline)}` : ''}`
                    : person.lateStatus === 'Pending'
                      ? `Chờ duyệt nhận phòng muộn${person.lateRequestedFor ? ` · Xin đến ${formatDate(person.lateRequestedFor)}` : ''}`
                      : 'Đơn nhận phòng muộn bị từ chối'
              }
            >
              <div className="flex flex-col gap-1">
                {person.lateReason && (
                  <p>
                    <span className="font-medium text-fg">Lý do:</span> {person.lateReason}
                  </p>
                )}
                {exceedsAllowed ? (
                  <p className="text-warning-fg">
                    <strong>Điện nước:</strong> Tính từ ngày đầu nhận phòng (<strong>{formatDate(checkInStart)}</strong>) do quá hạn gia hạn {formatDate(latestAllowed)}.
                  </p>
                ) : (
                  <p>
                    <strong>Điện nước:</strong> Tính từ lúc chốt biên bản kiểm kê (quá {formatDate(latestAllowed)} sẽ tính từ {formatDate(checkInStart)}).
                  </p>
                )}
              </div>
            </Alert>
          )
        })()}

        {windowClosed && (
          <Alert
            type="warning"
            title={t('Check-in window closed on {date}', { date: formatDate(term.checkInEnd) })}
            action={
              <Button tip="For a student who cannot come on the check-in day: record the reason and the planned date. A manager decides." icon={CalendarClock} onClick={() => setLate(true)}>
                Record late check-in
              </Button>
            }
          >
            {t('Record when {name} will arrive. Once a manager approves it, check-in opens here until the approved day.', { name: person.name })}
          </Alert>
        )}
        {late && <LateCheckInModal person={person} termId={termId ?? term?.id} period={period} onClose={() => setLate(false)} />}

        {person.status === 'blocked' && owing > 0 && (
          <Alert type="error" title="Check-in blocked">
            {t('{name} ({code}) still owes {what}. Ask the student to pay before check-in.', {
              name: person.name,
              code: person.studentCode,
              what: [
                person.owes?.balance ? t('the balance of {amount}', { amount: formatVnd(person.owes.balance) }) : null,
                person.owes?.utilityDeposit ? t('the utility deposit of {amount}', { amount: formatVnd(person.owes.utilityDeposit) }) : null,
              ].filter(Boolean).join(t(' and ')),
            })}
          </Alert>
        )}

        {inRoomWithReport && (
          <Alert
            type={hStatus === 'Submitted' ? 'info' : 'warning'}
            title={
              hStatus === 'Submitted'
                ? t('Student entered the room and submitted the check-in inventory — awaiting Staff approval')
                : hStatus === 'Verifying'
                  ? t('Student entered the room — awaiting in-room inspection Final report')
                  : t('Student received the door code and is filing the check-in inventory in the room')
            }
            action={
              person.handoverId ? (
                <Button
                  variant="primary"
                  icon={ClipboardList}
                  to={`/staff/check-in/inventories?id=${person.handoverId}&status=${hStatus ?? 'Submitted'}`}
                >
                  {t('Open check-in inventory')}
                </Button>
              ) : null
            }
          >
            <div className="flex flex-col gap-1.5">
              <p>
                {t(
                  'Door code received{when}{code}. Official check-in for utility billing has NOT started yet — check-in is only recorded once the inventory has a Final report or is confirmed by Staff.',
                  {
                    when: person.doorCodeReleasedAt ? ` (${formatDateTime(person.doorCodeReleasedAt)})` : '',
                    code: person.handoverId ? ` · ${person.handoverId}` : '',
                  },
                )}
              </p>
              {(person.electricity != null || person.water != null) && (
                <p className="inline-flex flex-wrap items-center gap-2 font-medium text-fg">
                  <Zap size={14} aria-hidden="true" className="text-fg-brand" />
                  {t('Readings in report: Electricity {e} kWh · Water {w} m³ (will become utility baseline once approved)', {
                    e: person.electricity != null ? formatNumber(person.electricity) : '—',
                    w: person.water != null ? formatNumber(person.water) : '—',
                  })}
                </p>
              )}
            </div>
          </Alert>
        )}

        {awaitingStartInventory && (
          <Alert type="info" title={t('Paid and eligible — waiting for student to receive door code & start inventory')}>
            {t(
              'The student has not started the check-in inventory yet. When they arrive at the room and press Start check-in inventory on the app, they receive the door code to enter and file the report. Official check-in and utility billing start once the report is finalized.',
            )}
          </Alert>
        )}

        {continuingResident && (
          <Alert type="success" title="Continuing resident on the same Bed · Door code active">
            Sinh viên gia hạn ở tiếp trên cùng giường của học kỳ trước nên không cần lập lại biên bản kiểm kê nhận phòng. Mã cửa phòng đã được cấp{person.doorCodeReleasedAt ? ` (${formatDateTime(person.doorCodeReleasedAt)})` : ''}.
          </Alert>
        )}

        {person.status === 'checked-in' && (
          <Alert
            type="success"
            title={t('Officially checked in at {time} · Utility billing active', { time: formatDateTime(person.checkedInAt) })}
            action={
              person.handoverId ? (
                <Button size="sm" icon={ClipboardList} to={`/staff/check-in/inventories?id=${person.handoverId}&status=Final`}>
                  {t('View final inventory')}
                </Button>
              ) : null
            }
          >
            <div className="flex flex-col gap-1">
              <p>{t('The student enters with the door code in their app.')}</p>
              <p className="font-medium text-fg">
                {t('Utility billing started from: {from}', {
                  from: formatDateTime(person.utilityFrom ?? person.checkedInAt),
                })}
                {person.handoverId ? ` · ${person.handoverId}${person.handoverSource ? ` (${tr(person.handoverSource)})` : ''}` : ''}
              </p>
              {(person.electricity != null || person.water != null) && (
                <p className="text-xs text-fg-secondary">
                  {t('Recorded baseline for check-out comparison: Electricity {e} kWh · Water {w} m³', {
                    e: person.electricity != null ? formatNumber(person.electricity) : '—',
                    w: person.water != null ? formatNumber(person.water) : '—',
                  })}
                </p>
              )}
            </div>
          </Alert>
        )}

        {person.status !== 'not-allocated' && (
          <CheckInPeriod
            period={period}
            filed={filed}
            onRemind={canRemind ? () => setRemind(true) : null}
            onRecordLate={!filed && !continuingResident && !person.lateStatus && !windowClosed ? () => setLate(true) : null}
            remindLabel={
              hasLateWindow && owing > 0
                ? 'Nhắc nhận phòng muộn & hoàn tất thanh toán'
                : hasLateWindow
                  ? 'Gửi thông báo thủ tục nhận phòng muộn'
                  : owing > 0
                    ? 'Nhắc thanh toán & làm biên bản nhận phòng'
                    : awaitingStartInventory
                      ? 'Nhắc bắt đầu làm biên bản kiểm kê'
                      : t('Remind to file the inventory')
            }
          />
        )}
        {remind && <ReminderModal students={[person]} period={period} scope={scope} onReminded={onReminded} onClose={() => setRemind(false)} />}
      </div>
    </Card>
  )
}

const sideTitles = {
  recent: 'Checked in (finalized)',
  inProgress: 'In room · Inventory in progress',
  draft: 'Chưa nộp biên bản (được nhắc nhở)',
  waiting: 'Awaiting room inventory',
  blocked: 'Blocked (unpaid)',
  late: 'Nhận phòng muộn (ngoại lệ)',
}
const sideEmpty = {
  recent: 'No check-ins yet today.',
  inProgress: 'No student is currently filing or awaiting inventory review.',
  draft: 'Không còn sinh viên nào chưa nộp biên bản kiểm kê.',
  waiting: 'No student is waiting to start the inventory.',
  blocked: 'Nobody is blocked.',
  late: 'Chưa có sinh viên nào đăng ký nhận phòng muộn.',
}

function sideStudentBadge(r, side, latestAllowed) {
  const targetDay = r.lateDeadline ?? r.lateRequestedFor
  const overTimeline = Boolean(targetDay && latestAllowed && targetDay > latestAllowed)
  if (side === 'late') {
    if (overTimeline) {
      return (
        <Tag tone="error">
          {`Quá hạn (${formatDate(targetDay)})`}
        </Tag>
      )
    }
    if (r.lateStatus === 'Approved' && r.lateArrivalOn) {
      return <Tag tone="info">{t('Arrives {date}', { date: formatDate(r.lateArrivalOn) })}</Tag>
    }
    if (r.lateStatus === 'Approved') {
      return (
        <Tag tone={r.unpaid ? 'warning' : 'info'}>
          {r.lateDeadline ? `Trong hạn · ${formatDate(r.lateDeadline)}` : 'Đã duyệt đến muộn'}
          {r.unpaid ? ' · Chưa thanh toán' : ''}
        </Tag>
      )
    }
    if (r.lateStatus === 'Pending') {
      return (
        <Tag tone="warning">
          {r.lateRequestedFor ? `Chờ duyệt · ${formatDate(r.lateRequestedFor)}` : 'Chờ Quản lý duyệt'}
        </Tag>
      )
    }
    if (r.lateStatus === 'Rejected') {
      return <Tag tone="error">Từ chối đến muộn</Tag>
    }
  }
  if (side === 'draft') {
    if (r.lateStatus) {
      return (
        <Tag tone={r.reminded ? 'info' : 'warning'}>
          {r.reminded
            ? 'Đã nhắc · Nhận phòng muộn'
            : r.unpaid
              ? 'Đến muộn · Chưa thanh toán'
              : r.lateDeadline
                ? `Đến muộn · Hạn ${formatDate(r.lateDeadline)}`
                : 'Nhận phòng muộn'}
        </Tag>
      )
    }
    if (r.remindKind === 'blocked') {
      return (
        <Tag tone={r.reminded ? 'info' : 'error'}>
          {r.reminded ? 'Đã nhắc · Chưa thanh toán' : t('Unpaid')}
        </Tag>
      )
    }
    if (r.remindKind === 'waiting') {
      return (
        <Tag tone={r.reminded ? 'info' : 'neutral'}>
          {r.reminded ? 'Đã nhắc · Chờ bắt đầu' : t('Not started')}
        </Tag>
      )
    }
    return (
      <Tag tone={r.reminded ? 'info' : 'warning'}>
        {r.reminded ? 'Đã nhắc · Chưa nộp' : t('Filing draft')}
      </Tag>
    )
  }
  if (r.handoverStatus === 'Draft') return <Tag tone="warning">{t('Filing draft')}</Tag>
  if (r.handoverStatus === 'Submitted') return <Tag tone="info">{t('Awaiting review')}</Tag>
  if (r.handoverStatus === 'Verifying') return <Tag tone="warning">{t('Room visit')}</Tag>
  if (r.handoverStatus === 'Final' || side === 'recent') return <Tag tone="success">{t('Final · Utility active')}</Tag>
  if (side === 'inProgress' && r.doorCodeReleased) return <Tag tone="warning">{t('Door code received')}</Tag>
  if (side === 'waiting') return <Tag tone="neutral">{t('Not started')}</Tag>
  if (side === 'blocked') return <Tag tone="error">{t('Unpaid')}</Tag>
  return null
}

/** Shared row item for both the desk sidebar list and its "View all" modal. */
function SideStudentRow({ r, side, active, onSelect, latestAllowed }) {
  return (
    <li>
      <button
        type="button"
        onClick={() => r.studentCode && onSelect(r.studentCode)}
        disabled={!r.studentCode}
        className={cx(
          'flex w-full flex-wrap items-center gap-x-2.5 gap-y-1 rounded-lg px-3 py-2 text-left transition-colors',
          active ? 'bg-brand-subtle' : 'bg-subtle/40 hover:bg-subtle',
        )}
      >
        {side === 'draft' ? (
          <BellRing size={15} aria-hidden="true" className={cx('shrink-0', r.reminded ? 'text-fg-brand' : 'text-warning-fg')} />
        ) : side === 'late' ? (
          <CalendarClock size={15} aria-hidden="true" className="shrink-0 text-warning-fg" />
        ) : side === 'inProgress' ? (
          <KeyRound size={15} aria-hidden="true" className="shrink-0 text-warning-fg" />
        ) : (
          <Clock size={15} aria-hidden="true" className={cx('shrink-0', side === 'blocked' ? 'text-error-fg' : 'text-fg-brand')} />
        )}
        <span className="flex min-w-40 flex-1 flex-col gap-0.5">
          <span className="truncate text-sm font-medium text-fg">{r.name}</span>
          <span className="truncate text-xs text-fg-secondary">{[r.studentCode, r.bed, r.handoverId].filter(Boolean).join(' · ')}</span>
        </span>
        <div className="ml-auto flex shrink-0 flex-col items-end gap-1">
          {sideStudentBadge(r, side, latestAllowed)}
          {r.at && <span className="text-xs text-fg-tertiary tabular">{formatTime(r.at)}</span>}
        </div>
      </button>
    </li>
  )
}

/** A count of the desk's side panel; a click lists its students below. */
function SideTile({ label, value, tone, active, onClick, className }) {
  return (
    <button
      type="button"
      aria-pressed={active}
      onClick={onClick}
      className={cx(
        'flex flex-col items-start justify-between gap-1 rounded-lg px-2.5 py-2 text-left ring-primary transition-colors',
        tone === 'error'
          ? 'bg-error-bg/60 hover:bg-error-bg'
          : tone === 'warning'
            ? 'bg-warning-bg/60 hover:bg-warning-bg'
            : tone === 'info'
              ? 'bg-brand-subtle/70 hover:bg-brand-subtle'
              : 'bg-subtle/60 hover:bg-subtle',
        active && 'ring-2',
        className,
      )}
    >
      <span
        className={cx(
          'text-sm font-semibold tabular',
          tone === 'error' ? 'text-error-fg' : tone === 'warning' ? 'text-warning-fg' : tone === 'info' ? 'text-fg-brand' : 'text-fg',
        )}
      >
        {value}
      </span>
      <span className="text-[11px] leading-tight text-fg-secondary">{t(label)}</span>
    </button>
  )
}

export function DeskModeSwitch({ mode }) {
  return (
    <>
      <Button variant={mode === 'in' ? 'primary' : 'default'} to="/staff/check-in">
        {t('Check-in mode')}
      </Button>
      <Button variant={mode === 'out' ? 'primary' : 'default'} to="/staff/check-out">
        {t('Check-out mode')}
      </Button>
    </>
  )
}

export default function CheckInDesk() {
  const scope = useScopeQuery()
  const [params] = useSearchParams()
  const input = useRef(null)
  const [q, setQ] = useState(params.get('code') ?? '')
  const [search, setSearch] = useState(params.get('code') ?? '')
  useEffect(() => {
    const t = setTimeout(() => setSearch(q.trim()), 350)
    return () => clearTimeout(t)
  }, [q])

  const today = useQuery(['check-in', 'today', scope], ({ signal }) => api.desk.checkInToday(scope, { signal }))
  const handovers = useQuery(['handovers', 'desk-sync', scope], ({ signal }) =>
    api.handover.list({ ...scope, status: 'All', page: 1, pageSize: 100 }, { signal }),
  )
  const lateCheckIns = useQuery(['late-check-ins', 'desk-sync', scope], ({ signal }) =>
    api.desk.lateCheckIns(scope, { signal }),
  )
  const lookup = useQuery(['check-in', 'lookup', scope.termId, search], ({ signal }) => api.desk.checkInLookup({ termId: scope.termId, q: search }, { signal }), { enabled: Boolean(search), keepPrevious: false })
  const d0 = today.data
  const handoverItems = handovers.data?.items ?? []
  const lateItems = lateCheckIns.data?.items ?? []

  // Map real handover records (from Check-in Inventories) so the desk tiles & lists always show real students with actual inventory reports.
  const statusOrder = { Submitted: 0, Verifying: 1, Draft: 2, Final: 3 }
  const realInProgressList = handoverItems
    .filter((h) => h.status === 'Draft' || h.status === 'Submitted' || h.status === 'Verifying')
    .sort((a, b) => (statusOrder[a.status] ?? 9) - (statusOrder[b.status] ?? 9))
    .map((h) => ({
      name: h.studentName,
      studentCode: h.studentCode,
      bed: h.room && h.bed ? `${h.room}-${h.bed}` : h.room ?? h.bed,
      at: h.submittedAt ?? h.openedAt,
      handoverId: h.id,
      handoverStatus: h.status,
      handoverComparison: h.comparison,
      doorCodeReleased: true,
    }))

  const realFinalList = handoverItems
    .filter((h) => h.status === 'Final')
    .map((h) => ({
      name: h.studentName,
      studentCode: h.studentCode,
      bed: h.room && h.bed ? `${h.room}-${h.bed}` : h.room ?? h.bed,
      at: h.finalizedAt ?? h.submittedAt ?? h.openedAt,
      handoverId: h.id,
      handoverStatus: 'Final',
      handoverComparison: h.comparison,
      doorCodeReleased: true,
    }))

  const checkedInMerged = (() => {
    const baseList = d0?.checkedInList ?? d0?.recent ?? []
    const seen = new Set(baseList.map((r) => r.studentCode).filter(Boolean))
    const extras = realFinalList.filter((r) => r.studentCode && !seen.has(r.studentCode))
    return [...baseList, ...extras]
  })()

  const inProgressMerged = handovers.data
    ? realInProgressList
    : (d0?.inProgressList ?? []).filter((r) => Boolean(r.handoverId || r.handoverStatus))

  const REMINDED_STORAGE_KEY = `cstay_reminded_codes_${scope.termId ?? 'cur'}_${scope.block ?? 'all'}`
  const [remindedCodes, setRemindedCodes] = useState(() => {
    try {
      const saved = sessionStorage.getItem(REMINDED_STORAGE_KEY)
      return saved ? JSON.parse(saved) : []
    } catch {
      return []
    }
  })

  const lateList = (() => {
    const fromToday = d0?.lateCheckInList ?? []
    const fromApi = lateItems.map((item) => {
      const m = item.allocation?.match(/Room\s+([^\s·]+)\s*·\s*Bed\s+([^\s·]+)/i)
      const bedCode = m ? `${m[1]}-${m[2]}` : item.allocation
      const ho = handoverItems.find((h) => h.studentCode === item.studentCode)
      const status = item.decision ? item.decision.status : 'Pending'
      return {
        name: item.name,
        studentCode: item.studentCode,
        bed: bedCode,
        handoverId: ho?.id ?? null,
        handoverStatus: ho?.status ?? null,
        handoverComparison: ho?.comparison ?? null,
        doorCodeReleased: Boolean(ho),
        lateStatus: status,
        lateDeadline: item.decision?.deadline ?? null,
        lateRequestedFor: item.requestedFor ?? null,
        lateReason: item.reason ?? null,
        unpaid: !item.paid,
      }
    })
    const merged = []
    const seen = new Set()
    for (const r of [...fromApi, ...fromToday]) {
      const key = r.studentCode || `${r.name}-${r.bed}`
      if (!seen.has(key)) {
        seen.add(key)
        merged.push(r)
      }
    }
    return merged
  })()
  const lateRemindList = lateList
    .filter((r) => !['Submitted', 'Verifying', 'Final'].includes(r.handoverStatus))
    .map((r) => ({
      ...r,
      remindKind: 'late',
    }))
  const draftOnlyList = inProgressMerged
    .filter((r) => r.handoverStatus === 'Draft')
    .map((r) => ({
      ...r,
      remindKind: 'draft',
    }))
  const waitingRemindList = (d0?.waitingList ?? []).map((r) => ({
    ...r,
    remindKind: 'waiting',
  }))
  const blockedRemindList = (d0?.blockedList ?? []).map((r) => ({
    ...r,
    remindKind: 'blocked',
  }))

  // All reminder targets: Late check-in + Draft (chưa nộp) + Waiting (chờ bắt đầu kiểm kê) + Blocked (bị chặn/chưa thanh toán),
  // i.e. everyone except Checked-in (Final) and Submitted/Verifying (đã nộp chờ Staff duyệt).
  const draftList = (() => {
    const merged = []
    const seen = new Set()
    for (const item of [...lateRemindList, ...draftOnlyList, ...waitingRemindList, ...blockedRemindList]) {
      const key = item.studentCode || `${item.name}-${item.bed}`
      if (!seen.has(key)) {
        seen.add(key)
        merged.push({
          ...item,
          reminded: remindedCodes.includes(item.studentCode),
        })
      }
    }
    return merged
  })()

  const handleReminded = (codes) => {
    const nextCodes =
      codes && codes.length > 0
        ? Array.from(new Set([...remindedCodes, ...codes]))
        : Array.from(new Set([...remindedCodes, ...draftList.map((r) => r.studentCode).filter(Boolean)]))
    setRemindedCodes(nextCodes)
    try {
      sessionStorage.setItem(REMINDED_STORAGE_KEY, JSON.stringify(nextCodes))
    } catch {
      // ignore storage errors
    }
    if (!codes) setSide('draft')
  }

  const { term } = useSession()
  // The check-in period of the Term (Admin › Term), from the desk's numbers, else the session's Term.
  const period = {
    termName: d0?.termName ?? term?.name,
    checkInStart: d0?.checkInStart ?? term?.checkInStart,
    checkInEnd: d0?.checkInEnd ?? term?.checkInEnd,
  }
  const [remindAll, setRemindAll] = useState(false)
  const periodOpen = (period.checkInEnd != null && daysUntil(period.checkInEnd) >= 0) || lateRemindList.length > 0
  const rawPerson = search ? lookup.data?.student : null
  const matchedHandover = rawPerson ? handoverItems.find((h) => h.studentCode === rawPerson.studentCode) : null
  const matchedLate = rawPerson ? lateList.find((l) => l.studentCode === rawPerson.studentCode) : null
  const person = rawPerson
    ? {
      ...rawPerson,
      handoverId: rawPerson.handoverId ?? matchedHandover?.id ?? null,
      handoverStatus: rawPerson.handoverStatus ?? matchedHandover?.status ?? null,
      handoverComparison: rawPerson.handoverComparison ?? matchedHandover?.comparison ?? null,
      lateStatus: rawPerson.lateStatus ?? matchedLate?.lateStatus ?? null,
      lateDeadline: rawPerson.lateDeadline ?? matchedLate?.lateDeadline ?? null,
      lateRequestedFor: rawPerson.lateRequestedFor ?? matchedLate?.lateRequestedFor ?? null,
      lateReason: rawPerson.lateReason ?? matchedLate?.lateReason ?? null,
      lateArrivalOn: rawPerson.lateArrivalOn ?? null,
    }
    : null
  // The side list: checked-in students, in-room inventory in progress, draft/reminded, late check-in, waiting to start or blocked; a click opens the student here.
  const [side, setSide] = useState('inProgress')
  const [listOpen, setListOpen] = useState(false)
  const [listQuery, setListQuery] = useState('')
  const sideRows =
    (side === 'inProgress'
      ? inProgressMerged
      : side === 'draft'
        ? draftList
        : side === 'late'
          ? lateList
          : side === 'waiting'
            ? d0?.waitingList
            : side === 'blocked'
              ? d0?.blockedList
              : checkedInMerged) ?? []
  const needle = listQuery.trim().toLowerCase()
  const modalRows = needle
    ? sideRows.filter((r) =>
      [r.name, r.studentCode, r.bed, r.handoverId].filter(Boolean).some((v) => v.toLowerCase().includes(needle)),
    )
    : sideRows
  const latestAllowedLate = period.checkInEnd
    ? (() => {
      const dt = new Date(`${period.checkInEnd}T00:00:00Z`)
      dt.setUTCDate(dt.getUTCDate() + 14)
      return dt.toISOString().slice(0, 10)
    })()
    : null
  const openStudent = (code) => {
    setQ(code)
    setSearch(code)
    setListOpen(false)
  }

  const left = daysUntil(period.checkInEnd)
  const toStart = daysUntil(period.checkInStart)
  const periodState =
    period.checkInEnd == null
      ? null
      : left < 0
        ? { tone: 'neutral', label: t('Period over') }
        : toStart > 0
          ? { tone: 'info', label: t('Opens in {n} days', { n: toStart }) }
          : left === 0
            ? { tone: 'error', label: t('Last day today') }
            : { tone: left <= 2 ? 'warning' : 'success', label: t('{n} days left', { n: left }) }

  return (
    <>
      <PageHeader
        title="Check-in"
        tip="Search by student code or name to open a check-in record."
        badge={
          period.checkInStart && period.checkInEnd ? (
            <div className="flex flex-wrap items-center gap-2">
              <Tag tone="info" dot={false}>
                <CalendarClock size={13} aria-hidden="true" className="shrink-0" />
                <span>
                  {formatDate(period.checkInStart)} – {formatDate(period.checkInEnd)}
                </span>
              </Tag>
              {periodState && <Tag tone={periodState.tone}>{periodState.label}</Tag>}
            </div>
          ) : (
            d0?.date && <Tag tone="neutral">{formatDate(d0.date)}</Tag>
          )
        }
      />

      <div className="flex shrink-0 items-center gap-3">
        <SearchInput
          ref={input}
          size="lg"
          wrapperClassName="w-full max-w-[480px]"
          aria-label={t('Student code or name')}
          placeholder="Student code or name"
          value={q}
          onChange={(e) => setQ(e.target.value)}
          onKeyDown={(e) => e.key === 'Enter' && setSearch(q.trim())}
          autoFocus
        />
      </div>

      <div className="flex min-h-[540px] flex-1 items-stretch gap-4 max-md:flex-col">
        {!search ? (
          <Card padding="none" className="flex min-w-0 flex-1 flex-col">
            <EmptyBlock icon={Search} title="Waiting for the next student">
              Enter a student code or name above to open their record.
            </EmptyBlock>
          </Card>
        ) : lookup.loading && !lookup.data ? (
          <Card padding="none" className="flex min-w-0 flex-1 flex-col">
            <LoadingState label="Looking up…" />
          </Card>
        ) : lookup.error ? (
          <Card padding="none" className="flex min-w-0 flex-1 flex-col">
            <ErrorState error={lookup.error} onRetry={lookup.reload} />
          </Card>
        ) : person ? (
          <StudentPanel key={`${person.studentCode}-${person.status}`} person={person} period={period} scope={scope} onReminded={handleReminded} />
        ) : (
          <Card padding="none" className="flex min-w-0 flex-1 flex-col">
            <EmptyBlock icon={UserX} title={t('No student matches “{q}”', { q: search })}>
              Check the student code or name and try again.
            </EmptyBlock>
          </Card>
        )}

        <div className="flex shrink-0 flex-col gap-3 md:w-96">
          <Card className="flex shrink-0 flex-col gap-2.5 p-4">
            <h2 className="text-h3 font-semibold text-fg">{t('Today')}{d0?.block ? ` · ${t('Block {code}', { code: d0.block })}` : ''}</h2>
            <QueryState query={today} compact>
              {(d) => {
                const inProgressCount = handovers.data ? inProgressMerged.length : d.inProgress ?? 0
                const draftCount = draftList.length
                const remindedInDraft = draftList.filter((r) => r.reminded).length
                const lateCount = Math.max(d.lateCheckIn ?? 0, lateList.length)
                const checkedInCount = handovers.data ? checkedInMerged.length : d.checkedIn ?? 0
                const expectedCount = handovers.data
                  ? checkedInCount + inProgressCount + (d.waiting ?? 0) + (d.blocked ?? 0)
                  : d.expected
                return (
                  <>
                    <div className="grid grid-cols-2 gap-2">
                      <SideTile label="Checked in" value={t('{n} of {total}', { n: formatNumber(checkedInCount), total: formatNumber(expectedCount) })} active={side === 'recent'} onClick={() => setSide('recent')} />
                      <SideTile label="In room · Inventory in progress" value={formatNumber(inProgressCount)} tone="warning" active={side === 'inProgress'} onClick={() => setSide('inProgress')} />
                      <SideTile label="Awaiting room inventory" value={formatNumber(d.waiting)} active={side === 'waiting'} onClick={() => setSide('waiting')} />
                      <SideTile label="Blocked (unpaid)" value={formatNumber(d.blocked)} tone="error" active={side === 'blocked'} onClick={() => setSide('blocked')} />
                      <SideTile
                        tone="warning"
                        label="Late check-ins (exception)"
                        value={formatNumber(lateCount)}
                        active={side === 'late'}
                        onClick={() => setSide('late')}
                      />
                      <SideTile
                        tone="info"
                        label={remindedInDraft > 0 ? `Chưa nộp biên bản · Đã nhắc (${remindedInDraft}/${draftCount})` : 'Chưa nộp biên bản (đối tượng nhắc nhở)'}
                        value={formatNumber(draftCount)}
                        active={side === 'draft'}
                        onClick={() => setSide('draft')}
                      />
                    </div>
                    <ProgressBar value={checkedInCount} max={expectedCount || 1} tone="success" />
                    {periodOpen && draftCount > 0 && (
                      <Button
                        size="sm"
                        icon={BellRing}
                        tip="Remind every student of the Block whose check-in inventory is open and not submitted yet."
                        onClick={() => setRemindAll(true)}
                      >
                        {`${t('Remind everyone who has not filed')} (${formatNumber(draftCount)})`}
                      </Button>
                    )}
                  </>
                )
              }}
            </QueryState>
          </Card>
          {remindAll && <ReminderModal students={null} recipientCount={draftList.length} period={period} scope={scope} onReminded={handleReminded} onClose={() => setRemindAll(false)} />}

          <Card className="flex min-h-0 flex-1 flex-col gap-2.5 p-4">
            <div className="flex shrink-0 items-center justify-between gap-2">
              <div className="flex min-w-0 items-center gap-1.5">
                <h2 className="truncate text-h3 font-semibold text-fg">{t(sideTitles[side])}</h2>
                <InfoTip label={t('Click a student to open them at the desk.')} side="bottom" align="start" />
              </div>
              {sideRows.length > 0 && (
                <Button
                  size="sm"
                  variant="text"
                  onClick={() => {
                    setListQuery('')
                    setListOpen(true)
                  }}
                >
                  {t('View all ({n})', { n: formatNumber(sideRows.length) })}
                </Button>
              )}
            </div>
            <ul className="flex min-h-0 flex-1 flex-col gap-1.5 overflow-y-auto pr-0.5">
              {sideRows.map((r) => (
                <SideStudentRow
                  key={`${r.studentCode ?? r.name}-${r.bed}`}
                  r={r}
                  side={side}
                  active={person?.studentCode === r.studentCode}
                  onSelect={openStudent}
                  latestAllowed={latestAllowedLate}
                />
              ))}
              {d0 && !sideRows.length && <li className="text-sm text-fg-secondary">{t(sideEmpty[side])}</li>}
            </ul>
          </Card>
        </div>
      </div>

      <Modal
        open={listOpen}
        onClose={() => setListOpen(false)}
        title={t(sideTitles[side])}
        description={t('Click a student to open them at the desk.')}
        width={640}
      >
        <SearchInput
          aria-label={t('Filter by name, student code or bed')}
          placeholder="Filter by name, student code or bed"
          value={listQuery}
          onChange={(e) => setListQuery(e.target.value)}
          autoFocus
        />
        <ul className="flex max-h-[55dvh] flex-col gap-1.5 overflow-y-auto pr-0.5">
          {modalRows.map((r) => (
            <SideStudentRow
              key={`${r.studentCode ?? r.name}-${r.bed}`}
              r={r}
              side={side}
              active={person?.studentCode === r.studentCode}
              onSelect={openStudent}
              latestAllowed={latestAllowedLate}
            />
          ))}
          {!modalRows.length && (
            <li className="py-6 text-center text-sm text-fg-secondary">
              {sideRows.length ? t('No student matches “{q}”', { q: listQuery.trim() }) : t(sideEmpty[side])}
            </li>
          )}
        </ul>
      </Modal>
    </>
  )
}
