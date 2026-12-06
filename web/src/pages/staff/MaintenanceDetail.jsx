import { useEffect, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { ArrowLeft, ArrowRight, Check, Clock, MessageSquare, Package, SearchX, UserCheck, Users, Wrench } from 'lucide-react'
import { api } from '@/api/endpoints'
import { useMutation, useQuery } from '@/api/hooks'
import { useToast } from '@/app/toast'
import { useSession } from '@/app/session'
import { PageHeader } from '@/components/layout/BackOfficeLayout'
import { Button } from '@/components/ui/Button'
import { Checkbox } from '@/components/ui/Choice'
import { Alert, Avatar, Breadcrumb, Card } from '@/components/ui/Display'
import { Modal } from '@/components/ui/Overlay'
import { InfoTip } from '@/components/ui/Tooltip'
import { DatePicker, TimeRangePicker } from '@/components/ui/date-time'
import { Field, Select, Textarea } from '@/components/ui/Field'
import { EmptyBlock, ErrorState, LoadingState } from '@/components/ui/States'
import { SlaBadge, StatusTag, Tag } from '@/components/ui/Tag'
import { cx } from '@/lib/cx'
import { campusToday, formatDateTime, formatTime } from '@/lib/format'
import { conditionName, conditionTone, typeName } from '@/lib/furniture'
import { useRoleBase } from '@/lib/useRoleBase'
import { isUrgentPriority, priorityVariant, useMaintenanceLevels } from '@/lib/maintenanceLevels'
import { t, tr } from '@/i18n'

// SCR-MNT-11 Maintenance Detail (Figma 42:2739). Shared with the Manager portal.
// GET /maintenance-requests/:id (back-office view) → { id, title, status, room, bed, category, location, reportedAt,
//   reporter: { name, role }, urgency, priority, staffMayEnter, description, photos: [{ url, name }],
//   assignee: { id, name } | null, suggestedAssigneeId, visitWindow,
//   events: [{ who, role, at, text, message, internal }], roomSummary: { residents, capacity, otherOpen, pastThisTerm },
//   slaDueAt, furnitureItem: { id, assetCode, type, typeVi } | null, furnitureOptions: [{ id, assetCode, type, typeVi }],
//   inspectionFinding: { condition: Good | Worn | Damaged | Missing | null, result: Pass | Fail, note, runId, inspectedAt } | null,
//   staff: [{ id, name, skills }] (who may be assigned: the staff of the request's own Block),
//   furnitureItemFixed (the item came with the request, from an inspection: shown as text) }
// Staff only take an unassigned request for themselves (assigneeId = their own id); Managers assign anyone.
// PATCH /maintenance-requests/:id { furnitureItemId, assigneeId, visitWindow, status }
// POST /maintenance-requests/:id/updates { message, internal }

const OPEN = ['Submitted', 'Assigned', 'In progress']

// One step of the request history, joined to the next by a rail; internal notes are tinted.
function Event({ event, last }) {
  return (
    <li className="relative flex items-start gap-3 pb-4 last:pb-0">
      {!last && <span aria-hidden="true" className="absolute top-10 bottom-1 left-4 w-px bg-line" />}
      <Avatar name={event.who} />
      <div className={cx('flex min-w-0 flex-1 flex-col gap-1', event.internal && 'rounded-md bg-warning-bg px-3 py-2')}>
        <p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-base">
          <span className="font-medium text-fg">{tr(event.text)}</span>
          {event.internal && <Tag dot={false}>Internal note</Tag>}
        </p>
        {event.message && <p className="text-base whitespace-pre-line text-fg">{event.message}</p>}
        <p className="text-sm text-fg-tertiary">
          {[event.who, event.role ? tr(event.role) : null, formatDateTime(event.at)].filter(Boolean).join(' · ')}
        </p>
      </div>
    </li>
  )
}

// The furniture item the request is about (spec §6.18): the item's history keeps the repair.
// A label over its value; every fact of the request card uses it, so the row lines up.
function Fact({ label, tip, children }) {
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <dt className="flex items-center gap-1 text-sm whitespace-nowrap text-fg-tertiary">
        {t(label)}
        {tip && <InfoTip label={tip} />}
      </dt>
      <dd className="flex min-h-8 items-center text-base font-medium text-fg">{children}</dd>
    </div>
  )
}

