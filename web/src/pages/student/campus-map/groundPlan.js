/*
 * The campus ground as one painted site plan (a canvas texture laid under the 3D blocks): grass with patches, the road
 * round the site with its kerbs and centre line, red brick walkways with light kerbs, paved rings round the round halls,
 * the running track, light paving round every building and marked parking bays, and a fine grain over all of it.
 */
import { BOUNDS, CENTER, boundary, features, river, walkways } from './mapData'
import { RING, TRACK_PAD, parts, polygons, ringed, trackOval } from './geometry'

export const MARGIN = 230 // metres of woods painted round the site
const PX = 4 // pixels per metre (the texture stays under 4096 px a side)

export const PLAN = {
  minX: BOUNDS.minX - MARGIN,
  maxX: BOUNDS.maxX + MARGIN,
  minY: BOUNDS.minY - MARGIN,
  maxY: BOUNDS.maxY + MARGIN,
}
PLAN.width = PLAN.maxX - PLAN.minX
PLAN.height = PLAN.maxY - PLAN.minY
/** The painted area's middle in plan metres (the ground plane is centred there). */
PLAN.center = [(PLAN.minX + PLAN.maxX) / 2, (PLAN.minY + PLAN.maxY) / 2]

const toPx = ([x, y]) => [(x - PLAN.minX) * PX, (PLAN.maxY - y) * PX]

function seeded(seed) {
  return () => {
    seed = (seed * 1664525 + 1013904223) % 4294967296
    return seed / 4294967296
  }
}

function pathOf(g, poly, close = true) {
  g.beginPath()
  poly.forEach((p, i) => {
    const [x, y] = toPx(p)
    if (i === 0) g.moveTo(x, y)
    else g.lineTo(x, y)
  })
  if (close) g.closePath()
}

function blotches(g, rand, count, colors, minR, maxR, clip) {
  g.save()
  if (clip) {
    pathOf(g, clip)
    g.clip()
  }
  for (let i = 0; i < count; i++) {
    g.fillStyle = colors[Math.floor(rand() * colors.length)]
    g.beginPath()
    g.arc(rand() * g.canvas.width, rand() * g.canvas.height, (minR + rand() * (maxR - minR)) * PX, 0, Math.PI * 2)
    g.fill()
  }
  g.restore()
}

/** The road just outside the boundary, as a closed ring of plan points. */
export function roadRing(offset) {
  return boundary.map(([x, y]) => {
    const dx = x - CENTER[0]
    const dy = y - CENTER[1]
    const k = 1 + offset / Math.hypot(dx, dy)
    return [CENTER[0] + dx * k, CENTER[1] + dy * k]
  })
}

function stroke(g, line, widthM, color, close = false) {
  pathOf(g, line, close)
  g.lineWidth = widthM * PX
  g.lineJoin = 'round'
  g.lineCap = 'round'
  g.strokeStyle = color
  g.stroke()
}

function ring(g, f, inner, outer, color) {
  const [x, y] = toPx(f.at)
  g.beginPath()
  g.arc(x, y, outer * PX, 0, Math.PI * 2)
  g.arc(x, y, inner * PX, 0, Math.PI * 2, true)
  g.fillStyle = color
  g.fill('evenodd')
}

/** A walkway's centre line with its corners rounded (radius up to 9 m), as a canvas path. */
function smoothPath(g, line) {
  const pts = line.map(toPx)
  g.beginPath()
  g.moveTo(...pts[0])
  for (let i = 1; i < pts.length - 1; i++) {
    const [ax, ay] = pts[i - 1]
    const [bx, by] = pts[i]
    const [cx, cy] = pts[i + 1]
    const r = Math.min(9 * PX, Math.hypot(bx - ax, by - ay) / 2, Math.hypot(cx - bx, cy - by) / 2)
    g.arcTo(bx, by, cx, cy, r)
  }
  g.lineTo(...pts.at(-1))
}

function walk(g, line, widthM, color, dash) {
  smoothPath(g, line)
  g.lineWidth = widthM * PX
  g.lineJoin = 'round'
  g.lineCap = 'round'
  g.strokeStyle = color
  g.setLineDash(dash ?? [])
  g.stroke()
  g.setLineDash([])
}

const BRICK = '#c46a4b'
const KERB = '#eee6d8'

