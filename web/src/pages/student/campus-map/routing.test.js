// Walking routes on the campus map: every place can be reached along the walkways.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { buildGraph, gateOf, route } from './routing.js'

const layout = JSON.parse(fs.readFileSync(new URL('./campus-layout.json', import.meta.url), 'utf8'))
const graph = buildGraph(layout.walkways, layout.features)

test('every place on the campus map can be reached on foot from the east gate', () => {
  const gate = gateOf(layout.walkways)
  const unreachable = layout.features.filter((f) => !route(graph, gate, f)).map((f) => f.id)
  assert.deepEqual(unreachable, [])
})

test('from every dormitory there is a way to every other place, of a sensible length', () => {
  const problems = []
  for (const from of layout.features.filter((f) => f.kind === 'dorm')) {
    for (const to of layout.features) {
      if (to === from) continue
      const r = route(graph, from, to)
      if (!r) problems.push(`${from.id} → ${to.id}: no way`)
      else if (r.metres > 900) problems.push(`${from.id} → ${to.id}: ${r.metres} m`)
    }
  }
  assert.deepEqual(problems, [])
})