function FurnitureItem({ r }) {
  const { notify, notifyError } = useToast()
  const save = useMutation((id) => api.maintenance.update(r.id, { furnitureItemId: id || null }), {
    invalidates: ['maintenance'],
    onSuccess: () => notify({ title: 'Furniture item saved', message: 'Its history keeps this repair.' }),
    onError: (e) => notifyError(e, 'Could not save'),
  })
  const options = [
    { value: '', label: t('Not about a furniture item') },
    ...(r.furnitureOptions ?? []).map((f) => ({ value: f.id, label: `${typeName(f)} · ${f.assetCode}` })),
  ]
  // Once a furniture item is already bound to the request (e.g. from an inspection or already linked), show it as static text instead of a dropdown.
  if (r.furnitureItem && (r.furnitureItemFixed || r.inspectionFinding || r.furnitureItem.id || r.furnitureItem.assetCode)) {
    return (
      <Fact label="Furniture item" tip="This request is linked to this item. The item's history lists the repair.">
        {r.furnitureItem.assetCode ? `${typeName(r.furnitureItem)} · ${r.furnitureItem.assetCode}` : typeName(r.furnitureItem) || '—'}
      </Fact>
    )
  }
  if (!r.furnitureItem && (r.furnitureItemFixed || r.inspectionFinding || r.reporter?.role === 'Inspection' || !(r.furnitureOptions?.length > 0))) {
    return <Fact label="Furniture item">{t('Not about a furniture item')}</Fact>
  }
  return (
    <Fact label="Furniture item" tip="The item's history lists this request when it is reported and resolved.">
      <Select
        aria-label={t('Furniture item')}
        value={r.furnitureItem?.id ?? ''}
        options={options}
        disabled={save.pending || r.status === 'Closed'}
        onChange={(e) => save.run(e.target.value)}
      />
    </Fact>
  )
}

const SPARE_SWAP_RE = /^(?:Replaced|Phiên bản cũ) by (\S+)(?: from the(?: Block (\S+))? store)?\.?$|^Đã thay bằng (\S+) từ kho(?: tòa (\S+))?\.?$/i
const FOUND_IN_RE = /^(?:Found in|Phát hiện khi) (.+?)\.?$/i

function parseMaintenanceDescription(description, findingNote) {
  let spareCode = null
  let spareBlock = null
  let sourceRef = null
  const notes = []

  const scan = (raw, keepNotes) => {
    if (!raw) return
    for (const seg of String(raw).split(' · ')) {
      const s = seg.trim()
      if (!s) continue
      const sm = SPARE_SWAP_RE.exec(s)
      if (sm) {
        spareCode = spareCode || sm[1] || sm[3]
        spareBlock = spareBlock || sm[2] || sm[4] || null
        continue
      }
      const fm = FOUND_IN_RE.exec(s)
      if (fm) {
        sourceRef = sourceRef || fm[1].trim()
        continue
      }
      if (keepNotes) notes.push(s)
    }
  }

  scan(description, true)
  scan(findingNote, false)

  let sourceLabel = null
  let sourceCode = null
  if (sourceRef) {
    const ho = /HO-\d+/i.exec(sourceRef)
    const ins = /INS-\d+/i.exec(sourceRef)
    if (ho) {
      sourceCode = ho[0].toUpperCase()
      sourceLabel = `Kiểm kê ${sourceCode}`
    } else if (ins) {
      sourceCode = ins[0].toUpperCase()
      sourceLabel = `Kiểm tra ${sourceCode}`
    } else {
      sourceLabel = tr(sourceRef)
    }
  }

  return {
    spareCode,
    spareBlock,
    sourceCode,
    sourceLabel,
    cleanNote: notes.join(' · ').trim(),
  }
}

/**
 * What the inspection that created the request found (Report 1): the item's condition, kept apart from the request's
 * own status, with the inspector's note, the run and the time.
 */
function InspectionFinding({ finding, item }) {
  if (!finding) return null
  const label = finding.condition ? conditionName(finding.condition) : t(finding.result ?? 'Fail')
  const tone = finding.condition ? conditionTone[finding.condition] ?? 'neutral' : 'error'
  const cleanedFindingNote = finding.note
    ? finding.note
        .split(' · ')
        .filter((s) => !SPARE_SWAP_RE.test(s.trim()))
        .join(' · ')
        .trim()
    : ''
  return (
    <div className="flex flex-col gap-1.5 rounded-md border border-line bg-subtle/60 px-4 py-3">
      <div className="flex flex-wrap items-center gap-2">
        <span className="text-sm font-semibold text-fg">{t('Found in the inspection')}</span>
        <Tag tone={tone}>{label}</Tag>
        {item?.assetCode && (
          <span className="text-sm text-fg-secondary">
            {typeName(item)} · {item.assetCode}
          </span>
        )}
      </div>
      <p className="text-sm text-fg-secondary">
        {[finding.runId, finding.inspectedAt ? formatDateTime(finding.inspectedAt) : null].filter(Boolean).join(' · ')}
        {cleanedFindingNote ? <span className="text-fg"> · {cleanedFindingNote}</span> : null}
      </p>
    </div>
  )
}

