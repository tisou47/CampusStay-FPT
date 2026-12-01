/*
 * Footprints of the campus map's features, shared by the 3D scene, the flat plan and the overlap test (no imports, so
 * node can run the test). Plan metres: x east, y north; a feature's parts are in its own frame (x along its length),
 * then rotated by `rot` degrees and moved to `at`.
 */

/** Space a staggered dormitory's segments are pushed sideways (metres). */
export const STAGGER = 2.5

/** A feature as simple parts in its own frame: rectangles { cx, cy, w, d } and circles { cx, cy, r }. */
export function parts(f) {
  const [w, d] = f.size
  if (f.shape === 'round') return [{ cx: 0, cy: 0, r: w / 2 }]
  if (f.shape === 'comb') {
    // Segments one after another along the length, pushed left and right in turn.
    const n = f.segments ?? 3
    const len = w / n
    return Array.from({ length: n }, (_, i) => ({ cx: -w / 2 + len * (i + 0.5), cy: i % 2 ? STAGGER : -STAGGER, w: len + 0.01, d }))
  }
  return [{ cx: 0, cy: 0, w, d }]
}

const turn = (f) => {
  const a = ((f.rot ?? 0) * Math.PI) / 180
  const c = Math.cos(a)
  const s = Math.sin(a)
  return ([x, y]) => [f.at[0] + x * c - y * s, f.at[1] + x * s + y * c]
}

/** A part's outline in plan coordinates, `grow` metres larger all round. */
export function partPolygon(f, p, grow = 0) {
  const to = turn(f)
  if (p.r != null) {
    return Array.from({ length: 32 }, (_, i) => {
      const a = (i / 32) * Math.PI * 2
      return to([p.cx + Math.cos(a) * (p.r + grow), p.cy + Math.sin(a) * (p.r + grow)])
    })
  }
  const hw = p.w / 2 + grow
  const hd = p.d / 2 + grow
  return [[-hw, -hd], [hw, -hd], [hw, hd], [-hw, hd]].map(([x, y]) => to([p.cx + x, p.cy + y]))
}

/** Every part of a feature as plan polygons. */
export const polygons = (f, grow = 0) => parts(f).map((p) => partPolygon(f, p, grow))

/** How far the running track reaches beyond the pitch (metres). */
export const TRACK_PAD = 6
/** Width of the paved ring round a round hall or the round garden (metres). */
export const RING = 6

/** True for the features drawn with a paved ring round them. */
export const ringed = (f) => f.shape === 'round' && (f.kind === 'service' || f.kind === 'green')

/** A rounded oval round the pitch, `pad` metres out, as a closed list of plan points. */
export function trackOval(f, pad, steps = 24) {
  const [w, d] = f.size
  const r = d / 2 + pad
  const half = w / 2 - d / 2
  const a = ((f.rot ?? 0) * Math.PI) / 180
  const pts = []
  for (let i = 0; i <= steps; i++) {
    const t = -Math.PI / 2 + (i / steps) * Math.PI
    pts.push([half + Math.cos(t) * r, Math.sin(t) * r])
  }
  for (let i = 0; i <= steps; i++) {
    const t = Math.PI / 2 + (i / steps) * Math.PI
    pts.push([-half + Math.cos(t) * r, Math.sin(t) * r])
  }
  return pts.map(([x, y]) => [f.at[0] + x * Math.cos(a) - y * Math.sin(a), f.at[1] + x * Math.sin(a) + y * Math.cos(a)])
}

/** The ground a feature takes beyond its walls: part of the paved ring round a hall; the track is its own outline. */
export function apron(f) {
  if (f.shape === 'round' && f.kind === 'service') return 4
  return 0
}

/** What a feature takes on the ground, for spacing: the track round the pitch, or its parts grown by the apron. */
export const groundPolygons = (f) => (f.shape === 'track' ? [trackOval(f, TRACK_PAD)] : polygons(f, apron(f)))

/** What a walkway must keep off: walls, sports surfaces and the track. Paved rings and gardens are paving it may join. */
export function obstacles(f) {
  if (f.shape === 'track') return [trackOval(f, TRACK_PAD)]
  if (ringed(f)) return polygons(f, f.kind === 'service' ? -0.5 : -1)
  return polygons(f)
}

/** Shortest distance between a polyline and a polygon; 0 when they cross or the line is inside. */
export function lineDistance(line, poly) {
  let best = Infinity
  for (let i = 1; i < line.length; i++) {
    const a = line[i - 1]
    const b = line[i]
    if (pointInPolygon(a, poly) || pointInPolygon(b, poly)) return 0
    for (let j = 0; j < poly.length; j++) {
      const c = poly[j]
      const d = poly[(j + 1) % poly.length]
      if (segmentsCross(a, b, c, d)) return 0
      best = Math.min(best, segmentDistance(a, c, d), segmentDistance(b, c, d), segmentDistance(c, a, b), segmentDistance(d, a, b))
    }
  }
  return best
}

/** Shortest distance from a point to a polyline. */
export function pointLineDistance(p, line) {
  let best = Infinity
  for (let i = 1; i < line.length; i++) best = Math.min(best, segmentDistance(p, line[i - 1], line[i]))
  return best
}

export function pointInPolygon([x, y], poly) {
  let hit = false
  for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
    const [xi, yi] = poly[i]
    const [xj, yj] = poly[j]
    if (yi > y !== yj > y && x < ((xj - xi) * (y - yi)) / (yj - yi) + xi) hit = !hit
  }
  return hit
}

function segmentDistance(p, a, b) {
  const dx = b[0] - a[0]
  const dy = b[1] - a[1]
  const k = Math.max(0, Math.min(1, ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / (dx * dx + dy * dy || 1)))
  return Math.hypot(p[0] - (a[0] + k * dx), p[1] - (a[1] + k * dy))
}

function segmentsCross(a, b, c, d) {
  const o = (p, q, r) => Math.sign((q[0] - p[0]) * (r[1] - p[1]) - (q[1] - p[1]) * (r[0] - p[0]))
  return o(a, b, c) !== o(a, b, d) && o(c, d, a) !== o(c, d, b)
}

/** Shortest distance between two polygons; 0 when they touch or overlap. */
export function polygonDistance(P, Q) {
  if (P.some((p) => pointInPolygon(p, Q)) || Q.some((q) => pointInPolygon(q, P))) return 0
  let best = Infinity
  for (let i = 0; i < P.length; i++) {
    const a = P[i]
    const b = P[(i + 1) % P.length]
    for (let j = 0; j < Q.length; j++) {
      const c = Q[j]
      const d = Q[(j + 1) % Q.length]
      if (segmentsCross(a, b, c, d)) return 0
      best = Math.min(best, segmentDistance(a, c, d), segmentDistance(b, c, d), segmentDistance(c, a, b), segmentDistance(d, a, b))
    }
  }
  return best
}

/** Shortest distance between two features, counting the ground each takes round its walls. */
export function featureDistance(f, g) {
  let best = Infinity
  for (const P of groundPolygons(f)) for (const Q of groundPolygons(g)) best = Math.min(best, polygonDistance(P, Q))
  return best
}
