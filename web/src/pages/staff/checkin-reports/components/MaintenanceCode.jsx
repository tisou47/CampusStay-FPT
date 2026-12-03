import { Link, useLocation } from 'react-router'
import { Wrench } from 'lucide-react'
import { useSession } from '@/app/session'
import { Tooltip } from '@/components/ui/Tooltip'
import { t } from '@/i18n'
import { cx } from '@/lib/cx'

/** The portal the page is in ('/staff' or '/manager'): a Manager's link stays in the Manager portal. */
export function usePortal() {
  const { pathname } = useLocation()
  const first = pathname.split('/')[1]
  return first ? `/${first}` : '/staff'
}

/**
 * A Maintenance Request's code from a check-in inventory. Staff open only the requests assigned to them (user
 * decision 25/11/2026), so for Staff a request handled by someone else (or nobody yet) is shown, not linked: the
 * link would end on "This Maintenance Request does not exist".
 */
export function MaintenanceCode({ code, assigneeId, assignee, icon = true, className }) {
  const portal = usePortal()
  const { user } = useSession()
  const mine = user?.role !== 'staff' || (assigneeId != null && String(assigneeId) === String(user?.id))
  const label = (
    <>
      {icon && <Wrench size={12} aria-hidden="true" className="shrink-0 text-fg-brand" />}
      <span className="font-mono font-semibold">{code}</span>
    </>
  )
  if (mine) {
    return (
      <Link to={`${portal}/maintenance/${code}`} className={cx('inline-flex items-center gap-1 text-fg-brand underline hover:text-fg', className)}>
        {label}
      </Link>
    )
  }
  const why = assignee ? t('Handled by {name}', { name: assignee }) : t('Not assigned yet: a Manager assigns it')
  return (
    <Tooltip label={why}>
      <span tabIndex={0} aria-label={`${code} · ${why}`} className={cx('inline-flex cursor-default items-center gap-1 text-fg-secondary', className)}>
        {label}
      </span>
    </Tooltip>
  )
}

/**
 * Report 1 follows its repairs (user decision 02/12/2026): under an item the record found Worn, Damaged or Missing,
 * the request it opened and where it stands; once repaired, when, and what the record said when it was made.
 * `item` is a row of diffReports().
 */
export function RecordRepair({ item, formatDateTime, conditionName, tr }) {
  const raw = item.raw
  if (!raw.recordRequestCode) return null
  const sameMaint = raw.maintenanceCode === raw.recordRequestCode
  const assigneeId = raw.recordAssigneeId ?? (sameMaint ? raw.maintenanceAssigneeId : null)
  const assignee = raw.recordAssignee ?? (sameMaint ? raw.maintenanceAssignee : null)
  return (
    <div className="flex flex-col items-start gap-0.5 text-xs">
      <MaintenanceCode code={raw.recordRequestCode} assigneeId={assigneeId} assignee={assignee} />
      {item.repaired ? (
        <>
          <span className="inline-flex flex-wrap items-center gap-1 text-success-fg">
            {t('Repaired')}
            {raw.recordRepairedAt && <span className="text-fg-secondary tabular-nums">· {formatDateTime(raw.recordRepairedAt)}</span>}
          </span>
          {item.baseMade && <span className="text-fg-secondary">{t('When the record was made: {value}', { value: conditionName(item.baseMade) })}</span>}
        </>
      ) : (
        <span className="text-warning-fg">
          {raw.recordRequestStatus === 'Resolved' ? t('Resolved · waiting for the residents to confirm') : tr(raw.recordRequestStatus ?? 'In progress')}
        </span>
      )}
    </div>
  )
}