function RequestDetail({ r, staff }) {
  const base = useRoleBase()
  const { notify, notifyError } = useToast()
  const [assigneeId, setAssigneeId] = useState(r.assignee?.id ?? r.suggestedAssigneeId ?? '')
  const [visit, setVisit] = useState(r.visitWindow ?? '')
  const [message, setMessage] = useState('')
  const [internal, setInternal] = useState(false)
  const [residentsOpen, setResidentsOpen] = useState(false)
  const [confirmAction, setConfirmAction] = useState(null) // 'start' | 'resolve_empty' | 'resolve_occupied'
  useEffect(() => {
    setAssigneeId(r.assignee?.id ?? r.suggestedAssigneeId ?? '')
    setVisit(r.visitWindow ?? '')
  }, [r])

  const roomCode = (r.room ?? '').replace(/^Room\s+/i, '').trim()
  const roomParts = roomCode.split('-')
  const blockCode = roomParts[0] || undefined
  const floorNum = roomParts[1] ? Number(String(roomParts[1]).slice(0, -2)) || undefined : undefined
  const roomBedsQuery = useQuery(
    ['inventory-room-residents', roomCode],
    ({ signal }) => api.inventory.list({ block: blockCode, floor: floorNum, q: roomCode }, { signal }),
    { enabled: Boolean(roomCode) && !r.roomSummary?.residentList },
  )
  const fallbackResidents = (() => {
    const rooms = roomBedsQuery.data?.rooms ?? []
    const matched = rooms.find((rm) => String(rm.code).toUpperCase() === roomCode.toUpperCase())
    if (!matched) return []
    return (matched.beds ?? [])
      .filter((b) => b.resident && (b.status === 'Occupied' || b.resident?.studentCode))
      .map((b) => ({
        studentCode: b.resident.studentCode,
        name: b.resident.name,
        bed: b.bed ?? b.code?.split('-').pop(),
        status: b.status === 'Occupied' ? 'Đang ở' : 'Đã xếp giường',
      }))
  })()
  const residentList = r.roomSummary?.residentList ?? fallbackResidents
  const residentCount = Math.max(r.roomSummary?.residents ?? 0, residentList.length)
  const isEmptyRoom = residentCount === 0
  const canMarkResolved = isEmptyRoom || r.status === 'In progress'
  // A Room somebody lives in: the visit time is saved before the work starts (409 VISIT_TIME_REQUIRED). Empty: none.
  const needsVisitTime = !isEmptyRoom && !r.visitWindow

  const studentRequest = r.reporter?.role?.toLowerCase() === 'student'
  const open = OPEN.includes(r.status)
  const options = { invalidates: ['maintenance', 'dashboard'] }

  // The person in charge does the work. Staff only take an unassigned request for themselves; assigning it to someone
  // else or moving it from one person to another is a Manager's (the server refuses it to Staff).
  const { user } = useSession()
  const isStaff = user?.role === 'staff'
  const mine = r.assignee && String(r.assignee.id) === String(user?.id)
  const someoneElse = isStaff && r.assignee && !mine
  const visitChanged = Boolean(visit.trim()) && visit.trim() !== (r.visitWindow ?? '')
  // The student hears of a new assignee or visit, not of the priority alone.
  const tells = studentRequest && ((!isStaff && assigneeId && String(assigneeId) !== String(r.assignee?.id ?? '')) || visit.trim() !== (r.visitWindow ?? ''))
  const save = useMutation(
    () => api.maintenance.update(r.id, { ...(isStaff ? {} : { assigneeId: assigneeId || null }), visitWindow: visit.trim() || null }),
    {
      ...options,
      onSuccess: () =>
        // A new visit time goes to every student living in the Room (and the reporter), so they can be there.
        visitChanged && !isEmptyRoom
          ? notify({ title: 'Visit time sent to the students', message: t('The students of Room {room} are told {time} and asked to be in the Room.', { room: roomCode, time: visit.trim() }) })
          : notify({ title: tells ? 'Saved and student notified' : 'Saved', message: tells ? t('{name} was notified.', { name: r.reporter.name }) : t('{id} was updated.', { id: r.id }) }),
      onError: (e) => notifyError(e, 'Could not save'),
    },
  )
  const setStatus = useMutation(
    (status) =>
      api.maintenance.update(r.id, {
        status,
        // Staff starting an unassigned request take it themselves; a Manager starts it for the chosen person.
        assigneeId: status === 'In progress' && !r.assignee ? (isStaff ? user.id : assigneeId || undefined) : undefined,
      }),
    {
      ...options,
      onSuccess: (_, status) => notify({ title: t('{id} is now {status}', { id: r.id, status: t(status) }), message: studentRequest ? t('{name} was notified.', { name: r.reporter.name }) : undefined }),
      onError: (e) => notifyError(e, 'Could not change the status'),
    },
  )
  // Staff take an unassigned request for themselves.
  const takeOver = useMutation(() => api.maintenance.update(r.id, { assigneeId: user.id }), {
    ...options,
    onSuccess: () => notify({ title: t('You are now in charge of {id}', { id: r.id }), message: 'Start the work, keep the student updated and mark it resolved when it is fixed.' }),
    onError: (e) => notifyError(e, 'Could not take the request'),
  })
  const post = useMutation(() => api.maintenance.addUpdate(r.id, { message: message.trim(), internal }), {
    ...options,
    onSuccess: () => {
      setMessage('')
      notify({ title: internal ? 'Internal note added' : 'Update posted', message: internal ? 'Only staff and managers can see it.' : t('{name} was notified.', { name: r.reporter?.name ?? t('The reporter') }) })
    },
    onError: (e) => notifyError(e, 'Could not post the update'),
  })
  const busy = save.pending || setStatus.pending || takeOver.pending
  // Where the problem is, always naming the room: "Room A-801 · Bed A", or "Balcony · Room A-801".
  const place = r.bed ? t('{room} · Bed {bed}', { room: r.room, bed: r.bed }) : r.room
  const where = !r.location || r.location === 'Room' ? t('Room {code}', { code: place }) : `${tr(r.location)} · ${t('Room {code}', { code: place })}`
  const navigate = useNavigate()

  return (
    <>
      <PageHeader
        breadcrumb={
          <div className="flex flex-wrap items-center gap-3">
            <Button variant="secondary" size="sm" icon={ArrowLeft} onClick={() => navigate(-1)}>
              {t('Back')}
            </Button>
            <Breadcrumb items={[{ label: 'Maintenance', to: `${base}/maintenance` }, { label: r.id }]} />
          </div>
        }
        title={
          <span className="block max-w-[52vw] truncate" title={tr(r.title)}>
            {tr(r.title)}
          </span>
        }
        badge={
          <span className="mr-6 flex shrink-0 items-center gap-2">
            <StatusTag status={r.status} />
          </span>
        }
        description={
          <span className="flex flex-wrap items-center gap-x-2 gap-y-1 whitespace-nowrap">
            {[r.reporter?.name, r.reporter?.role ? tr(r.reporter.role) : null, formatDateTime(r.reportedAt)].filter(Boolean).join(' · ')}
            {r.urgency === 'Urgent' && <StatusTag status={r.urgency} tone="error" />}
          </span>
        }
        actions={
          <>
            {someoneElse && r.status !== 'Closed' ? null : open ? (
              <>
                <Button
                  variant={r.status === 'In progress' || isEmptyRoom ? 'primary' : 'default'}
                  icon={Check}
                  onClick={() => setConfirmAction(isEmptyRoom ? 'resolve_empty' : 'resolve_occupied')}
                  disabled={busy || !canMarkResolved}
                  tip={!canMarkResolved ? 'Phòng có SV ở: bấm "Bắt đầu xử lý" trước.' : undefined}
                >
                  Mark resolved
                </Button>
                {!isEmptyRoom && r.status !== 'In progress' && (
                  <Button
                    variant="primary"
                    icon={Wrench}
                    onClick={() => setConfirmAction('start')}
                    disabled={busy || needsVisitTime}
                    tip={needsVisitTime ? 'Phòng có SV ở: hẹn giờ đến phòng và bấm Lưu trước.' : undefined}
                  >
                    Start work
                  </Button>
                )}
              </>
            ) : null}
          </>
        }
      />

      {someoneElse && r.status !== 'Closed' && (
        <Alert type="warning" title={t('{name} is in charge of this request', { name: r.assignee.name })} className="shrink-0">
          {t('Only the person in charge changes its status. If they are away or off duty, ask a Manager to move it to someone else.')}
        </Alert>
      )}
      {isStaff && mine && open && (
        <Alert type="info" title="You are in charge of this request" className="shrink-0">
          {isEmptyRoom
            ? 'Phòng trống: sửa xong bấm "Đánh dấu đã xử lý" là hoàn tất.'
            : needsVisitTime
              ? `Phòng có ${residentCount} SV: chọn giờ đến ở mục Phân công xử lý, bấm Lưu, rồi mới "Bắt đầu xử lý".`
              : r.status !== 'In progress'
              ? `Phòng có ${residentCount} SV: tới phòng thì bấm "Bắt đầu xử lý".`
              : `Đang sửa (phòng có ${residentCount} SV): xong thì bấm "Đánh dấu đã xử lý" để SV xác nhận.`}
        </Alert>
      )}
      {r.status === 'Resolved' && !isEmptyRoom && (
        <Alert title={studentRequest ? t('Waiting for {name} to confirm the fix', { name: r.reporter.name }) : 'Chờ SV trong phòng xác nhận'} className="shrink-0">
          SV xác nhận trên app để đóng đơn; nếu không, hệ thống tự đóng sau vài ngày.
        </Alert>
      )}
      {r.status === 'Resolved' && isEmptyRoom && (
        <Alert type="success" title="Resolved (empty Room)" className="shrink-0">
          Hạng mục trong biên bản đã về Đạt / Nguyên vẹn.
        </Alert>
      )}
      {r.status === 'Closed' && (
        <Alert type="success" title="Closed" className="shrink-0">
          {isEmptyRoom
            ? 'Đã hoàn tất · Biên bản về Đạt / Nguyên vẹn.'
            : 'The student confirmed that the issue is fixed.'}
        </Alert>
      )}

      {/* Two columns: the request and its conversation | what the desk decides. */}
      <div className="grid flex-1 grid-cols-1 items-start gap-4 pb-4 xl:grid-cols-[minmax(0,1fr)_360px]">
        <div className="flex min-w-0 flex-col gap-4">
          {/* What the student reported */}
          <Card className="flex shrink-0 flex-col gap-3.5">
            <InspectionFinding finding={r.inspectionFinding} item={r.furnitureItem} />
            {(() => {
              const parsed = parseMaintenanceDescription(r.description, r.inspectionFinding?.note)
              const showNote =
                (parsed.cleanNote && parsed.cleanNote !== r.inspectionFinding?.note?.trim()) ||
                (!r.inspectionFinding && parsed.sourceLabel)
              return (
                <>
                  {parsed.spareCode && (
                    <div className="grid grid-cols-1 gap-2.5 rounded-lg border border-line bg-subtle/40 p-3 sm:grid-cols-[minmax(0,1fr)_auto_minmax(0,1fr)] sm:items-center">
                      <div className="flex flex-col gap-1 rounded-md border border-line bg-surface px-3 py-2">
                        <span className="text-xs font-medium text-fg-tertiary">Nội thất cũ (thiếu / cần xử lý)</span>
                        <div className="flex flex-wrap items-center gap-1.5 text-sm">
                          {r.furnitureItem && <span className="text-fg-secondary">{typeName(r.furnitureItem)} ·</span>}
                          <span className="rounded bg-warning-bg px-1.5 py-0.5 font-mono text-xs font-semibold text-warning-fg">
                            {r.furnitureItem?.assetCode ?? '—'}
                          </span>
                        </div>
                      </div>
                      <ArrowRight size={16} aria-hidden="true" className="mx-auto hidden shrink-0 text-fg-tertiary sm:block" />
                      <div className="flex flex-col gap-1 rounded-md border border-emerald-200 bg-success-bg/60 px-3 py-2">
                        <span className="flex items-center gap-1 text-xs font-medium text-success-fg">
                          <Package size={13} aria-hidden="true" className="shrink-0" />
                          <span>Nội thất mới lấy từ kho{parsed.spareBlock ? ` (Kho Tòa ${parsed.spareBlock})` : ''}</span>
                        </span>
                        <div className="flex flex-wrap items-center gap-1.5 text-sm">
                          {r.furnitureItem && <span className="text-fg-secondary">{typeName(r.furnitureItem)} ·</span>}
                          <span className="rounded border border-emerald-300 bg-surface px-1.5 py-0.5 font-mono text-xs font-semibold text-success-fg">
                            {parsed.spareCode}
                          </span>
                        </div>
                      </div>
                    </div>
                  )}
                  {showNote && (
                    <div className="flex flex-wrap items-center justify-between gap-2 rounded-md bg-subtle px-3.5 py-2 text-sm text-fg">
                      {parsed.cleanNote ? (
                        <span className="min-w-0 flex-1 whitespace-pre-line">{tr(parsed.cleanNote)}</span>
                      ) : (
                        <span className="text-fg-secondary">Ghi nhận từ biên bản phòng</span>
                      )}
                      {parsed.sourceLabel && (
                        <span className="shrink-0 rounded border border-line bg-surface px-2 py-0.5 font-mono text-xs font-medium text-fg-secondary">
                          {parsed.sourceLabel}
                        </span>
                      )}
                    </div>
                  )}
                </>
              )
            })()}
            {r.photos?.length > 0 && (
              <ul className="flex flex-wrap gap-2" aria-label={t('Photos')}>
                {r.photos.map((p) => (
                  <li key={p.url}>
                    <a href={p.url} target="_blank" rel="noreferrer" className="block size-16 overflow-hidden rounded-md border border-line bg-subtle">
                      <img src={p.url} alt={p.name ?? t('Photo')} className="size-full object-cover" />
                    </a>
                  </li>
                ))}
              </ul>
            )}
            {/* One row: the facts take their own width, the furniture item the rest; one label style throughout. */}
            <dl className="grid grid-cols-2 gap-x-8 gap-y-4 lg:grid-cols-[auto_auto_auto_minmax(220px,1fr)]">
              <Fact label="Where">{where}</Fact>
              <Fact label="Occupancy status">
                {isEmptyRoom ? (
                  <Tag tone="neutral">Phòng trống</Tag>
                ) : (
                  <button
                    type="button"
                    onClick={() => setResidentsOpen(true)}
                    className="inline-flex cursor-pointer items-center gap-1.5 rounded-full border border-primary/30 bg-primary-subtle px-2.5 py-0.5 text-xs font-semibold whitespace-nowrap text-fg-brand transition-colors hover:border-primary hover:bg-primary hover:text-fg-on-brand focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
                  >
                    <Users size={13} className="shrink-0" aria-hidden="true" />
                    <span className="tabular">{`${residentCount} sinh viên`}</span>
                  </button>
                )}
              </Fact>
              <Fact label="Category">{tr(r.category) || '—'}</Fact>
              <FurnitureItem r={r} />
            </dl>
          </Card>

          {/* The conversation: generous height for history + full-width composer at the bottom */}
          <Card className="flex flex-col gap-3.5">
            <h2 className="flex shrink-0 items-center gap-2 text-h3 font-semibold text-fg">
              <MessageSquare size={18} aria-hidden="true" className="text-fg-secondary" />
              {t('Updates')}
              <span className="text-sm font-normal text-fg-tertiary">{(r.events ?? []).length}</span>
            </h2>
            <ol className="-mr-2 flex max-h-80 min-h-44 flex-col overflow-y-auto pr-2">
              {(r.events ?? []).map((e, i, all) => (
                <Event key={`${i}-${e.at}`} event={e} last={i === all.length - 1} />
              ))}
            </ol>
            <div className="flex shrink-0 flex-col gap-2.5 border-t border-line pt-3">
              <Textarea
                aria-label={t('Update')}
                rows={3}
                value={message}
                onChange={(e) => setMessage(e.target.value)}
                placeholder={internal || !studentRequest ? 'Write an internal note for staff…' : 'Write an update for the student…'}
                className="w-full"
              />
              <div className="flex flex-wrap items-center justify-between gap-3">
                <Checkbox label="Internal note (hidden from the student)" checked={internal} onChange={(e) => setInternal(e.target.checked)} />
                <Button variant="primary" onClick={() => post.run()} disabled={!message.trim() || post.pending}>
                  Post update
                </Button>
              </div>
            </div>
          </Card>
        </div>

        {/* 3 · What the desk decides */}
        <Card className="flex flex-col gap-3.5 self-start">
          <h2 className="text-h3 font-semibold text-fg">{t('Handling')}</h2>
          {r.slaDueAt && open && (
            <div className="flex items-center justify-between gap-3 rounded-md bg-subtle px-3 py-2 text-sm text-fg-secondary">
              <span className="flex min-w-0 items-center gap-2">
                <Clock size={16} aria-hidden="true" className="shrink-0" />
                {t('Due {date}', { date: formatDateTime(r.slaDueAt) })}
              </span>
              <SlaBadge dueAt={r.slaDueAt} />
            </div>
          )}
          {/* The priority follows Admin › Maintenance levels alone (user decision 02/12/2026): shown, never chosen here. */}
          <div className="flex flex-col gap-1.5">
            <span className="text-sm font-medium text-fg">{t('Priority')}</span>
            <div className="flex min-h-10 items-center justify-between gap-3 rounded-md border border-line bg-subtle px-3 py-2">
              <StatusTag tone={priorityVariant(r.priority)}>{tr(r.priority)}</StatusTag>
              <Link to={`${base}/maintenance-levels`} className="text-sm font-medium text-fg-brand hover:underline">
                {t('See the levels')}
              </Link>
            </div>
          </div>
          {isStaff ? (
            // Staff see who is in charge; they can only take an unassigned request for themselves.
            <div className="flex flex-col gap-1.5">
              <span className="text-sm font-medium text-fg">{t('Assignee')}</span>
              <div className="flex min-h-10 items-center justify-between gap-3 rounded-md border border-line bg-subtle px-3 py-2">
                <span className={cx('min-w-0 truncate text-base', r.assignee ? 'font-medium text-fg' : 'text-fg-tertiary')}>
                  {r.assignee ? (mine ? t('{name} (you)', { name: r.assignee.name }) : r.assignee.name) : t('Unassigned')}
                </span>
                {!r.assignee && open && (
                  <Button size="sm" icon={UserCheck} onClick={() => takeOver.run()} disabled={busy}>
                    Take this request
                  </Button>
                )}
              </div>
            </div>
          ) : (
            <Field label="Assignee">
              {(id) => (
                <Select
                  id={id}
                  value={assigneeId}
                  onChange={(e) => setAssigneeId(e.target.value)}
                  options={[{ value: '', label: 'Unassigned' }, ...staff.map((m) => ({ value: m.id, label: m.skills?.length ? `${m.name} · ${tr(m.skills[0])}` : m.name }))]}
                />
              )}
            </Field>
          )}
          {isEmptyRoom ? (
            <p className="rounded-md bg-subtle px-3 py-2 text-sm text-fg-secondary">Phòng trống: không cần hẹn giờ xuống phòng.</p>
          ) : (
            <>
              <VisitWindowField value={visit} onChange={setVisit} hours={r.visitHours} />
              {needsVisitTime && open && <p className="text-sm text-warning-fg">Bắt buộc hẹn giờ vì phòng đang có sinh viên ở.</p>}
            </>
          )}
          <Button variant="primary" icon={Check} block onClick={() => save.run()} disabled={busy}>
            {tells ? 'Save and notify student' : 'Save'}
          </Button>
        </Card>
      </div>

      {/* Modal: Danh sách sinh viên trong phòng */}
      {residentsOpen && (
        <Modal
          open
          onClose={() => setResidentsOpen(false)}
          width={560}
          title={`Sinh viên phòng ${roomCode}`}
          description={`${residentCount} SV đang ở. Sửa xong, một SV bất kỳ xác nhận trên app.`}
          footer={
            <Button variant="primary" onClick={() => setResidentsOpen(false)}>
              Đóng
            </Button>
          }
        >
          <ul className="flex flex-col divide-y divide-line">
            {residentList.map((stu) => (
              <li key={stu.studentCode ?? stu.bed} className="flex items-center justify-between gap-3 py-3">
                <div className="flex min-w-0 items-center gap-3">
                  <Avatar name={stu.name} size={36} />
                  <div className="flex min-w-0 flex-col">
                    <span className="truncate font-semibold text-fg">{stu.name}</span>
                    <span className="font-mono text-xs text-fg-secondary">
                      {[stu.studentCode, stu.phone].filter(Boolean).join(' · ')}
                    </span>
                  </div>
                </div>
                <div className="flex shrink-0 items-center gap-2">
                  {stu.bed && <Tag tone="info" dot={false}>{`Giường ${stu.bed}`}</Tag>}
                  <Tag tone="success">{stu.status ?? 'Đang ở'}</Tag>
                </div>
              </li>
            ))}
            {residentList.length === 0 && (
              <li className="py-4 text-center text-sm text-fg-secondary">
                Đang có {residentCount} sinh viên được ghi nhận lưu trú tại phòng {roomCode}.
              </li>
            )}
          </ul>
        </Modal>
      )}

      {/* Modal xác nhận quy trình bảo trì theo phòng trống / phòng có sinh viên */}
      {confirmAction === 'start' && (
        <Modal
          open
          onClose={() => setConfirmAction(null)}
          width={520}
          title={`Bắt đầu sửa · Phòng ${roomCode}`}
          footer={
            <>
              <Button onClick={() => setConfirmAction(null)}>Hủy</Button>
              <Button
                variant="primary"
                icon={Wrench}
                disabled={setStatus.pending}
                onClick={() => {
                  setStatus.run('In progress')
                  setConfirmAction(null)
                }}
              >
                Đã tới phòng, bắt đầu sửa
              </Button>
            </>
          }
        >
          <div className="flex flex-col gap-3 text-sm text-fg">
            <Alert type="info" title={`Phòng có ${residentCount} SV đang ở`}>
              Xác nhận bạn <strong>đã tới phòng {roomCode}</strong> và đang sửa. Sau đó mở khóa nút <strong>Đánh dấu đã xử lý</strong>.
            </Alert>
          </div>
        </Modal>
      )}

      {confirmAction === 'resolve_empty' && (
        <Modal
          open
          onClose={() => setConfirmAction(null)}
          width={520}
          title={`Đã sửa xong · Phòng trống ${roomCode}`}
          footer={
            <>
              <Button onClick={() => setConfirmAction(null)}>Kiểm tra lại</Button>
              <Button
                variant="primary"
                icon={Check}
                disabled={setStatus.pending}
                onClick={() => {
                  setStatus.run('Resolved')
                  setConfirmAction(null)
                }}
              >
                Xác nhận đã sửa xong
              </Button>
            </>
          }
        >
          <div className="flex flex-col gap-3 text-sm text-fg">
            <Alert type="warning" title="Empty Room: you confirm for the students">
              Đơn <strong>{r.id}</strong> sẽ đóng ngay và hạng mục trong biên bản về <strong>Đạt / Nguyên vẹn</strong>.
            </Alert>
            <p className="text-fg-secondary">
              Đã sửa xong <strong>{tr(r.title)}</strong>?
            </p>
          </div>
        </Modal>
      )}

      {confirmAction === 'resolve_occupied' && (
        <Modal
          open
          onClose={() => setConfirmAction(null)}
          width={560}
          title={`Sửa xong · Phòng ${roomCode}`}
          description={`${residentCount} SV đang ở`}
          footer={
            <>
              <Button onClick={() => setConfirmAction(null)}>Kiểm tra lại</Button>
              <Button
                variant="primary"
                icon={Check}
                disabled={setStatus.pending}
                onClick={() => {
                  setStatus.run('Resolved')
                  setConfirmAction(null)
                }}
              >
                Sửa xong, gửi SV xác nhận
              </Button>
            </>
          }
        >
          <div className="flex flex-col gap-3 text-sm text-fg">
            <Alert type="info" title="A student confirms to close the request">
              Bạn đã <strong>sửa xong</strong> tại phòng <strong>{roomCode}</strong> và đã báo cho SV.
            </Alert>
            <p className="text-fg-secondary">
              Đơn chuyển sang <strong>Đã xử lý</strong>, chờ SV bấm <strong>Xác nhận đã sửa xong</strong> trên app để đóng.
            </p>
          </div>
        </Modal>
      )}
    </>
  )
}

