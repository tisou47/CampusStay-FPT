/*
 * The campus map's data: the layout traced from the official renders (campus-layout.json, plan metres, x east and
 * y north), the kinds of place with their colours, and the link from the system's Blocks (A-H) to the dormitories.
 */
import layout from './campus-layout.json'
import { getLang } from '@/i18n'
import { parts, pointInPolygon, polygons } from './geometry'

export const FLOOR_HEIGHT = 3.6

/** Kinds of place, in the order of the legend; colour is used for selection, the list and the flat plan. */
export const KINDS = [
  { id: 'dorm', label: 'Dormitories', color: '#f28c38' },
  { id: 'academic', label: 'Lecture halls', color: '#3b82f6' },
  { id: 'service', label: 'Services & multi-purpose', color: '#a855f7' },
  { id: 'utility', label: 'Technical', color: '#64748b' },
  { id: 'sport', label: 'Sports', color: '#22a55a' },
  { id: 'parking', label: 'Parking', color: '#475569' },
  { id: 'green', label: 'Green spaces', color: '#4caf50' },
]
export const kindOf = (id) => KINDS.find((k) => k.id === id) ?? KINDS[0]

const xs = layout.boundary.map((p) => p[0])
const ys = layout.boundary.map((p) => p[1])
/** The middle of the site; the 3D world is centred on it. */
export const CENTER = [(Math.min(...xs) + Math.max(...xs)) / 2, (Math.min(...ys) + Math.max(...ys)) / 2]
export const EXTENT = [Math.max(...xs) - Math.min(...xs), Math.max(...ys) - Math.min(...ys)]
export const BOUNDS = { minX: Math.min(...xs), maxX: Math.max(...xs), minY: Math.min(...ys), maxY: Math.max(...ys) }

/** Plan point (metres) → world [x, z]: x stays east, plan y (north) becomes -z. */
export const toWorld = ([x, y]) => [x - CENTER[0], -(y - CENTER[1])]

export const boundary = layout.boundary
export const walkways = layout.walkways
export const river = layout.river
export const source = layout.source
export const siteArea = layout.siteArea

const areaOf = (f) => Math.round(parts(f).reduce((sum, p) => sum + (p.r != null ? Math.PI * p.r * p.r : p.w * p.d * (f.shape === 'court' ? 0.92 : 1)), 0))

export const features = layout.features.map((f) => ({
  ...f,
  height: f.floors ? f.floors * FLOOR_HEIGHT + 0.6 : 0,
  world: toWorld(f.at),
  area: areaOf(f),
}))

export const featureName = (f) => (f ? f.name[getLang()] ?? f.name.en : '')

/** The dormitory that stands for a Block of the system (A-H), or null. */
export const featureForBlock = (code) => (code ? features.find((f) => f.block && f.block === String(code).trim().toUpperCase()) ?? null : null)

export const inside = pointInPolygon

function distanceToPolyline(p, line) {
  let best = Infinity
  for (let i = 1; i < line.length; i++) {
    const [ax, ay] = line[i - 1]
    const [bx, by] = line[i]
    const dx = bx - ax
    const dy = by - ay
    const k = Math.max(0, Math.min(1, ((p[0] - ax) * dx + (p[1] - ay) * dy) / (dx * dx + dy * dy || 1)))
    best = Math.min(best, Math.hypot(p[0] - (ax + k * dx), p[1] - (ay + k * dy)))
  }
  return best
}

export const distanceToBoundary = (p) => distanceToPolyline(p, [...boundary, boundary[0]])

const seeded = (seed) => () => {
  seed = (seed * 1664525 + 1013904223) % 4294967296
  return seed / 4294967296
}

const footprints = features.map((f) => polygons(f, f.kind === 'green' ? 1 : f.shape === 'round' && f.kind === 'service' ? 8 : 4))
const onBuiltGround = (p) => footprints.some((list) => list.some((poly) => pointInPolygon(p, poly)))
const onWalkway = (p, margin) => walkways.some((w) => distanceToPolyline(p, w.points) < w.width / 2 + margin)

/** Trees on the open ground of the site, the same every time: [x, y, scale]. Rows line the walkways first. */
export function treeSpots(count = 560) {
  const rand = seeded(20250618)
  const out = []
  const free = (p, gap) => inside(p, boundary) && distanceToBoundary(p) > 3 && !onBuiltGround(p) && !onWalkway(p, 1.5) && !out.some((q) => Math.hypot(q[0] - p[0], q[1] - p[1]) < gap)
  // Rows of trees along both sides of each walkway, one every 9 m.
  for (const w of walkways) {
    for (let i = 1; i < w.points.length; i++) {
      const [ax, ay] = w.points[i - 1]
      const [bx, by] = w.points[i]
      const len = Math.hypot(bx - ax, by - ay)
      const nx = -(by - ay) / len
      const ny = (bx - ax) / len
      for (let s = 4; s < len; s += 9) {
        for (const side of [-1, 1]) {
          const off = w.width / 2 + 2.5
          const p = [ax + ((bx - ax) * s) / len + nx * off * side, ay + ((by - ay) * s) / len + ny * off * side]
          if (free(p, 5)) out.push([p[0], p[1], 0.7 + rand() * 0.25])
        }
      }
    }
  }
  for (let tries = 0; out.length < count && tries < count * 60; tries++) {
    const p = [BOUNDS.minX + rand() * EXTENT[0], BOUNDS.minY + rand() * EXTENT[1]]
    if (free(p, 5.5)) out.push([p[0], p[1], 0.75 + rand() * 0.55])
  }
  return out
}

/** Dense woods round the campus, kept off the road and the river: [x, y, scale]. */
export function forestSpots(count = 1100) {
  const rand = seeded(84000)
  const out = []
  const m = 190
  for (let tries = 0; out.length < count && tries < count * 30; tries++) {
    const p = [BOUNDS.minX - m + rand() * (EXTENT[0] + 2 * m), BOUNDS.minY - m + rand() * (EXTENT[1] + 2 * m)]
    if (inside(p, boundary) || inside(p, river) || distanceToBoundary(p) < 20) continue
    out.push([p[0], p[1], 1.1 + rand() * 0.9])
  }
  return out
}
