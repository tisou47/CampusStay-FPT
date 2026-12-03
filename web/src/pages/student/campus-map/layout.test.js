// The campus map's layout: no two features touch, and every feature stands inside the site.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { RING, TRACK_PAD, featureDistance, lineDistance, obstacles, pointInPolygon, pointLineDistance, polygons, ringed, trackOval } from './geometry.js'

const layout = JSON.parse(fs.readFileSync(new URL('./campus-layout.json', import.meta.url), 'utf8'))
const GAP = 3 // metres of open ground between any two features

test('no two features of the campus map overlap or touch', () => {
  const clashes = []
  const list = layout.features
  for (let i = 0; i < list.length; i++) {
    for (let j = i + 1; j < list.length; j++) {
      const d = featureDistance(list[i], list[j])
      if (d < GAP) clashes.push(`${list[i].id} × ${list[j].id}: ${d.toFixed(1)} m`)
    }
  }
  assert.deepEqual(clashes, [])
})

test('every feature of the campus map stands inside the site', () => {
  const outside = layout.features.filter((f) => polygons(f).some((poly) => poly.some((p) => !pointInPolygon(p, layout.boundary)))).map((f) => f.id)
  assert.deepEqual(outside, [])
})

test('each dormitory Block letter is used once', () => {
  const letters = layout.features.filter((f) => f.block).map((f) => f.block)
  assert.equal(new Set(letters).size, letters.length)
})

const walkways = layout.walkways
const roadEdge = [...layout.boundary, layout.boundary[0]]

test('no walkway runs over a building, a court or the track', () => {
  const clashes = []
  for (const w of walkways) {
    for (const f of layout.features) {
      const d = Math.min(...obstacles(f).map((poly) => lineDistance(w.points, poly)))
      if (d < w.width / 2 + 0.5) clashes.push(`${w.name} × ${f.id}: ${d.toFixed(1)} m`)
    }
  }
  assert.deepEqual(clashes, [])
})

test('every walkway stays inside the site', () => {
  const outside = walkways.filter((w) => w.points.some((p) => !pointInPolygon(p, layout.boundary) && pointLineDistance(p, roadEdge) > 1)).map((w) => w.name)
  assert.deepEqual(outside, [])
})

test('every walkway end leads somewhere: a door, a paved ring, another walkway or the road', () => {
  const meets = (w, end) => {
    if (pointLineDistance(end, roadEdge) <= 2) return true
    if (walkways.some((o) => o !== w && pointLineDistance(end, o.points) <= o.width / 2 + 1)) return true
    return layout.features.some((f) => {
      if (ringed(f)) return Math.hypot(end[0] - f.at[0], end[1] - f.at[1]) <= f.size[0] / 2 + RING + 1
      if (f.shape === 'track') return lineDistance([end, end], trackOval(f, TRACK_PAD)) <= w.width / 2 + 2
      return polygons(f).some((poly) => lineDistance([end, end], poly) <= w.width / 2 + 4.5)
    })
  }
  const dead = walkways.flatMap((w) => [w.points[0], w.points.at(-1)].filter((end) => !meets(w, end)).map((end) => `${w.name} at ${end}`))
  assert.deepEqual(dead, [])
})