// The visit window stays the text "dd/mm/yyyy hh:mm – hh:mm" the API stores; it is picked as a day and two whole
// hours. A window written another way is kept until a new day is chosen.
const WINDOW = /^(\d{2})\/(\d{2})\/(\d{4}) (\d{2}:\d{2}) – (\d{2}:\d{2})$/
// A new window starts from now on and stays inside the Block's desk hours (hours: { from, until } "HH:mm", or null:
// the whole day); the API refuses anything else.
function VisitWindowField({ value, onChange, hours }) {
  const m = WINDOW.exec(value ?? '')
  const day = m ? `${m[3]}-${m[2]}-${m[1]}` : ''
  const [from, to] = m ? [m[4], m[5]] : ['', '']
  const opens = hours?.from ?? '00:00'
  const closes = hours?.until ?? '23:00'
  const today = campusToday()
  const now = formatTime(new Date()) // "HH:mm" on the campus clock
  // A start must still be ahead: today's hours already begun are greyed out.
  const past = (d, s) => d === today && s <= now
  const firstStart = (d) => {
    const [h, mm] = opens.split(':').map(Number)
    for (let x = h; x < 24; x++) {
      const s = `${String(x).padStart(2, '0')}:${String(x === h ? mm : 0).padStart(2, '0')}`
      if (s >= opens && s < closes && !past(d, s)) return s
    }
    return ''
  }
  const write = (d, a, b) => {
    if (!d) return onChange('')
    const [y, mo, dd] = d.split('-')
    const start = a && !past(d, a) ? a : firstStart(d)
    if (!start) return onChange('')
    const twoLater = `${String(Math.min(23, Number(start.slice(0, 2)) + 2)).padStart(2, '0')}:${start.slice(3)}`
    const end = b && b > start && b <= closes ? b : twoLater <= closes ? twoLater : closes
    onChange(`${dd}/${mo}/${y} ${start} – ${end}`)
  }
  // Today is offered only while a start is still possible before the desk closes.
  const min = firstStart(today) ? today : nextDay(today)
  const outside = m && (from < opens || to > closes)
  return (
    <Field
      label="Visit window"
      error={outside ? t("Outside the Block's hours") : undefined}
      helper={value && !m ? t('Written as: {value}', { value }) : hours ? t("Visits are planned within the Block's hours, {from} – {until}, from now on.", { from: opens, until: closes }) : undefined}
    >
      {(id) => (
        <div className="flex flex-col gap-2">
          <DatePicker id={id} clearable value={day} minDate={min} onChange={(d) => write(d, from, to)} />
          <TimeRangePicker
            value={{ start: from, end: to }}
            disabled={!day}
            minTime={opens}
            maxTime={closes}
            disabledTimes={(s) => past(day, s)}
            onChange={({ start, end }) => write(day, start, end)}
          />
        </div>
      )}
    </Field>
  )
}

