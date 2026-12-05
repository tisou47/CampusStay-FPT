import { Bed, CreditCard, Repeat, Users } from 'lucide-react'
import { Button } from '@/components/ui/Button'
import { Alert, Card } from '@/components/ui/Display'
import { StatusTag } from '@/components/ui/Tag'
import { formatDate, formatDateTime, formatVnd } from '@/lib/format'
import { t, tr } from '@/i18n'
import { InfoRow } from './RoomAccessAndFinance'

/**
 * The next Term (spec §6.10, spec 2026-12-05): where the student stays, the next-Term fee, and while the requests
 * window is open the requests that change it (room change, swap). Every resident keeps their Bed at M2; not paying
 * the next-Term fee by M7 releases it (there is no extension or end of stay).
 */
export function NextTermCard({ data }) {
  const n = data.nextTerm
  if (!n) {
    return (
      <Card padding="lg" className="flex shrink-0 flex-col gap-3">
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <Repeat size={16} aria-hidden="true" className="text-fg-secondary" />
            <h2 className="text-h3 font-semibold text-fg">{t('Next term plan')}</h2>
          </div>
          <StatusTag status="Upcoming" tone="neutral" />
        </div>
        <p className="text-sm text-fg-secondary">
          {t('Registration for the next term is not open yet. You will be notified when room change and swap requests become available before the current term ends.')}
        </p>
        <div className="flex flex-wrap items-center gap-2 pt-1">
          <Button variant="default" size="sm" icon={Repeat} to="/student/requests">
            {t('View submitted requests')}
          </Button>
          <Button variant="text" size="sm" to="/student/requests/room-change/new">
            {t('Room change info')}
          </Button>
        </div>
      </Card>
    )
  }
  const w = n.window
  const filing = Boolean(w?.filing)

  return (
    <Card padding="lg" className="flex shrink-0 flex-col gap-3.5">
      <div className="flex items-center justify-between gap-3">
        <h2 className="text-h3 font-semibold text-fg">{t('Next term · {term}', { term: n.term?.name })}</h2>
        <StatusTag status={n.state} />
      </div>
      {n.state === 'Not continuing' ? (
        <Alert type="warning" title="No bed for the next term">
          {t('Reason: {reason}.', { reason: tr(n.endReason) })} {n.checkOutBy && t('Check out at the desk by {date}.', { date: formatDate(n.checkOutBy) })}
        </Alert>
      ) : (
        <>
          <InfoRow icon={Bed} label="Your bed next term" value={`${t('{room} · Bed {bed}', { room: n.room, bed: n.bed })} · ${tr(n.roomTypeName)} · ${tr(n.roomClassName)}`} />
          {n.termPrice != null && <InfoRow icon={CreditCard} label="Next-term fee" value={formatVnd(n.termPrice)} />}
          <p className="text-sm text-fg-secondary">
            {t('Your bed is kept for the next term. Pay the next-term fee when it is issued to keep it; unpaid, it is released and you check out when this term ends.')}
          </p>
          {n.fee && (
            <div className="flex flex-col gap-2.5 rounded-lg bg-subtle px-4 py-3">
              <div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
                <span className="text-base font-semibold whitespace-nowrap text-fg tabular">{formatVnd(n.fee.amount)}</span>
                {n.fee.status === 'Unpaid' ? (
                  <span className="text-sm whitespace-nowrap text-fg-secondary tabular">{t('Due {date}', { date: formatDateTime(n.fee.dueAt) })}</span>
                ) : (
                  <StatusTag status={n.fee.status} />
                )}
              </div>
              {n.fee.status === 'Unpaid' && (
                <Button variant="primary" size="lg" icon={CreditCard} block to={`/student/invoices/${n.fee.invoiceId}/pay`}>
                  Pay next-term fee
                </Button>
              )}
            </div>
          )}
        </>
      )}
      {w && (
        <p className="text-sm text-fg-tertiary">
          {filing
            ? t('Requests for the next term are open until {date}.', { date: formatDateTime(w.closesAt) })
            : t('Requests for the next term closed on {date}.', { date: formatDateTime(w.closesAt) })}
        </p>
      )}
      {filing && n.state !== 'Not continuing' && (
        <div className="flex flex-col gap-2 pt-1">
          {n.state === 'Continuing' && (
            <>
              <Button tip="Ask for another room from next term. Staff decide; nothing is charged now." size="md" block icon={Repeat} to="/student/requests/room-change/new">
                Change room next term
              </Button>
              <Button tip="Invite another resident to exchange beds with you from next term." size="md" block icon={Users} to="/student/requests/swap/new">
                Swap beds for next term
              </Button>
            </>
          )}
        </div>
      )}
    </Card>
  )
}
