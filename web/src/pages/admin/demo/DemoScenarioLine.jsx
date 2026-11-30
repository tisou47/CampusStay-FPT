import { formatCurrency } from '@/lib/format'
import { t, tr } from '@/i18n'

// One scenario under a route step (spec "demo page tabs"): its code, then each account with its live records from
// GET /admin/demo/accounts — a student's latest Application, Allocation, Invoices and request; a back-office account
// shows its role (it is who operates the scenario).
// A back-office account's role, from its name (the scenario's role column names every role of the scenario).
const roleOf = (account) => (account.startsWith('admin') ? 'Admin' : account.startsWith('manager') ? 'Manager' : account.startsWith('staff') ? 'Staff' : null)

export default function DemoScenarioLine({ scenario }) {
  return (
    <div className="flex items-start gap-2.5 text-sm">
      <span className="mt-0.5 shrink-0 rounded bg-subtle px-1.5 py-0.5 font-semibold text-fg-secondary tabular-nums">{scenario.scenario}</span>
      <ul className="flex min-w-0 flex-col gap-1">
        {scenario.accounts.map((a) => (
          <li key={a.account} className="flex flex-wrap items-baseline gap-x-2 gap-y-0.5">
            <span className="font-semibold text-fg">{a.account}</span>
            {a.records.length === 0 ? (
              <span className="text-fg-tertiary">{/^[a-z]{2}\d{6}$/.test(a.account) ? t('No record in this stage') : tr(roleOf(a.account) ?? a.role)}</span>
            ) : (
              a.records.map((r) => (
                <span key={`${r.kind}-${r.id}`} className="text-fg-secondary">
                  · {tr(r.title)}: <span className="font-medium text-fg">{tr(r.status)}</span>
                  {r.amount != null && ` · ${formatCurrency(r.amount)}`}
                </span>
              ))
            )}
          </li>
        ))}
      </ul>
    </div>
  )
}

/** The scenarios of a step, or of the work running all through the Term. */
export function DemoScenarios({ scenarios = [] }) {
  if (scenarios.length === 0) return null
  return (
    <div className="mt-1 flex flex-col gap-1.5 rounded-md border border-line bg-canvas px-3 py-2">
      {scenarios.map((s) => (
        <DemoScenarioLine key={s.scenario} scenario={s} />
      ))}
    </div>
  )
}