function nextDay(isoDay) {
  const d = new Date(`${isoDay}T00:00:00Z`)
  d.setUTCDate(d.getUTCDate() + 1)
  return d.toISOString().slice(0, 10)
}

export default function MaintenanceDetail() {
  useMaintenanceLevels()
  const { id } = useParams()
  const base = useRoleBase()
  const navigate = useNavigate()
  const query = useQuery(
    ['maintenance', id],
    async ({ signal }) => {
      try {
        return await api.maintenance.get(id, { signal })
      } catch (err) {
        if (err?.status === 404) throw err
        // Fallback when an older backend instance throws 500 on non-furniture inspection findings (null condition in Map.of)
        const page = await api.maintenance.list({ q: id, pageSize: 20 }, { signal }).catch(() => null)
        const item = (page?.items ?? []).find((x) => String(x.id).toUpperCase() === String(id).toUpperCase())
        if (!item) throw err
        return {
          id: item.id,
          title: item.title,
          status: item.status,
          room: item.room,
          bed: null,
          category: item.category,
          location: 'Room',
          reportedAt: item.reportedAt,
          reporter: { name: t('Inspection'), role: 'Inspection' },
          urgency: isUrgentPriority(item.priority) ? 'Urgent' : 'Normal',
          priority: item.priority,
          staffMayEnter: true,
          description: item.title,
          photos: [],
          assignee: item.assignee,
          suggestedAssigneeId: null,
          visitWindow: null,
          events: [
            {
              who: 'CampusStay',
              role: 'System',
              at: item.reportedAt,
              text: t('Found in the inspection'),
              message: tr(item.title),
              internal: false,
            },
            ...(item.assignee
              ? [
                  {
                    who: 'CampusStay',
                    role: 'System',
                    at: item.reportedAt,
                    text: t('Assigned to {name}', { name: item.assignee.name }),
                    message: null,
                    internal: false,
                  },
                ]
              : []),
          ],
          roomSummary: null,
          slaDueAt: item.slaDueAt,
          furnitureItem: null,
          furnitureOptions: [],
          inspectionFinding: {
            condition: null,
            result: 'Fail',
            note: tr(item.title),
            runId: null,
            inspectedAt: item.reportedAt,
          },
          staff: [],
          furnitureItemFixed: true,
          visitHours: null,
        }
      }
    },
  )
  const options = useQuery(['maintenance-options', 'staff'], ({ signal }) => api.maintenance.options({ for: 'staff' }, { signal }))

  if (query.data) return <RequestDetail r={query.data} staff={query.data.staff ?? options.data?.staff ?? []} />
  return (
    <>
      <PageHeader
        breadcrumb={
          <div className="flex flex-wrap items-center gap-3">
            <Button variant="secondary" size="sm" icon={ArrowLeft} onClick={() => navigate(-1)}>
              {t('Back')}
            </Button>
            <Breadcrumb items={[{ label: 'Maintenance', to: `${base}/maintenance` }, { label: id }]} />
          </div>
        }
        title={id}
      />
      {query.loading ? (
        <LoadingState />
      ) : query.error?.status === 404 ? (
        <EmptyBlock icon={SearchX} title={t('{id} was not found', { id })} action={<Button to={`${base}/maintenance`}>Back to queue</Button>}>
          The request may belong to another block.
        </EmptyBlock>
      ) : (
        <ErrorState error={query.error} onRetry={query.reload} />
      )}
    </>
  )
}