/** Paints the site plan; returns { color } (a canvas). */
export function paintGround() {
  const W = Math.round(PLAN.width * PX)
  const H = Math.round(PLAN.height * PX)
  const color = document.createElement('canvas')
  color.width = W
  color.height = H
  const g = color.getContext('2d')
  const rand = seeded(7)

  // Woods floor and the river.
  g.fillStyle = '#5b7840'
  g.fillRect(0, 0, W, H)
  blotches(g, rand, 900, ['rgba(70,96,48,0.55)', 'rgba(104,132,72,0.45)', 'rgba(84,110,58,0.5)'], 6, 26)
  pathOf(g, river)
  g.fillStyle = '#7fa3b4'
  g.fill()
  g.lineWidth = 3 * PX
  g.strokeStyle = '#9a9a7a'
  g.stroke()

  // The road and its kerbs, then the site's lawn.
  const road = [...roadRing(10), roadRing(10)[0]]
  stroke(g, road, 15, '#cfcac0')
  stroke(g, road, 11.5, '#5d6165')
  g.setLineDash([3 * PX, 3 * PX])
  stroke(g, road, 0.35, '#e8e2d2')
  g.setLineDash([])
  pathOf(g, boundary)
  g.fillStyle = '#86b25e'
  g.fill()
  blotches(g, rand, 700, ['rgba(110,160,80,0.45)', 'rgba(150,190,105,0.35)', 'rgba(96,140,68,0.4)'], 3, 14, boundary)

  // Light paving round every building, the parking lots.
  for (const f of features) {
    if (f.kind === 'sport' || f.kind === 'green') continue
    const grow = f.kind === 'parking' ? 1.5 : 3
    for (const poly of polygons(f, grow)) {
      pathOf(g, poly)
      g.fillStyle = f.kind === 'parking' ? '#6a6e72' : '#d9d3c7'
      g.fill()
    }
    if (f.kind === 'parking') {
      for (const p of parts(f)) {
        // Bay lines every 2.6 m across the lot's length.
        const long = p.w >= p.d
        const len = long ? p.w : p.d
        const across = long ? p.d : p.w
        for (let s = -len / 2 + 2.6; s < len / 2; s += 2.6) {
          const a = long ? [s, -across / 2] : [-across / 2, s]
          const b = long ? [s, across / 2] : [across / 2, s]
          const rot = (f.rot * Math.PI) / 180
          const toPlan = ([x, y]) => [f.at[0] + x * Math.cos(rot) - y * Math.sin(rot), f.at[1] + x * Math.sin(rot) + y * Math.cos(rot)]
          stroke(g, [toPlan(a), toPlan(b)], 0.18, '#e9e6de')
        }
      }
    }
  }

  // The running track round the pitch, then its verge.
  const pitch = features.find((f) => f.shape === 'track')
  if (pitch) {
    pathOf(g, trackOval(pitch, TRACK_PAD, 48))
    g.fillStyle = '#b4523a'
    g.fill()
    g.lineWidth = 0.5 * PX
    g.strokeStyle = '#e6d9c8'
    g.stroke()
    for (const pad of [1.5, 3, 4.5]) {
      pathOf(g, trackOval(pitch, pad, 48))
      g.lineWidth = 0.15 * PX
      g.strokeStyle = 'rgba(255,240,225,0.75)'
      g.stroke()
    }
    pathOf(g, trackOval(pitch, 0, 48))
    g.fillStyle = '#4c9a3e'
    g.fill()
  }

  // Brick walkways with light kerbs; paved rings round the round halls and the round garden.
  for (const w of walkways) walk(g, w.points, w.width + 1.4, KERB)
  for (const f of features.filter(ringed)) {
    const r = f.size[0] / 2
    ring(g, f, r - 0.5, r + RING + 0.7, KERB)
  }
  for (const w of walkways) walk(g, w.points, w.width, BRICK)
  for (const f of features.filter(ringed)) {
    const r = f.size[0] / 2
    ring(g, f, r - 0.5, r + RING, BRICK)
    if (f.kind === 'green') ring(g, f, 0, r - 0.5, f.id === 'plaza' ? '#d8d0c2' : '#5e9a45')
  }
  // Faint brick joints so the paving reads up close.
  g.save()
  g.globalAlpha = 0.12
  for (const w of walkways) walk(g, w.points, w.width - 0.8, '#7d3826', [0.2 * PX, 0.8 * PX])
  g.restore()

  // A fine grain over everything (±4 % brightness per pixel) so lawns and paving read as surfaces, not flat colour.
  const img = g.getImageData(0, 0, W, H)
  const px = img.data
  for (let i = 0; i < px.length; i += 4) {
    const k = 1 + (rand() - 0.5) * 0.08
    px[i] = Math.min(255, px[i] * k)
    px[i + 1] = Math.min(255, px[i + 1] * k)
    px[i + 2] = Math.min(255, px[i + 2] * k)
  }
  g.putImageData(img, 0, 0)

  return { color }
}

/** Lamp posts along the walkways, one every 14 m on alternate sides: plan points. */
export function lampSpots() {
  const out = []
  for (const w of walkways) {
    let side = 1
    for (let i = 1; i < w.points.length; i++) {
      const [ax, ay] = w.points[i - 1]
      const [bx, by] = w.points[i]
      const len = Math.hypot(bx - ax, by - ay)
      const nx = -(by - ay) / len
      const ny = (bx - ax) / len
      for (let s = 6; s < len; s += 14) {
        const off = w.width / 2 + 0.8
        out.push([ax + ((bx - ax) * s) / len + nx * off * side, ay + ((by - ay) * s) / len + ny * off * side])
        side = -side
      }
    }
  }
  return out
}
