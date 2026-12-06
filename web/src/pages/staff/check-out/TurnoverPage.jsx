import { useState } from 'react'
import { ClipboardCheck } from 'lucide-react'
import { api } from '@/api/endpoints'
import { useMutation, useQuery } from '@/api/hooks'
import { useScopeQuery } from '@/app/session'
import { useToast } from '@/app/toast'
import { PageHeader } from '@/components/layout/BackOfficeLayout'
import { Button } from '@/components/ui/Button'
import { Select } from '@/components/ui/Field'
import { QueryState } from '@/components/ui/States'
import { Table, TBody, THead, Td, Th, Tr } from '@/components/ui/Table'
import { Tag } from '@/components/ui/Tag'
import { formatDateTime, formatNumber } from '@/lib/format'
import { t } from '@/i18n'

const CONDITIONS = ['Good', 'Worn', 'Damaged', 'Missing']

/** Rooms Staff should visit at the turnover (spec 2026-12-06 R5), the check-out reports side by side. */
export default function TurnoverPage() {
  const scope = useScopeQuery()
  const query = useQuery(['turnover', scope], () => api.checkOutFurniture.turnover(scope))

  return (
    <div className="flex flex-col gap-4 pb-8">
      <PageHeader
        title="Rooms to check"
        description="Rooms everyone left, or whose check-out reports disagree. Your record of a Room verifies the reports it contradicts."
      />
      <QueryState query={query} empty={<p className="text-fg-secondary">{t('No Room to check.')}</p>}>
        {(data) => data.items.map((room) => <RoomCard key={room.room} room={room} block={scope.block} />)}
      </QueryState>
    </div>
  )
}

function RoomCard({ room, block }) {
  const { notify, notifyError } = useToast()
  const itemIds = [...new Set(room.reports.flatMap((r) => Object.keys(r.items)))]
  // An item starts at the condition every report gives it; where they disagree Staff must choose.
  const agreed = (id) => {
    const seen = [...new Set(room.reports.map((r) => r.items[id]).filter(Boolean))]
    return seen.length === 1 ? seen[0] : ''
  }
  const [record, setRecord] = useState(() => Object.fromEntries(itemIds.map((id) => [id, agreed(id)])))
  const missing = itemIds.some((id) => !record[id])
  const save = useMutation(
    () =>
      api.checkOutFurniture.recordRoom(room.room, block, {
        items: itemIds.map((id) => ({ itemId: id, condition: record[id] })),
      }),
    {
      invalidates: ['turnover', 'check-out', 'check-out-furniture', 'refunds'],
      onSuccess: (res) => notify({ title: t('Room recorded'), message: t('{n} reports corrected.', { n: res?.corrected ?? 0 }) }),
      onError: (e) => notifyError(e, 'Could not record the Room'),
    },
  )

  return (
    <section className="flex flex-col gap-3 rounded-lg border border-line bg-surface p-6">
      <div className="flex flex-wrap items-center gap-2">
        <ClipboardCheck size={18} strokeWidth={1.5} aria-hidden="true" className="text-fg-brand" />
        <h2 className="text-h3 font-semibold text-fg">{t('Room {room}', { room: room.room })}</h2>
        {room.reasons.map((r) => (
          <Tag key={r} tone="warning">{t(r)}</Tag>
        ))}
      </div>
      <Table>
        <THead>
          <Tr>
            <Th>{t('Item')}</Th>
            {room.reports.map((r) => (
              <Th key={r.allocationId}>
                {r.student}
                <div className="text-xs font-normal text-fg-secondary">{formatDateTime(r.checkedOutAt)}</div>
              </Th>
            ))}
            <Th>{t('Your record')}</Th>
          </Tr>
        </THead>
        <TBody>
          <Tr>
            <Td>{t('Electricity · Water')}</Td>
            {room.reports.map((r) => (
              <Td key={r.allocationId} className="tabular">
                {formatNumber(r.electricity)} · {formatNumber(r.water)}
              </Td>
            ))}
            <Td />
          </Tr>
          {itemIds.map((id) => (
            <Tr key={id}>
              <Td>{`#${id}`}</Td>
              {room.reports.map((r) => (
                <Td key={r.allocationId}>{r.items[id] ?? '—'}</Td>
              ))}
              <Td>
                <Select
                  aria-label={t('Your record')}
                  value={record[id] ?? ''}
                  options={[{ value: '', label: t('Choose') }, ...CONDITIONS.map((c) => ({ value: c, label: c }))]}
                  onChange={(e) => setRecord((m) => ({ ...m, [id]: e.target.value }))}
                />
              </Td>
            </Tr>
          ))}
        </TBody>
      </Table>
      <div>
        <Button variant="primary" disabled={save.pending || missing} onClick={() => save.run()}>
          {t('Save my record of the Room')}
        </Button>
      </div>
    </section>
  )
}
