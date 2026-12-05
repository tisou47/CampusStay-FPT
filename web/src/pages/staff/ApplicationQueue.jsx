import { useEffect, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router'
import { Check, Download, FileText } from 'lucide-react'
import { api } from '@/api/endpoints'
import { useMutation, useQuery } from '@/api/hooks'
import { useScopeQuery, useSession } from '@/app/session'
import { useToast } from '@/app/toast'
import { PageHeader } from '@/components/layout/BackOfficeLayout'
import { Button } from '@/components/ui/Button'
import { Checkbox } from '@/components/ui/Choice'
import { FilterSelect, SearchInput } from '@/components/ui/Field'
import { Pagination } from '@/components/ui/Pagination'
import { TableStatus } from '@/components/ui/States'
import { Table, TBody, THead, Td, Th, Tr, TwoLine, stop } from '@/components/ui/Table'
import { StatusTag, Tag } from '@/components/ui/Tag'
import { formatDateTime } from '@/lib/format'
import { useRoleBase } from '@/lib/useRoleBase'
import { useCatalog } from '@/pages/student/apply/wizard'
import { t, tr } from '@/i18n'

// SCR-APP-10 Application Queue (Figma 22:2)
// GET /applications?termId&block&q&status&roomTypeId&roomClassId&submittedWithin&page&pageSize →
//   { items: [{ id, studentName, studentCode, pair, roomTypeName, roomClassName, depositStatus, depositPaidAt, status }], total,
//     counts: { Submitted, 'Under Review', Approved, Waitlisted, Rejected, Expired } }
// POST /applications/bulk-review { ids, decision: 'Approved' }

const statusFilters = [
  { value: 'Submitted,Under Review', label: 'Submitted or under review' },
  { value: '', label: 'All' },
  ...['Submitted', 'Under Review', 'Approved', 'Allocated', 'Not placed', 'Waitlisted', 'Rejected', 'Expired', 'Forfeited', 'Cancelled'].map((s) => ({ value: s, label: s })),
]
const countTones = { Submitted: 'info', 'Under Review': 'info', Approved: 'info', Allocated: 'success', 'Not placed': 'warning', Waitlisted: 'warning', Rejected: 'error', Expired: 'neutral', Forfeited: 'neutral' }
const reviewable = (r) => ['Submitted', 'Under Review'].includes(r.status)

export default function ApplicationQueue() {
  const navigate = useNavigate()
  const base = useRoleBase()
  const [params] = useSearchParams()
  const scope = useScopeQuery()
  const { terms, setTermId } = useSession()
  const { notify, notifyError } = useToast()
  const catalog = useCatalog()
  const [q, setQ] = useState('')
  const [search, setSearch] = useState('')
  const [status, setStatus] = useState(params.get('status') ?? 'Submitted,Under Review')
  const [roomTypeId, setRoomTypeId] = useState('')
  const [roomClassId, setRoomClassId] = useState('')
  const [submittedWithin, setSubmittedWithin] = useState('')
  const [selected, setSelected] = useState(() => new Set())
  const [page, setPage] = useState(1)
  const [pageSize, setPageSize] = useState(20)

  // Search waits until typing pauses.
  useEffect(() => {
    const t = setTimeout(() => {
      setSearch(q.trim())
      setPage(1)
    }, 300)
    return () => clearTimeout(t)
  }, [q])

  const filters = { ...scope, q: search, status, roomTypeId, roomClassId, submittedWithin, page, pageSize }
  const query = useQuery(['applications', filters], ({ signal }) => api.applications.list(filters, { signal }))
  const items = query.data?.items ?? []
  const counts = query.data?.counts ?? {}
  // The work list counts every Term, this page one: an empty page says which other Term has Applications waiting.
  const empty = query.data?.total === 0 && status === 'Submitted,Under Review'
  const elsewhere = useQuery(
    ['applications', 'other-terms', scope, terms.map((x) => x.id)],
    async ({ signal }) => {
      const others = await Promise.all(
        terms.filter((x) => x.id !== scope.termId).map(async (x) => ({ ...x, waiting: (await api.applications.list({ ...scope, termId: x.id, status, page: 1, pageSize: 1 }, { signal })).total })),
      )
      return others.filter((x) => x.waiting > 0)
    },
    { enabled: empty },
  )

  const selectable = items.filter(reviewable)
  const selectedVisible = selectable.filter((r) => selected.has(r.id))
  const allChecked = selectable.length > 0 && selectedVisible.length === selectable.length
  const toggle = (id) =>
    setSelected((s) => {
      const next = new Set(s)
      if (next.has(id)) next.delete(id)
      else next.add(id)
      return next
    })
  const filter = (set) => (e) => {
    set(e.target.value)
    setPage(1)
  }

  const approve = useMutation((ids) => api.applications.bulkReview({ ids, decision: 'Approved' }), {
    invalidates: ['applications', 'dashboard'],
    onSuccess: (r) => {
      setSelected(new Set())
      // Counts what the server approved: another Manager may have decided some of them meanwhile (WEB-OPS-30).
      notify({
        title: t(r.approved === 1 ? '{n} Application approved' : '{n} applications approved', { n: r.approved }),
        message: r.skipped ? t('{n} skipped: decided by someone else.', { n: r.skipped }) : 'They join the next assignment run.',
      })
    },
    onError: (e) => notifyError(e, 'Could not approve the applications'),
  })
  const exporting = useMutation(() => api.exports.download('applications', { ...filters, page: undefined, pageSize: undefined }, 'applications.csv'), {
    onError: (e) => notifyError(e, 'Export failed'),
  })

  return (
    <>
      <PageHeader
        title="Applications"
        actions={
          <>
            <Button icon={Download} onClick={() => exporting.run()} disabled={exporting.pending}>
              Export
            </Button>
            <Button variant="primary" icon={Check} onClick={() => approve.run(selectedVisible.map((r) => r.id))} disabled={!selectedVisible.length || approve.pending}>
              {t('Approve selected ({n})', { n: selectedVisible.length })}
            </Button>
          </>
        }
      />

      <div className="flex shrink-0 flex-wrap items-center gap-3">
        <SearchInput wrapperClassName="w-70" aria-label={t('Search')} placeholder="Student name or code, application" value={q} onChange={(e) => setQ(e.target.value)} />
        <FilterSelect
          label="Status"
          value={status}
          onChange={(v) => filter(setStatus)({ target: { value: v } })}
          options={statusFilters}
        />
        <FilterSelect
          label="Room type"
          value={roomTypeId}
          onChange={(v) => filter(setRoomTypeId)({ target: { value: v } })}
          options={[{ value: '', label: 'All' }, ...(catalog.data?.roomTypes ?? []).map((type) => ({ value: type.id, label: tr(type.name) }))]}
        />
        <FilterSelect
          label="Room tier"
          value={roomClassId}
          onChange={(v) => filter(setRoomClassId)({ target: { value: v } })}
          options={[{ value: '', label: 'All' }, ...(catalog.data?.roomClasses ?? []).map((c) => ({ value: c.id, label: tr(c.name) }))]}
        />
        <FilterSelect
          label="Submitted"
          value={submittedWithin}
          onChange={(v) => filter(setSubmittedWithin)({ target: { value: v } })}
          options={[
            { value: '', label: 'Any time' },
            { value: '24h', label: 'Last 24 hours' },
            { value: '7d', label: 'Last 7 days' },
          ]}
        />
      </div>

      <div className="flex shrink-0 flex-wrap items-center gap-2">
        {Object.entries(countTones).map(([s, tone]) => (
          <Tag key={s} tone={tone}>
            {tr(s)} {counts[s] ?? '—'}
          </Tag>
        ))}
      </div>

      {empty &&
        elsewhere.data?.map((x) => (
          <div key={x.id} role="status" className="flex shrink-0 flex-wrap items-center gap-3 text-base text-fg">
            {t('{n} applications wait for review in {term}.', { n: x.waiting, term: x.name })}
            <Button onClick={() => setTermId(x.id)}>
              {t('Show {term}', { term: x.name })}
            </Button>
          </div>
        ))}

      <Table fill>
        <THead>
          <tr>
            <Th className="w-4">
              <Checkbox
                aria-label={t('Select all')}
                checked={allChecked}
                indeterminate={!allChecked && selectedVisible.length > 0}
                onChange={() => setSelected(allChecked ? new Set() : new Set(selectable.map((r) => r.id)))}
              />
            </Th>
            <Th className="w-40">Application ID</Th>
            <Th className="w-48">Student</Th>
            <Th className="w-24">Room type</Th>
            <Th className="w-26">Room tier</Th>
            <Th className="w-22">Deposit</Th>
            <Th className="w-40">Deposit paid</Th>
            <Th>Status</Th>
            <Th className="w-18">
              <span className="sr-only">{t('Actions')}</span>
            </Th>
          </tr>
        </THead>
        <TBody>
          <TableStatus query={query} colSpan={9} emptyIcon={FileText} emptyTitle="No applications match these filters" />
          {items.map((r) => (
            <Tr key={r.id} selected={selected.has(r.id)} onClick={() => navigate(`${base}/applications/${r.id}`)}>
              <Td onClick={stop}>
                <Checkbox aria-label={t('Select {id}', { id: r.id })} checked={selected.has(r.id)} disabled={!reviewable(r)} onChange={() => toggle(r.id)} />
              </Td>
              <Td className="font-medium whitespace-nowrap text-fg-brand">{r.id}</Td>
              <Td>
                <TwoLine primary={r.studentName} secondary={r.pair ? `${r.studentCode} · ${t('pair')}` : r.studentCode} />
              </Td>
              <Td>{tr(r.roomTypeName)}</Td>
              <Td>{tr(r.roomClassName)}</Td>
              <Td>
                <StatusTag status={r.depositStatus} />
              </Td>
              <Td>{formatDateTime(r.depositPaidAt)}</Td>
              <Td>
                <StatusTag status={r.status} />
              </Td>
              <Td onClick={stop}>
                <Button variant="text" to={`${base}/applications/${r.id}`}>
                  Review
                </Button>
              </Td>
            </Tr>
          ))}
        </TBody>
      </Table>

      <div className="flex shrink-0 justify-end">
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
  )
}
