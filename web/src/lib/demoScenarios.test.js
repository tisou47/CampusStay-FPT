import test from 'node:test'
import assert from 'node:assert/strict'
import { groupScenarios } from './demoScenarios.js'

const route = [
  { step: 2, scenarios: 'D03 D04' },
  { step: 4, scenarios: 'D03' },
  { step: 9, scenarios: 'D10 D12' },
  { step: 14, scenarios: '' },
]
const accounts = [
  { scenario: 'D02', account: 'manager01', role: 'Manager', records: [] },
  { scenario: 'D03', account: 'se220001', role: 'Student', records: [{ kind: 'application', status: 'Submitted' }] },
  { scenario: 'D03', account: 'manager01', role: 'Manager', records: [] },
  { scenario: 'D04', account: 'se210002', role: 'Student', records: [] },
  { scenario: 'D06', account: 'staffa02', role: 'Staff', records: [] },
  { scenario: 'D10', account: 'se200007', role: 'Student', records: [] },
]

test('scenarioInSeveralSteps', () => {
  const { steps } = groupScenarios(route, accounts)
  assert.deepEqual(steps.get(2).map((s) => s.scenario), ['D03', 'D04'])
  assert.deepEqual(steps.get(4).map((s) => s.scenario), ['D03'])
  assert.deepEqual(steps.get(9).map((s) => s.scenario), ['D10'])
  assert.equal(steps.get(14), undefined)
})

test('ongoingCollectsTheRest', () => {
  const { ongoing } = groupScenarios(route, accounts)
  assert.deepEqual(ongoing.map((s) => s.scenario), ['D02', 'D06'])
})

test('accountsKeepTheirOrder', () => {
  const { steps } = groupScenarios(route, accounts)
  assert.deepEqual(steps.get(2)[0].accounts.map((a) => a.account), ['se220001', 'manager01'])
})

test('empty inputs', () => {
  const { steps, ongoing } = groupScenarios([], [])
  assert.equal(steps.size, 0)
  assert.deepEqual(ongoing, [])
})
