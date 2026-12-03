/*
 * Walking routes on the campus map: the walkways (and the paved rings they join) as a graph, and the shortest way
 * between two places along it. Plan metres, no imports from the 3D scene (node can test it).
 */
import { RING, partPolygon, parts, ringed } from './geometry.js'

const WALK_SPEED = 75 // metres a minute

const dist = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1])

function closestOnSegment(p, a, b) {
  const dx = b[0] - a[0]
  const dy = b[1] - a[1]
  const k = Math.max(0, Math.min(1, ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / (dx * dx + dy * dy || 1)))
  return { point: [a[0] + k * dx, a[1] + k * dy], k }
}

/** The walkway graph: nodes (plan points) and edges (neighbour lists with lengths). */
export function buildGraph(walkways, features) {
  const nodes = []
  const edges = []
  const node = (p) => {
    const found = nodes.findIndex((q) => dist(p, q) < 0.5)
    if (found >= 0) return found
    nodes.push(p)
    edges.push([])
    return nodes.length - 1
  }
  const link = (i, j) => {
    if (i === j || edges[i].some((e) => e.to === j)) return
    const d = dist(nodes[i], nodes[j])
    edges[i].push({ to: j, d })
    edges[j].push({ to: i, d })
  }

  // Each walkway segment, split where another walkway's end meets it.
  const splits = walkways.map((w) => w.points.slice(1).map(() => []))
  for (const w of walkways) {
    for (const end of [w.points[0], w.points.at(-1)]) {
      walkways.forEach((o, wi) => {
        if (o === w) return
        for (let s = 1; s < o.points.length; s++) {
          const { point, k } = closestOnSegment(end, o.points[s - 1], o.points[s])
          if (dist(end, point) <= o.width / 2 + w.width / 2 + 1.5) splits[wi][s - 1].push({ k, point, end })
        }
      })
    }
  }
  walkways.forEach((w, wi) => {
    for (let s = 1; s < w.points.length; s++) {
      const stops = [{ k: 0, point: w.points[s - 1] }, ...splits[wi][s - 1], { k: 1, point: w.points[s] }].sort((a, b) => a.k - b.k)
      for (let i = 1; i < stops.length; i++) link(node(stops[i - 1].point), node(stops[i].point))
      // The end that met this segment is joined to it.
      for (const sp of splits[wi][s - 1]) link(node(sp.point), node(sp.end))
    }
  })

  // The paved rings round the round halls and the garden: a loop of points the walkways that reach them join.
  for (const f of features.filter(ringed)) {
    const r = f.size[0] / 2 + RING / 2
    const loop = Array.from({ length: 24 }, (_, i) => node([f.at[0] + Math.cos((i / 24) * Math.PI * 2) * r, f.at[1] + Math.sin((i / 24) * Math.PI * 2) * r]))
    loop.forEach((n, i) => link(n, loop[(i + 1) % loop.length]))
    for (const w of walkways) {
      for (const end of [w.points[0], w.points.at(-1)]) {
        if (dist(end, f.at) <= f.size[0] / 2 + RING + 1.5) {
          const nearest = loop.reduce((best, n) => (dist(nodes[n], end) < dist(nodes[best], end) ? n : best), loop[0])
          link(node(end), nearest)
        }
      }
    }
  }
  // Only the largest connected part counts as the network: a ring no walkway reaches stays apart.
  const part = new Array(nodes.length).fill(-1)
  let biggest = -1
  let biggestSize = 0
  for (let start = 0, id = 0; start < nodes.length; start++, id++) {
    if (part[start] >= 0) continue
    const stack = [start]
    part[start] = id
    let size = 0
    while (stack.length) {
      const u = stack.pop()
      size++
      for (const e of edges[u]) if (part[e.to] < 0) (part[e.to] = id), stack.push(e.to)
    }
    if (size > biggestSize) (biggestSize = size), (biggest = id)
  }
  return { nodes, edges, main: part.map((p) => p === biggest) }
}

/** Where one walks up to a place: the point of its outline nearest to the walkway graph, and that graph node. */
export function doorOf(graph, f) {
  const outline = parts(f).flatMap((p) => partPolygon(f, p, p.r != null && ringed(f) ? RING / 2 : 0.5))
  let best = { d: Infinity, node: 0, door: f.at }
  graph.nodes.forEach((n, i) => {
    if (!graph.main[i]) return
    for (let k = 0; k < outline.length; k++) {
      const { point } = closestOnSegment(n, outline[k], outline[(k + 1) % outline.length])
      const d = dist(n, point)
      if (d < best.d) best = { d, node: i, door: point }
    }
  })
  return best
}

/** Shortest path between two graph nodes (Dijkstra): the node indices, or null. */
function shortest(graph, from, to) {
  const n = graph.nodes.length
  const d = new Array(n).fill(Infinity)
  const prev = new Array(n).fill(-1)
  const done = new Array(n).fill(false)
  d[from] = 0
  for (;;) {
    let u = -1
    for (let i = 0; i < n; i++) if (!done[i] && d[i] < Infinity && (u < 0 || d[i] < d[u])) u = i
    if (u < 0 || u === to) break
    done[u] = true
    for (const e of graph.edges[u]) {
      if (d[u] + e.d < d[e.to]) {
        d[e.to] = d[u] + e.d
        prev[e.to] = u
      }
    }
  }
  if (d[to] === Infinity) return null
  const path = []
  for (let v = to; v >= 0; v = prev[v]) path.unshift(v)
  return path
}

/**
 * The way from one place to another along the walkways: { points (plan), metres, minutes }, or null when one of them
 * has no way in. The route starts and ends at the places' doors.
 */
export function route(graph, from, to) {
  const a = doorOf(graph, from)
  const b = doorOf(graph, to)
  const path = shortest(graph, a.node, b.node)
  if (!path) return null
  const points = [a.door, ...path.map((i) => graph.nodes[i]), b.door]
  const metres = points.slice(1).reduce((sum, p, i) => sum + dist(points[i], p), 0)
  return { points, metres: Math.round(metres / 10) * 10, minutes: Math.max(1, Math.round(metres / WALK_SPEED)) }
}

/** A place standing for the east gate (where the east promenade meets the road), as a start when one has no room. */
export function gateOf(walkways) {
  const w = walkways.find((x) => x.name === 'east promenade') ?? walkways[0]
  const end = w.points.at(-1)
  return { id: 'gate', kind: 'gate', shape: 'round', size: [1, 1], rot: 0, at: end }
}
