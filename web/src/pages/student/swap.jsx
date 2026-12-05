import { api } from '@/api/endpoints'
import { useQuery } from '@/api/hooks'
import { useSession } from '@/app/session'
import { Card, Divider } from '@/components/ui/Display'
import { QueryState } from '@/components/ui/States'
import { t, tr } from '@/i18n'

// Shared pieces of SCR-REQ-03 Room Swap – Specific Student.

/** The student's current Allocation, from GET /students/me/allocation. */
export function useMyAllocation() {
  const { term } = useSession()
  return useQuery(['allocation', term?.id], ({ signal }) => api.me.allocation({ termId: term?.id }, { signal }))
}

/** The Bed the student holds for the next Term (swaps are of next-Term Beds, spec §6.10). */
export function YourRoomNow() {
  const query = useMyAllocation()
  return (
    <Card padding="lg" className="flex w-full shrink-0 flex-col lg:w-90 gap-3 self-start">
      <h2 className="text-h3 font-semibold text-fg">{t('Your bed next term')}</h2>
      <QueryState
        query={query}
        compact
        isEmpty={(d) => !d?.nextTerm?.room}
        empty={<p className="text-base text-fg-secondary">{t('Swaps open with the requests window, when your bed is kept for the next term.')}</p>}
      >
        {({ nextTerm: n }) =>
          [
            ['Term', n.term?.name ?? '—'],
            ['Room and bed', t('{room} · Bed {bed}', { room: n.room, bed: n.bed })],
            ['Type / tier', `${tr(n.roomTypeName) || '—'} · ${tr(n.roomClassName) || '—'}`],
          ].map(([label, value]) => (
            <div key={label} className="flex justify-between gap-4 text-base">
              <span className="text-fg-secondary">{t(label)}</span>
              <span className="text-fg">{value}</span>
            </div>
          ))
        }
      </QueryState>
      <Divider />
      <p className="text-sm text-fg-tertiary">{t('A swap takes effect at the start of the next term. Same-block swaps are approved by staff; cross-block swaps by a manager.')}</p>
    </Card>
  )
}
