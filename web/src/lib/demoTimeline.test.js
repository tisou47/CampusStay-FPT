import test from 'node:test'
import assert from 'node:assert/strict'
import { nowPct, placeMilestones } from './demoTimeline.js'

const at = (day, minutes = 0) => new Date(Date.UTC(2026, 11, day, 0, minutes)).toISOString()

test('placeMilestones spreads by time', () => {
  const placed = placeMilestones([
    { key: 'a', at: at(1) },
    { key: 'b', at: at(11) },
    { key: 'c', at: at(21) },
  ])
  assert.deepEqual(placed.map((m) => Math.round(m.leftPct)), [0, 50, 100])
})

test('placeMilestones keeps a minimum gap', () => {
  const placed = placeMilestones([
    { key: 'a', at: at(1) },
    { key: 'b', at: at(1, 1) },
    { key: 'c', at: at(1, 2) },
    { key: 'd', at: at(30) },
  ])
  for (let i = 1; i < placed.length; i++) assert.ok(placed[i].leftPct - placed[i - 1].leftPct >= 6 - 1e-9, `gap ${i}`)
  assert.ok(placed.at(-1).leftPct <= 100)
})

test('placeMilestones alternates label rows', () => {
  const placed = placeMilestones([{ key: 'a', at: at(1) }, { key: 'b', at: at(2) }, { key: 'c', at: at(3) }])
  assert.deepEqual(placed.map((m) => m.row), [0, 1, 0])
})

test('placeMilestones handles one milestone and none', () => {
  assert.deepEqual(placeMilestones([]), [])
  assert.equal(placeMilestones([{ key: 'a', at: at(1) }])[0].leftPct, 0)
})

test('nowPct places now between the milestones and clamps', () => {
  const ms = [{ key: 'a', at: at(1) }, { key: 'b', at: at(21) }]
  assert.equal(Math.round(nowPct(ms, new Date(at(11)))), 50)
  assert.equal(nowPct(ms, new Date(at(0))), 0)
  assert.equal(nowPct(ms, new Date(at(29))), 100)
  assert.equal(nowPct([], new Date()), 0)
})

test('nowPct follows the gap-adjusted positions', () => {
  const placed = placeMilestones([{ key: 'a', at: at(1) }, { key: 'b', at: at(1, 1) }, { key: 'c', at: at(30) }])
  const now = new Date(at(1, 1))
  assert.ok(Math.abs(nowPct(placed, now) - placed[1].leftPct) < 1e-6)
})
