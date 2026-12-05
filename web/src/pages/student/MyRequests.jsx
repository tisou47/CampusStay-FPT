import { useEffect, useState } from 'react'
import { useSearchParams } from 'react-router'
import { Plus, Repeat, Users, Wrench } from 'lucide-react'
import { api } from '@/api/endpoints'
import { useMutation, useQuery } from '@/api/hooks'
import { useSession } from '@/app/session'
import { useToast } from '@/app/toast'
import { Button } from '@/components/ui/Button'
import { DetailRows, Note, ProgressTimeline } from '@/components/ui/Display'
import { Field, Textarea } from '@/components/ui/Field'
import { Drawer, Modal } from '@/components/ui/Overlay'
import { Pagination } from '@/components/ui/Pagination'
import { EmptyBlock, QueryState, TableStatus } from '@/components/ui/States'
import { Table, TBody, THead, Td, Th, Tr, stop } from '@/components/ui/Table'
import { Tabs } from '@/components/ui/Tabs'
import { StatusTag, Tag } from '@/components/ui/Tag'
import { formatDateTime } from '@/lib/format'
import { LateCheckInPanel } from './room/RoomAccessAndFinance'
import { ActivitySwitch, StatusList, StatusRow, StudentPage } from './shared'
import { t, tr } from '@/i18n'

// SCR-MNT-01 My Maintenance Requests (Figma 41:1522) — Maintenance and Room changes tabs.
// GET /students/me/requests?kind=maintenance|room-changes&termId&page&pageSize →
//   { items, total, counts: { maintenance, roomChanges }, room }
//   maintenance item: { id, title, location, category, reportedAt, status, assignee, visitWindow }
//   room-change item (next-Term requests: room change, swap):
//     { id, typeLabel, summary, submittedAt, status, decision: { note, at } | null, invoiceId, invitationId }
// GET /maintenance-requests/:id → { …item, room, description, events: [{ who, at, message }] }
// POST /maintenance-requests/:id/confirm { fixed, comment? } (comment: what is still wrong, read by Staff)

// reportedByYou false: the dormitory office opened it in the student's room (a room inspection finding). The student
// follows it (Staff come into the room) and, like the reporter, confirms the fix or reopens it.
const mine = (r) => r?.reportedByYou !== false
const canConfirm = (r) => r?.status === 'Resolved'

function MaintenanceStatus({ request }) {
  if (canConfirm(request)) return <Tag tone="success">Resolved · confirm the fix</Tag>
  return <StatusTag status={request.status} />
}

function progressOf(r) {
  const fixed = ['Resolved', 'Closed'].includes(r.status)
  if (!mine(r)) {
    return [
      { title: 'Found in a room inspection', time: formatDateTime(r.reportedAt), state: 'done' },
      {
        title: r.assignee ? t('Assigned to {name}', { name: r.assignee }) : 'Assigned to maintenance staff',
        time: r.status === 'Submitted' ? '—' : r.visitWindow ? t('Visit {window}', { window: r.visitWindow }) : 'Done',
        state: r.status === 'Submitted' ? 'current' : 'done',
      },
      { title: 'Fixed by maintenance staff', time: r.status === 'In progress' ? 'Work in progress' : fixed ? 'Done' : '—', state: fixed ? 'done' : ['Assigned', 'In progress'].includes(r.status) ? 'current' : 'upcoming' },
      { title: 'Confirmed by you', time: r.status === 'Closed' ? 'Closed' : '—', state: r.status === 'Closed' ? 'done' : r.status === 'Resolved' ? 'current' : 'upcoming' },
    ]
  }
  return [
    { title: 'Submitted', time: formatDateTime(r.reportedAt), state: 'done' },
    {
      title: r.assignee ? t('Assigned to {name}', { name: r.assignee }) : 'Assigned to maintenance staff',
      time: r.status === 'Submitted' ? 'Usually within 24 hours' : r.visitWindow ? t('Visit {window}', { window: r.visitWindow }) : 'Done',
      state: r.status === 'Submitted' ? 'current' : 'done',
    },
    { title: 'Fixed by maintenance staff', time: r.status === 'In progress' ? 'Work in progress' : '—', state: fixed ? 'done' : ['Assigned', 'In progress'].includes(r.status) ? 'current' : 'upcoming' },
    { title: 'Confirmed by you', time: r.status === 'Closed' ? 'Closed' : '—', state: r.status === 'Closed' ? 'done' : r.status === 'Resolved' ? 'current' : 'upcoming' },
  ]
}

