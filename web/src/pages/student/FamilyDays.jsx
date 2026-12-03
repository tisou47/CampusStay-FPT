import { useNavigate } from 'react-router'
import { HeartHandshake } from 'lucide-react'
import { api } from '@/api/endpoints'
import { useQuery } from '@/api/hooks'
import { Note } from '@/components/ui/Display'
import { EmptyBlock, QueryState, TableStatus } from '@/components/ui/States'
import { Table, TBody, THead, Td, Th, Tr } from '@/components/ui/Table'
import { StatusTag } from '@/components/ui/Tag'
import { formatDateTimeRange, formatTime } from '@/lib/format'
import { t } from '@/i18n'
import { ActivitySwitch, StatusList, StatusRow, StudentPage } from './shared'
import { familyDayStatusLabel } from '@/lib/familyDayStatus'

// SCR-VIS-04 Family Days — Student (ADR-29, contract A-69): the Family Days of the Block the student lives in, and
// those they registered guests for. Families meet residents in a common area: never in the Rooms, never overnight.
// GET /students/me/family-days → { resident, items: [{ id, block, title, area, status, registrationOpensAt,
//   registrationClosesAt, startsAt, endsAt, registration: { status, slotId, slotStartsAt, slotEndsAt, guests } | null }] }

export default function FamilyDays() {
  const navigate = useNavigate()
  const query = useQuery(['my-family-days'], ({ signal }) => api.me.familyDays(undefined, { signal }))
  const items = query.data?.items ?? []
  const emptyText =
    query.data && !query.data.resident
      ? t('Family Days are for students who live in the dormitory.')
      : t('When a manager plans one for your block, you will be told.')
  const registration = (d) =>
    d.registration &&
    (d.registration.status === 'Approved'
      ? t('{n} guests registered for {time}', {
          n: d.registration.guests,
          time: formatTime(d.registration.slotStartsAt),
        })
      : t('Registration cancelled'))
  return (
    <StudentPage
      title="Family Days"
      description="Invite your family to visit you in the common area of your block."
      phoneTop={<ActivitySwitch current="family-days" />}
    >
      {/* Phone: rows like the Android app. Desktop: a table like Requests and Applications. */}
      <div className="lg:hidden">
        <QueryState
          query={query}
          isEmpty={(d) => d.items.length === 0}
          empty={
            <EmptyBlock icon={HeartHandshake} title="No Family Day yet">
              {emptyText}
            </EmptyBlock>
          }
        >
          {(data) => (
            <>
              <StatusList>
                {data.items.map((d) => (
                  <StatusRow
                    key={d.id}
                    icon={HeartHandshake}
                    value={d.title}
                    note={[formatDateTimeRange(d.startsAt, d.endsAt), d.area].filter(Boolean).join(' · ')}
                    below={
                      <>
                        <StatusTag status={d.status}>{familyDayStatusLabel(d.status)}</StatusTag>
                        {d.registration && <span className="text-sm text-fg-secondary">{registration(d)}</span>}
                      </>
                    }
                    to={`/student/family-days/${d.id}`}
                  />
                ))}
              </StatusList>
            </>
          )}
        </QueryState>
      </div>
      <Table size="lg" fill className="max-lg:hidden">
        <THead>
          <tr>
            <Th>Family Day</Th>
            <Th className="w-72">Time</Th>
            <Th className="w-40">Status</Th>
            <Th className="w-64">Your registration</Th>
          </tr>
        </THead>
        <TBody>
          <TableStatus
            query={query}
            colSpan={4}
            rows={items}
            emptyIcon={HeartHandshake}
            emptyTitle="No Family Day yet"
            emptyText={emptyText}
          />
          {items.map((d) => (
            <Tr key={d.id} onClick={() => navigate(`/student/family-days/${d.id}`)} className="[&>td]:h-15">
              <Td>
                <div className="flex flex-col gap-0.5">
                  <span className="font-medium">{d.title}</span>
                  {d.area && <span className="text-sm text-fg-tertiary">{d.area}</span>}
                </div>
              </Td>
              <Td>{formatDateTimeRange(d.startsAt, d.endsAt)}</Td>
              <Td>
                <StatusTag status={d.status}>{familyDayStatusLabel(d.status)}</StatusTag>
              </Td>
              <Td className="text-fg-secondary">{registration(d) || '—'}</Td>
            </Tr>
          ))}
        </TBody>
      </Table>
      {items.length > 0 && <Note>{t('Guests stay in the common area of the block. They may not enter the rooms or stay overnight.')}</Note>}
    </StudentPage>
  )
}
