import test from 'node:test'
import assert from 'node:assert/strict'
import { demoOffset, isDemoServer, setDemoOffset, subscribeDemoOffset } from './demoTime.js'

const RealDate = globalThis.Date

test('patchesNoArgDate: now and new Date() run ahead by the offset', () => {
  setDemoOffset(86400)
  try {
    const ahead = Date.now() - RealDate.now()
    assert.ok(Math.abs(ahead - 86_400_000) < 1000, `ahead ${ahead}`)
    assert.ok(Math.abs(new Date().getTime() - RealDate.now() - 86_400_000) < 1000)
    assert.equal(demoOffset(), 86400)
  } finally {
    setDemoOffset(0)
  }
})

test('keepsExplicitDates: dates built from values do not move', () => {
  setDemoOffset(86400)
  try {
    assert.equal(new Date('2026-12-01T00:00:00Z').toISOString(), '2026-12-01T00:00:00.000Z')
    assert.equal(new Date(0).getTime(), 0)
    assert.equal(new Date(2026, 0, 1).getFullYear(), 2026)
    assert.equal(Date.UTC(2026, 0, 1), RealDate.UTC(2026, 0, 1))
    assert.equal(Date.parse('2026-12-01T00:00:00Z'), RealDate.parse('2026-12-01T00:00:00Z'))
  } finally {
    setDemoOffset(0)
  }
})

test('instanceofStillWorks', () => {
  setDemoOffset(3600)
  try {
    const d = new Date()
    assert.ok(d instanceof Date)
    assert.ok(d instanceof RealDate)
    assert.equal(typeof d.getFullYear(), 'number')
  } finally {
    setDemoOffset(0)
  }
})

test('dropsPatchWhenOffsetZero', () => {
  setDemoOffset(3600)
  setDemoOffset(0)
  assert.equal(globalThis.Date, RealDate)
  assert.equal(demoOffset(), 0)
})

test('subscribers hear changes only', () => {
  const heard = []
  const stop = subscribeDemoOffset((s) => heard.push(s))
  setDemoOffset(60, { demoServer: true })
  setDemoOffset(60, { demoServer: true })
  setDemoOffset(0, { demoServer: true })
  stop()
  setDemoOffset(120, { demoServer: true })
  setDemoOffset(0)
  assert.deepEqual(heard, [
    { seconds: 60, demoServer: true },
    { seconds: 0, demoServer: true },
  ])
})

test('ignores values that are not a number of seconds', () => {
  setDemoOffset(Number('abc'))
  assert.equal(demoOffset(), 0)
  assert.equal(globalThis.Date, RealDate)
})

test('a date made before the clock moved is still a Date', () => {
  const before = new Date('2026-12-01T00:00:00Z')
  setDemoOffset(3600)
  try {
    assert.ok(before instanceof Date)
  } finally {
    setDemoOffset(0)
  }
})

test('demoServerFollowsTheHeader', () => {
  setDemoOffset(0, { demoServer: true })
  assert.equal(isDemoServer(), true)
  assert.equal(globalThis.Date, RealDate)
  setDemoOffset(0, { demoServer: false })
  assert.equal(isDemoServer(), false)
  setDemoOffset(0)
  assert.equal(isDemoServer(), false)
})
