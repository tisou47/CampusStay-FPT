// The demo scenarios placed on the demo route (spec "demo page tabs"): each route step lists its scenarios (D03, D04 …)
// with their accounts and live records; scenarios no step names run all through the Term ("ongoing").

/** Accounts ({ scenario, account, role, records }) → [{ scenario, accounts }], in the order the accounts come. */
function byScenario(accounts) {
  const out = new Map()
  for (const a of accounts) {
    if (!out.has(a.scenario)) out.set(a.scenario, { scenario: a.scenario, accounts: [] })
    out.get(a.scenario).accounts.push(a)
  }
  return out
}

/**
 * `route`: the steps of GET /admin/demo/clock, `scenarios` a space-separated list of codes; `accounts`: the items of
 * GET /admin/demo/accounts. Returns `steps` (step number → its scenarios that have accounts, in the step's order) and
 * `ongoing` (the scenarios of no step, by code).
 */
export function groupScenarios(route, accounts) {
  const all = byScenario(accounts)
  const steps = new Map()
  const named = new Set()
  for (const step of route) {
    const codes = (step.scenarios ?? '').split(/\s+/).filter(Boolean)
    codes.forEach((c) => named.add(c))
    const found = codes.map((c) => all.get(c)).filter(Boolean)
    if (found.length > 0) steps.set(step.step, found)
  }
  const ongoing = [...all.values()].filter((s) => !named.has(s.scenario)).sort((a, b) => a.scenario.localeCompare(b.scenario))
  return { steps, ongoing }
}