/** Reopening asks what is still wrong, so Staff know what to fix (WEB-STU-10). */
function ReopenModal({ request, pending, onClose, onReopen }) {
  const [comment, setComment] = useState('')
  return (
    <Modal
      open={Boolean(request)}
      onClose={onClose}
      title={t('Reopen {id}?', { id: request?.id })}
      description="The request goes back to the maintenance staff."
      footer={
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="primary" disabled={pending} onClick={() => onReopen(request, comment.trim())}>
            {pending ? t('Saving…') : t('Reopen')}
          </Button>
        </>
      }
    >
      <Field label="What is still wrong?" helper="Optional. The maintenance staff read it.">
        {(id) => <Textarea id={id} rows={3} maxLength={500} value={comment} onChange={(e) => setComment(e.target.value)} />}
      </Field>
    </Modal>
  )
}

const canWithdraw = (r) => Boolean(r) && mine(r) && ['Submitted', 'Assigned'].includes(r.status)

function RequestDrawer({ id, onClose, onConfirm, confirming, onWithdraw }) {
  const query = useQuery(['maintenance', id], ({ signal }) => api.maintenance.get(id, { signal }), { enabled: Boolean(id) })
  const r = query.data
  const updates = (r?.events ?? []).filter((e) => e.message)
  return (
    <Drawer
      open={Boolean(id)}
      onClose={onClose}
      title={r ? tr(r.title) : 'Maintenance request'}
      description={r ? [r.id, tr(r.category), tr(r.location)].filter(Boolean).join(' · ') : id}
      footer={
        canConfirm(r) ? (
          <>
            <Button onClick={() => onConfirm(r, false)} disabled={confirming}>
              Not fixed yet
            </Button>
            <Button variant="primary" onClick={() => onConfirm(r, true)} disabled={confirming}>
              Confirm the fix
            </Button>
          </>
        ) : (
          <>
            {canWithdraw(r) && <Button onClick={() => onWithdraw(r)}>Withdraw request</Button>}
            <Button onClick={onClose}>Close</Button>
          </>
        )
      }
    >
      <QueryState query={query} compact>
        {(req) => (
          <div className="flex flex-col gap-6">
            <div className="flex items-center gap-3">
              <MaintenanceStatus request={req} />
              <span className="text-sm text-fg-tertiary">{t('Reported {date}', { date: formatDateTime(req.reportedAt) })}</span>
            </div>
            {!mine(req) && (
              <p className="rounded-lg bg-info-bg px-3 py-2.5 text-sm text-fg-secondary">
                {t('The dormitory office found this during a room inspection. Maintenance staff will come into your room to fix it.')}
              </p>
            )}
            <DetailRows
              rows={[
                ['Room', req.room ?? '—'],
                ['Location', req.location ? tr(req.location) : '—'],
                ['Category', req.category ?? '—'],
                ...(req.assignee ? [['Assigned to', req.assignee]] : []),
                ...(req.visitWindow ? [['Visit window', req.visitWindow]] : []),
                ['Description', req.description ? tr(req.description) : '—'],
              ]}
            />
            <div className="flex flex-col gap-3">
              <h3 className="text-h3 font-semibold text-fg">{t('Progress')}</h3>
              <ProgressTimeline events={progressOf(req)} />
            </div>
            {updates.length > 0 && (
              <div className="flex flex-col gap-3">
                <h3 className="text-h3 font-semibold text-fg">{t('Updates from the dormitory office')}</h3>
                {updates.map((e) => (
                  <div key={`${e.at}-${e.message}`} className="flex flex-col gap-0.5 rounded-lg bg-subtle px-3 py-2.5">
                    <p className="text-base text-fg">{tr(e.message)}</p>
                    <p className="text-sm text-fg-tertiary">
                      {e.who} · {formatDateTime(e.at)}
                    </p>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}
      </QueryState>
    </Drawer>
  )
}

export default function MyRequests() {
  const [params, setParams] = useSearchParams()
  const rawTab = params.get('tab')
  const tab = ['room-changes', 'swaps'].includes(rawTab)
    ? 'room-changes'
    : ['other', 'late-check-in'].includes(rawTab)
      ? 'other'
      : 'maintenance'
  const { term } = useSession()
  const { notify, notifyError } = useToast()
  // A maintenance notification links here with ?request=MR-… : that request opens at once.
  const [openId, setOpenId] = useState(() => params.get('request'))
  const linked = params.get('request')
  useEffect(() => {
    if (linked) setOpenId(linked)
  }, [linked])
  const closeRequest = () => {
    setOpenId(null)
    if (params.has('request')) {
      const next = new URLSearchParams(params)
      next.delete('request')
      setParams(next, { replace: true })
    }
  }
  const [page, setPage] = useState(1)
  const [pageSize, setPageSize] = useState(10)
  const query = useQuery(
    ['requests', tab === 'other' ? 'maintenance' : tab, term?.id, page, pageSize],
    ({ signal }) => api.me.requests({ kind: tab === 'other' ? 'maintenance' : tab, termId: term?.id, page, pageSize }, { signal }),
    { enabled: tab !== 'other' },
  )
  const lateCheckIn = useQuery(['late-check-in'], ({ signal }) => api.me.lateCheckIn(undefined, { signal }))
  const items = query.data?.items ?? []
  const counts = query.data?.counts

  const [reopening, setReopening] = useState(null)
  const confirm = useMutation((r, fixed, comment) => api.maintenance.confirm(r.id, comment ? { fixed, comment } : { fixed }), {
    invalidates: ['requests', 'maintenance', 'home'],
    onSuccess: (_, r, fixed) => {
      notify(fixed ? { title: 'Thanks for confirming', message: t('{id} is now closed.', { id: r.id }) } : { type: 'info', title: 'Request reopened', message: t('{id} goes back to the maintenance staff.', { id: r.id }) })
      setOpenId(null)
      setReopening(null)
    },
    onError: (e) => notifyError(e, 'Could not update the request'),
  })

  // Before the request deadline (M3) the student cancels their room change or the swap invitation they sent; it still
  // counts as their one request of the Term.
  const [cancelling, setCancelling] = useState(null)
  const cancel = useMutation((r) => (r.typeLabel === 'Swap' ? api.swaps.cancel(r.id) : api.roomChanges.cancel(r.id)), {
    invalidates: ['requests', 'home', 'allocation'],
    onSuccess: (_, r) => {
      notify({ title: 'Request cancelled', message: t('{id} is cancelled.', { id: r.id }) })
      setCancelling(null)
    },
    onError: (e) => notifyError(e, 'Could not cancel the request'),
  })

  const [withdrawing, setWithdrawing] = useState(null)
  const withdraw = useMutation((r) => api.maintenance.withdraw(r.id), {
    invalidates: ['requests', 'maintenance', 'home'],
    onSuccess: (_, r) => {
      notify({ title: 'Request withdrawn', message: t('{id} is now closed.', { id: r.id }) })
      setOpenId(null)
      setWithdrawing(null)
    },
    onError: (e) => notifyError(e, 'Could not update the request'),
  })

  const switchTab = (key) => {
    setPage(1)
    setParams(key === 'maintenance' ? {} : { tab: key })
  }

  return (
    <StudentPage
      title="Requests"
      mobileTitle="Activity"
      phoneTop={<ActivitySwitch current="requests" />}
      description={query.data?.room ? t('Maintenance and room-change requests for Room {room}.', { room: query.data.room }) : t('Maintenance and room-change requests.')}
      actions={
        tab === 'maintenance' ? (
          <Button variant="primary" size="lg" icon={Plus} to="/student/requests/maintenance/new">
            New maintenance request
          </Button>
        ) : tab === 'room-changes' ? (
          <>
            <Button size="lg" icon={Users} to="/student/requests/swap/new">
              Swap with a student
            </Button>
            <Button variant="primary" size="lg" icon={Plus} to="/student/requests/room-change/new">
              New room-change request
            </Button>
          </>
        ) : null
      }
    >
      <Tabs
        className="shrink-0"
        value={tab}
        onChange={switchTab}
        items={[
          { key: 'maintenance', label: 'Maintenance', count: counts?.maintenance },
          { key: 'room-changes', label: 'Room changes', count: counts?.roomChanges },
          { key: 'other', label: 'Other requests', count: lateCheckIn.data?.request ? 1 : undefined },
        ]}
      />

      {tab === 'other' ? (
        <LateCheckInPanel initialCompose={params.get('compose') === '1'} />
      ) : (
        <>
          {/* Phone: MOB-APP-01 Activity › Requests (Figma 56:441) — rows with the tag under the text,
              and a "Confirm fix" card for the first Resolved request. */}
          <QueryState
        query={query}
        compact
        className="lg:hidden"
        empty={
          tab === 'maintenance' ? (
            <EmptyBlock icon={Wrench} title="No maintenance requests" className="lg:hidden">
              Report a problem in your room and the maintenance staff will fix it.
            </EmptyBlock>
          ) : (
            <EmptyBlock icon={Repeat} title="No room changes yet" className="lg:hidden">
              Ask the dormitory office to move you to another room, or agree a swap with another student.
            </EmptyBlock>
          )
        }
      >
        {(data) => {
          const resolved = tab === 'maintenance' ? data.items.find(canConfirm) : null
          return (
            <div className="flex flex-col gap-3 lg:hidden">
              <StatusList>
                {tab === 'maintenance'
                  ? data.items.map((r) => (
                      <StatusRow
                        key={r.id}
                        icon={Wrench}
                        value={tr(r.title)}
                        note={[r.id, r.visitWindow ? t('visit {window}', { window: r.visitWindow }) : tr(r.location)].filter(Boolean).join(' · ')}
                        below={<MaintenanceStatus request={r} />}
                        onClick={() => setOpenId(r.id)}
                      />
                    ))
                  : data.items.map((r) => (
                      <StatusRow
                        key={r.id}
                        icon={Repeat}
                        value={r.typeLabel}
                        note={[r.id, tr(r.summary)].filter(Boolean).join(' · ')}
                        below={
                          <>
                            <StatusTag status={r.status} tone={r.status === 'Approved' ? 'success' : undefined} />
                            {r.invoiceId && (
                              <Button size="sm" variant="primary" to={`/student/invoices/${r.invoiceId}/pay`}>
                                Pay
                              </Button>
                            )}
                            {r.invitationId && (
                              <Button size="sm" variant="primary" to={`/student/requests/swap/invitations/${r.invitationId}`}>
                                Answer
                              </Button>
                            )}
                            {r.canChange && r.typeLabel !== 'Swap' && (
                              <Button size="sm" to="/student/requests/room-change/new">
                                Change
                              </Button>
                            )}
                            {r.canChange && (
                              <Button size="sm" onClick={() => setCancelling(r)}>
                                Cancel
                              </Button>
                            )}
                          </>
                        }
                      />
                    ))}
              </StatusList>
              {resolved && (
                <section className="flex flex-col gap-2 rounded-xl border border-green-100 bg-success-bg p-4">
                  <h2 className="text-base font-medium text-fg">{t('Is “{title}” fixed?', { title: tr(resolved.title) })}</h2>
                  <p className="text-sm text-fg-secondary">{t('Confirm to close {id}, or reopen it.', { id: resolved.id })}</p>
                  <div className="flex gap-2 pt-1 *:flex-1">
                    <Button size="lg" onClick={() => setReopening(resolved)} disabled={confirm.pending}>
                      Reopen
                    </Button>
                    <Button variant="primary" size="lg" onClick={() => confirm.run(resolved, true)} disabled={confirm.pending}>
                      Confirm fixed
                    </Button>
                  </div>
                </section>
              )}
            </div>
          )
        }}
      </QueryState>

      {tab === 'maintenance' ? (
        <Table size="lg" fill className="max-lg:hidden">
          <THead>
            <tr>
              <Th className="w-40">Request</Th>
              <Th>Title</Th>
              <Th className="w-35">Category</Th>
              <Th className="w-44">Reported</Th>
              <Th className="w-55">Status</Th>
              <Th className="w-26">
                <span className="sr-only">{t('Actions')}</span>
              </Th>
            </tr>
          </THead>
          <TBody>
            <TableStatus query={query} colSpan={6} emptyIcon={Wrench} emptyTitle="No maintenance requests" emptyText="Report a problem in your room and the maintenance staff will fix it." />
            {items.map((r) => (
              <Tr key={r.id} onClick={() => setOpenId(r.id)} className="[&>td]:h-15">
                <Td className="font-medium text-fg-brand">{r.id}</Td>
                <Td>
                  <div className="flex flex-col gap-0.5">
                    <span className="font-medium">{tr(r.title)}</span>
                    <span className="text-sm text-fg-tertiary">{tr(r.location)}</span>
                  </div>
                </Td>
                <Td>{tr(r.category)}</Td>
                <Td>{formatDateTime(r.reportedAt)}</Td>
                <Td>
                  <MaintenanceStatus request={r} />
                </Td>
                <Td onClick={stop}>
                  {canConfirm(r) ? (
                    <Button onClick={() => setOpenId(r.id)}>
                      Confirm
                    </Button>
                  ) : (
                    <Button variant="text" onClick={() => setOpenId(r.id)}>
                      View
                    </Button>
                  )}
                </Td>
              </Tr>
            ))}
          </TBody>
        </Table>
      ) : (
        <Table size="lg" fill className="max-lg:hidden">
          <THead>
            <tr>
              <Th className="w-40">Request</Th>
              <Th className="w-44">Type</Th>
              <Th>Details</Th>
              <Th className="w-44">Submitted on</Th>
              <Th className="w-55">Status</Th>
            </tr>
          </THead>
          <TBody>
            <TableStatus query={query} colSpan={5} emptyIcon={Repeat} emptyTitle="No room changes yet" emptyText="Ask the dormitory office to move you to another room, or agree a swap with another student." />
            {items.map((r) => (
              <Tr key={r.id} className="[&>td]:h-15">
                <Td className="font-medium text-fg-brand">{r.id}</Td>
                <Td>{tr(r.typeLabel)}</Td>
                <Td>
                  <div className="flex flex-col gap-0.5">
                    <span className="text-fg-secondary">{tr(r.summary)}</span>
                    {r.decision && (
                      <span className="text-sm text-fg-tertiary">
                        {tr(r.decision.note)} · {formatDateTime(r.decision.at)}
                      </span>
                    )}
                  </div>
                </Td>
                <Td>{formatDateTime(r.submittedAt)}</Td>
                <Td>
                  <div className="flex items-center gap-3">
                    <StatusTag status={r.status} tone={r.status === 'Approved' ? 'success' : undefined} />
                    {r.invoiceId && (
                      <Button size="sm" variant="primary" to={`/student/invoices/${r.invoiceId}/pay`}>
                        Pay
                      </Button>
                    )}
                    {r.invitationId && (
                      <Button size="sm" variant="primary" to={`/student/requests/swap/invitations/${r.invitationId}`}>
                        Answer
                      </Button>
                    )}
                    {r.canChange && r.typeLabel !== 'Swap' && (
                      <Button size="sm" to="/student/requests/room-change/new">
                        Change
                      </Button>
                    )}
                    {r.canChange && (
                      <Button size="sm" onClick={() => setCancelling(r)}>
                        Cancel
                      </Button>
                    )}
                  </div>
                </Td>
              </Tr>
            ))}
          </TBody>
        </Table>
      )}

      <div className="flex shrink-0 flex-col gap-3 lg:flex-row lg:items-center lg:justify-between lg:gap-4">
        {tab === 'maintenance' ? <Note className="items-center">{t('Track requests on the Android app too. Submitting new requests is done here on the web.')}</Note> : <span />}
        <Pagination
          total={query.data?.total ?? 0}
          page={page}
          pageSize={pageSize}
          onChange={setPage}
          onPageSizeChange={(n) => {
            setPageSize(n)
            setPage(1)
          }}
        />
      </div>
        </>
      )}

      <RequestDrawer id={openId} onClose={closeRequest} onConfirm={(r, fixed) => (fixed ? confirm.run(r, true) : setReopening(r))} confirming={confirm.pending} onWithdraw={setWithdrawing} />
      <Modal
        open={Boolean(withdrawing)}
        onClose={() => setWithdrawing(null)}
        title={t('Withdraw {id}?', { id: withdrawing?.id })}
        description="Nobody has started on it. The request is closed and nobody comes."
        footer={
          <>
            <Button onClick={() => setWithdrawing(null)}>Cancel</Button>
            <Button variant="primary" disabled={withdraw.pending} onClick={() => withdraw.run(withdrawing)}>
              Withdraw request
            </Button>
          </>
        }
      />
      <Modal
        open={Boolean(cancelling)}
        onClose={() => setCancelling(null)}
        title={t('Cancel {id}?', { id: cancelling?.id })}
        description="It still counts as your one request of this term: you cannot send another one."
        footer={
          <>
            <Button onClick={() => setCancelling(null)}>Keep it</Button>
            <Button variant="danger" disabled={cancel.pending} onClick={() => cancel.run(cancelling)}>
              Cancel request
            </Button>
          </>
        }
      />
      {reopening && <ReopenModal request={reopening} pending={confirm.pending} onClose={() => setReopening(null)} onReopen={(r, comment) => confirm.run(r, false, comment)} />}
    </StudentPage>
  )
}
