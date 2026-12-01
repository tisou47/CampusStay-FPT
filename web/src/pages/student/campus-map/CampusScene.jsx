/*
 * The 3D campus (react-three-fiber), loaded only by the campus map page. It follows the official renders:
 *  - dormitories: staggered 10-floor slabs (the system's Blocks have 10 floors) with real balconies and a glazed lobby;
 *  - lecture halls: square blocks round a light well, ribbon windows, an entrance canopy;
 *  - the multi-purpose centre: six shifted floor plates with red fins and planters (the close-up render);
 *  - round halls, the red colonnade, the water works, solar parking roofs;
 *  - one painted site plan under it all (groundPlan.js), trees, woods, the river, lamps.
 * Buildings share their materials; the selected one gets an orange shell and a column of light. The view is fixed, so
 * the scene renders only when something changes (frameloop "demand") and can afford soft shadows, full-resolution
 * ambient occlusion (N8AO) and filmic tone mapping.
 */
import { useEffect, useLayoutEffect, useMemo, useRef } from 'react'
import { Canvas, useThree } from '@react-three/fiber'
import { Environment, Lightformer, Line, SoftShadows } from '@react-three/drei'
import { EffectComposer, N8AO, ToneMapping } from '@react-three/postprocessing'
import { ToneMappingMode } from 'postprocessing'
import * as THREE from 'three'
import { t } from '@/i18n'
import { FLOOR_HEIGHT, boundary, features, forestSpots, river, toWorld, treeSpots } from './mapData'
import { parts } from './geometry'
import { PLAN, lampSpots, paintGround } from './groundPlan'

const BRAND = '#f27024'
const LOBBY = 4.2 // ground floor height (m)

const SKY = '#cddbe3'
const FOG = [620, 1650]

// ---------------------------------------------------------------- textures

function canvas(w, h, draw) {
  const c = document.createElement('canvas')
  c.width = w
  c.height = h
  draw(c.getContext('2d'), w, h)
  return c
}

function texture(c, { repeat, srgb = true } = {}) {
  const tex = new THREE.CanvasTexture(c)
  if (srgb) tex.colorSpace = THREE.SRGBColorSpace
  tex.anisotropy = 8
  if (repeat) {
    tex.wrapS = tex.wrapT = THREE.RepeatWrapping
    tex.repeat.set(...repeat)
  }
  return tex
}

const BAYS = 4 // window bays across one facade tile (6 m each)
const FLOORS = 3 // floors up one facade tile

/**
 * A facade tile (4 bays × 3 floors). World UVs from ExtrudeGeometry map one metre to
 * one unit, so the tile repeats every 24 m across and 10.8 m up.
 */
function facade(style, seed) {
  const BW = 96
  const FH = 64
  let s = seed
  const rand = () => {
    s = (s * 1664525 + 1013904223) % 4294967296
    return s / 4294967296
  }
  const color = canvas(BW * BAYS, FH * FLOORS, (g, W, H) => {
    const wall = style === 'colonnade' ? '#b9472f' : style === 'low' ? '#ece6dc' : '#f4f2ee'
    g.fillStyle = wall
    g.fillRect(0, 0, W, H)
    for (let f = 0; f < FLOORS; f++) {
      for (let b = 0; b < BAYS; b++) {
        const x = b * BW
        const y = f * FH
        let win
        if (style === 'dorm') {
          win = [x + 10, y + 8, 76, 44]
          g.fillStyle = '#3e4750'
          g.fillRect(...win)
          g.fillStyle = '#6f7c89'
          g.fillRect(x + 50, y + 12, 30, 36)
          g.fillStyle = '#e3ded6'
          g.fillRect(x, y + 56, BW, 8)
        } else if (style === 'hall' || style === 'round') {
          win = [x, y + 12, BW, 34]
          g.fillStyle = '#44505d'
          g.fillRect(...win)
          g.fillStyle = '#7b8896'
          g.fillRect(x, y + 12, BW, 5)
          g.fillStyle = wall
          const step = style === 'round' ? 16 : 24
          for (let m = 0; m < BW; m += step) g.fillRect(x + m, y + 12, 3, 34)
          g.fillStyle = '#dad5cd'
          g.fillRect(x, y + 54, BW, 10)
        } else if (style === 'glass') {
          win = [x, y + 4, BW, 56]
          g.fillStyle = '#3a4652'
          g.fillRect(...win)
          g.fillStyle = '#5d6b78'
          for (let m = 0; m < BW; m += 16) g.fillRect(x + m, y + 4, 2, 56)
        } else if (style === 'lobby') {
          win = [x + 4, y + 6, BW - 8, 54]
          g.fillStyle = '#34404b'
          g.fillRect(...win)
          g.fillStyle = wall
          g.fillRect(x, y, 6, FH)
        } else if (style === 'colonnade') {
          win = [x + 30, y + 10, 36, 50]
          g.fillStyle = '#4d2a22'
          g.fillRect(...win)
        } else {
          win = [x + 26, y + 16, 44, 26]
          g.fillStyle = '#56616b'
          g.fillRect(...win)
          g.fillStyle = '#d8d2c8'
          g.fillRect(x, y + 56, BW, 8)
        }
        // Curtains half drawn, a little different in every window, so a facade does not look printed.
        if (style !== 'colonnade' && rand() < 0.7) {
          const [wx0, wy0, ww, wh] = win
          const tone = 190 + Math.floor(rand() * 60)
          g.fillStyle = `rgba(${tone},${tone - 8},${tone - 22},${0.1 + rand() * 0.16})`
          g.fillRect(wx0 + 2, wy0 + 2, ww * (0.25 + rand() * 0.5), wh - 4)
        }
      }
    }
  })
  const repeat = [1 / (6 * BAYS), 1 / (FLOOR_HEIGHT * FLOORS)]
  return { map: texture(color, { repeat }) }
}

function courtCanvas(type, w, d) {
  const px = 512
  const py = Math.max(64, Math.round((px * d) / w))
  return canvas(px, py, (g, W, H) => {
    g.fillStyle = type === 'basket' ? '#3c78b8' : type === 'tennis' ? '#2c7f58' : type === 'futsal' ? '#2f8f7c' : '#4f9e3f'
    g.fillRect(0, 0, W, H)
    if (type === 'football') {
      g.fillStyle = 'rgba(255,255,255,0.07)'
      for (let i = 0; i < 12; i += 2) g.fillRect((i * W) / 12, 0, W / 12, H)
    }
    g.strokeStyle = 'rgba(255,255,255,0.92)'
    g.lineWidth = Math.max(2, W / 170)
    const m = W * 0.04
    if (type === 'tennis') {
      for (const y0 of [m, H / 2 + m / 2]) {
        g.strokeRect(m, y0, W - 2 * m, H / 2 - 1.5 * m)
        g.beginPath()
        g.moveTo(W / 2, y0)
        g.lineTo(W / 2, y0 + H / 2 - 1.5 * m)
        g.stroke()
      }
      return
    }
    const halves = type === 'five' ? 2 : 1
    for (let k = 0; k < halves; k++) {
      const x0 = (k * W) / halves
      const ww = W / halves
      g.strokeRect(x0 + m, m, ww - 2 * m, H - 2 * m)
      g.beginPath()
      g.moveTo(x0 + ww / 2, m)
      g.lineTo(x0 + ww / 2, H - m)
      g.stroke()
      g.beginPath()
      g.arc(x0 + ww / 2, H / 2, H * 0.15, 0, Math.PI * 2)
      g.stroke()
      g.strokeRect(x0 + m, H * 0.3, ww * 0.14, H * 0.4)
      g.strokeRect(x0 + ww - m - ww * 0.14, H * 0.3, ww * 0.14, H * 0.4)
    }
  })
}

/** A flat roof of light gravel with faint joints, 12 m a tile (world UVs). */
function roofCanvas() {
  return canvas(256, 256, (g, W, H) => {
    g.fillStyle = '#958e86'
    g.fillRect(0, 0, W, H)
    let s = 7
    const rand = () => ((s = (s * 1664525 + 1013904223) % 4294967296) / 4294967296)
    for (let i = 0; i < 2600; i++) {
      const v = 120 + Math.floor(rand() * 50)
      g.fillStyle = `rgba(${v},${v - 6},${v - 12},0.55)`
      g.fillRect(rand() * W, rand() * H, 1 + rand() * 2, 1 + rand() * 2)
    }
    g.strokeStyle = 'rgba(70,64,58,0.25)'
    g.lineWidth = 1
    for (let x = 0; x <= W; x += 64) g.strokeRect(x, 0, 0.01, H)
    for (let y = 0; y <= H; y += 64) g.strokeRect(0, y, W, 0.01)
  })
}

function solarCanvas() {
  return canvas(128, 128, (g, W, H) => {
    g.fillStyle = '#21344b'
    g.fillRect(0, 0, W, H)
    g.strokeStyle = '#8095aa'
    g.lineWidth = 2
    for (let x = 0; x <= W; x += 16) g.strokeRect(x, 0, 0.01, H)
    for (let y = 0; y <= H; y += 32) g.strokeRect(0, y, W, 0.01)
  })
}

// ---------------------------------------------------------------- shared materials

function useMaterials() {
  return useMemo(() => {
    const f = (style, seed) => facade(style, seed)
    const tex = { dorm: f('dorm', 11), hall: f('hall', 12), round: f('round', 13), glass: f('glass', 14), lobby: f('lobby', 15), colonnade: f('colonnade', 16), low: f('low', 17), utility: f('utility', 18) }
    const wall = (t) => new THREE.MeshStandardMaterial({ map: t.map, roughness: 0.78 })
    const plain = (color, extra) => new THREE.MeshStandardMaterial({ color, roughness: 0.85, ...extra })
    const solar = texture(solarCanvas(), { repeat: [1, 1] })
    const roofTex = texture(roofCanvas(), { repeat: [1 / 12, 1 / 12] })
    const m = {
      dorm: wall(tex.dorm),
      hall: wall(tex.hall),
      round: wall(tex.round),
      glass: new THREE.MeshStandardMaterial({ map: tex.glass.map, roughness: 0.2, metalness: 0.35 }),
      lobby: new THREE.MeshStandardMaterial({ map: tex.lobby.map, roughness: 0.25, metalness: 0.25 }),
      colonnade: wall(tex.colonnade),
      low: wall(tex.low),
      utility: wall(tex.utility),
      roof: new THREE.MeshStandardMaterial({ map: roofTex, roughness: 0.95 }),
      parapet: plain('#f2f0eb'),
      slab: plain('#f5f3ef', { roughness: 0.7 }),
      concrete: plain('#c9c4bc'),
      unit: plain('#b8b3ab'),
      red: plain('#c8402c', { roughness: 0.6 }),
      redRoof: plain('#c24f36'),
      planter: plain('#5d8f3e', { roughness: 1 }),
      rail: new THREE.MeshStandardMaterial({ color: '#dfe6ea', roughness: 0.2, metalness: 0.4, transparent: true, opacity: 0.55 }),
      post: plain('#6b7280'),
      solar: new THREE.MeshStandardMaterial({ map: solar, roughness: 0.3, metalness: 0.5 }),
      water: new THREE.MeshStandardMaterial({ color: '#7fa7ba', roughness: 0.1, metalness: 0.2 }),
      shell: new THREE.MeshBasicMaterial({ color: BRAND, transparent: true, opacity: 0.2, depthWrite: false, toneMapped: false }),
      beam: new THREE.MeshBasicMaterial({ color: '#ffc58f', transparent: true, opacity: 0.5, depthWrite: false, toneMapped: false, blending: THREE.AdditiveBlending }),
      mine: new THREE.MeshBasicMaterial({ color: '#ffb066', transparent: true, opacity: 0.28, depthWrite: false, toneMapped: false }),
      mineEdge: new THREE.LineBasicMaterial({ color: '#ff8a2a', toneMapped: false }),
      edge: new THREE.LineBasicMaterial({ color: BRAND }),
      band: new THREE.MeshStandardMaterial({ color: BRAND, emissive: BRAND, emissiveIntensity: 0.6, transparent: true, opacity: 0.88 }),
    }
    m.textures = [...Object.values(tex).map((x) => x.map), solar, roofTex]
    return m
  }, [])
}

// ---------------------------------------------------------------- geometry helpers

function rectShape(p, grow = 0, hole = 0) {
  const s = new THREE.Shape()
  const hw = p.w / 2 + grow
  const hd = p.d / 2 + grow
  s.moveTo(p.cx - hw, p.cy - hd).lineTo(p.cx + hw, p.cy - hd).lineTo(p.cx + hw, p.cy + hd).lineTo(p.cx - hw, p.cy + hd).closePath()
  if (hole > 0) {
    const h = new THREE.Path()
    const iw = Math.min(hw - 1, p.w * hole)
    const id = Math.min(hd - 1, p.d * hole)
    h.moveTo(p.cx - iw, p.cy - id).lineTo(p.cx - iw, p.cy + id).lineTo(p.cx + iw, p.cy + id).lineTo(p.cx + iw, p.cy - id).closePath()
    s.holes.push(h)
  }
  return s
}

function circleShape(r, hole = 0) {
  const s = new THREE.Shape()
  s.absarc(0, 0, r, 0, Math.PI * 2, false)
  if (hole > 0) {
    const h = new THREE.Path()
    h.absarc(0, 0, hole, 0, Math.PI * 2, true)
    s.holes.push(h)
  }
  return s
}

/** A shape extruded upwards: shape (x, y) → local (x, height, -y). */
function extrude(shape, depth) {
  const geo = new THREE.ExtrudeGeometry(shape, { depth, bevelEnabled: false, curveSegments: 48 })
  geo.rotateX(-Math.PI / 2)
  return geo
}

/** A rectangular ring (the parapet round a flat roof). */
function rectRing(p, outer, inner) {
  const s = rectShape(p, outer)
  const h = new THREE.Path()
  const hw = p.w / 2 + inner
  const hd = p.d / 2 + inner
  h.moveTo(p.cx - hw, p.cy - hd).lineTo(p.cx - hw, p.cy + hd).lineTo(p.cx + hw, p.cy + hd).lineTo(p.cx + hw, p.cy - hd).closePath()
  s.holes.push(h)
  return s
}

/** Instanced boxes from a list of [x, y, z, sx, sy, sz] in the feature's frame. */
function Boxes({ items, material, shadow = true }) {
  const ref = useRef()
  useLayoutEffect(() => {
    if (!ref.current) return // nothing to draw (no items)
    const m = new THREE.Matrix4()
    const q = new THREE.Quaternion()
    items.forEach(([x, y, z, sx, sy, sz], i) => {
      m.compose(new THREE.Vector3(x, y, z), q, new THREE.Vector3(sx, sy, sz))
      ref.current.setMatrixAt(i, m)
    })
    ref.current.instanceMatrix.needsUpdate = true
    ref.current.computeBoundingSphere()
  }, [items])
  if (!items.length) return null
  return (
    <instancedMesh ref={ref} args={[undefined, material, items.length]} castShadow={shadow} receiveShadow raycast={() => null}>
      <boxGeometry />
    </instancedMesh>
  )
}

/** Local (x, y-north) → the group's (x, -y) as a world-frame offset. */
const at = (x, y, h) => [x, h, -y]

// ---------------------------------------------------------------- building kinds

/** A flat-roofed block: walls, a glazed lobby, a parapet, plant rooms. `hole` makes a light well. */
function Block({ p, height, wall, m, hole = 0, lobby = true }) {
  const g = useMemo(() => {
    const body = extrude(rectShape(p, 0, hole), height)
    const base = lobby ? extrude(rectShape(p, 0.25, hole), LOBBY) : null
    const top = extrude(rectRing(p, 0.3, -0.35), 1.2)
    return { body, base, top }
  }, [p, height, hole, lobby])
  useEffect(() => () => Object.values(g).forEach((x) => x?.dispose()), [g])
  return (
    <group>
      <mesh geometry={g.body} material={[m.roof, wall]} castShadow receiveShadow />
      {g.base && <mesh geometry={g.base} material={[m.slab, m.lobby]} castShadow receiveShadow />}
      <mesh geometry={g.top} position-y={height - 0.3} material={[m.parapet, m.parapet]} castShadow receiveShadow />
    </group>
  )
}

function Dorm({ f, m, office = false }) {
  const H = f.height
  const list = parts(f)
  const { slabs, rails, units } = useMemo(() => {
    const slabs = []
    const rails = []
    const units = []
    for (const p of list) {
      const bays = Math.max(1, Math.floor(p.w / 6))
      const bay = p.w / bays
      for (let fl = 2; fl <= (office ? 0 : f.floors); fl++) {
        const y = (fl - 1) * FLOOR_HEIGHT
        for (let b = 0; b < bays; b++) {
          const x = p.cx - p.w / 2 + bay * (b + 0.5)
          for (const side of [-1, 1]) {
            const yy = p.cy + side * (p.d / 2 + 0.65)
            slabs.push([...at(x, yy, y), bay - 0.6, 0.22, 1.3])
            rails.push([...at(x, p.cy + side * (p.d / 2 + 1.28), y + 0.55), bay - 0.6, 1.0, 0.06])
          }
        }
      }
      units.push([...at(p.cx - p.w * 0.2, p.cy, H + 0.9), 5, 1.8, 4])
    }
    return { slabs, rails, units }
  }, [list, f.floors, H])
  return (
    <group>
      {list.map((p, i) => (
        <Block key={i} p={p} height={H} wall={office ? m.hall : m.dorm} m={m} />
      ))}
      <Boxes items={slabs} material={m.slab} />
      <Boxes items={rails} material={m.rail} shadow={false} />
      <Boxes items={units} material={m.unit} />
    </group>
  )
}

function Hall({ f, m }) {
  const p = parts(f)[0]
  const H = f.height
  return (
    <group>
      <Block p={p} height={H} wall={m.hall} m={m} hole={0.15} />
      {/* Entrance canopy on the south side, skylights by the light well. */}
      <mesh position={at(p.cx, p.cy - p.d / 2 - 2.6, LOBBY + 0.2)} material={m.slab} castShadow receiveShadow>
        <boxGeometry args={[12, 0.4, 5.2]} />
      </mesh>
      {[-1, 1].map((s) => (
        <mesh key={s} position={at(p.cx + s * 5.5, p.cy - p.d / 2 - 4.8, LOBBY / 2)} material={m.post} castShadow>
          <boxGeometry args={[0.35, LOBBY, 0.35]} />
        </mesh>
      ))}
      <mesh position={at(p.cx + p.w * 0.3, p.cy + p.d * 0.3, H + 0.8)} material={m.unit} castShadow>
        <boxGeometry args={[6, 1.6, 4]} />
      </mesh>
    </group>
  )
}

/** The multi-purpose centre: shifted floor plates, glass behind red fins, planters on the overhangs. */
function Main({ f, m }) {
  const plates = useMemo(
    () =>
      [
        [34, 34, 0, -2],
        [38, 36, 1, -1],
        [36, 38, -1, 1],
        [40, 34, 0, -3],
        [34, 40, 2, 0],
        [36, 36, -2, 1],
      ].slice(0, f.floors),
    [f.floors],
  )
  const { fins, planters, slabs, cores } = useMemo(() => {
    const fins = []
    const planters = []
    const slabs = []
    const cores = []
    plates.forEach(([w, d, ox, oy], i) => {
      const y0 = i * FLOOR_HEIGHT
      slabs.push([...at(ox, oy, y0 + FLOOR_HEIGHT - 0.35), w, 0.7, d])
      cores.push([ox, oy, w - 3.2, d - 3.2, y0])
      if (i === 0) return
      // Fins round the plate's edge, every 1.4 m.
      const edge = (x0, y0e, x1, y1e) => {
        const len = Math.hypot(x1 - x0, y1e - y0e)
        const n = Math.floor(len / 1.4)
        for (let k = 1; k < n; k++) {
          const x = x0 + ((x1 - x0) * k) / n
          const y = y0e + ((y1e - y0e) * k) / n
          const along = Math.abs(x1 - x0) > Math.abs(y1e - y0e)
          fins.push([...at(x, y, y0 + FLOOR_HEIGHT / 2 - 0.2), along ? 0.22 : 0.7, FLOOR_HEIGHT - 0.7, along ? 0.7 : 0.22])
        }
      }
      const hw = w / 2 - 0.6
      const hd = d / 2 - 0.6
      edge(ox - hw, oy - hd, ox + hw, oy - hd)
      edge(ox - hw, oy + hd, ox + hw, oy + hd)
      edge(ox - hw, oy - hd, ox - hw, oy + hd)
      edge(ox + hw, oy - hd, ox + hw, oy + hd)
      // Planters along two overhanging edges.
      planters.push([...at(ox, oy - d / 2 + 0.7, y0 + 0.35), w * 0.45, 0.6, 1.0])
      planters.push([...at(ox + w / 2 - 0.7, oy + (i % 2 ? 4 : -4), y0 + 0.35), 1.0, 0.6, d * 0.35])
    })
    return { fins, planters, slabs, cores }
  }, [plates])
  const coreGeos = useMemo(() => cores.map(([ox, oy, w, d, y0]) => ({ geo: extrude(rectShape({ cx: ox, cy: oy, w, d }), FLOOR_HEIGHT - 0.7), y0 })), [cores])
  useEffect(() => () => coreGeos.forEach((c) => c.geo.dispose()), [coreGeos])
  const top = plates.length * FLOOR_HEIGHT
  return (
    <group>
      {coreGeos.map((c, i) => (
        <mesh key={i} geometry={c.geo} position-y={c.y0} material={[m.slab, i === 0 ? m.lobby : m.glass]} castShadow receiveShadow />
      ))}
      <Boxes items={slabs} material={m.slab} />
      <Boxes items={fins} material={m.red} />
      <Boxes items={planters} material={m.planter} />
      <mesh position={at(-6, 4, top + 1)} material={m.unit} castShadow>
        <boxGeometry args={[8, 2, 6]} />
      </mesh>
    </group>
  )
}

function Round({ f, m }) {
  const r = f.size[0] / 2
  const H = f.height
  const g = useMemo(() => ({ body: extrude(circleShape(r), H), top: extrude(circleShape(r + 0.4, r - 0.3), 1.2), sky: extrude(circleShape(r * 0.3), 1.2) }), [r, H])
  useEffect(() => () => Object.values(g).forEach((x) => x.dispose()), [g])
  return (
    <group>
      <mesh geometry={g.body} material={[m.roof, m.round]} castShadow receiveShadow />
      <mesh geometry={g.top} position-y={H - 0.3} material={[m.parapet, m.parapet]} castShadow />
      <mesh geometry={g.sky} position-y={H} material={[m.glass, m.slab]} castShadow />
    </group>
  )
}

function Colonnade({ f, m }) {
  const r = f.size[0] / 2
  const H = f.height
  const inner = r * 0.45
  const g = useMemo(() => ({ wall: extrude(circleShape(r - 2.2, inner), H - 0.8), roof: extrude(circleShape(r + 1.2, inner - 0.5), 1.1), court: new THREE.CircleGeometry(inner, 40) }), [r, H, inner])
  useEffect(() => () => Object.values(g).forEach((x) => x.dispose()), [g])
  const columns = useMemo(() => {
    const n = 32
    return Array.from({ length: n }, (_, i) => {
      const a = (i / n) * Math.PI * 2
      return [Math.cos(a) * (r - 0.4), (H - 0.6) / 2, -Math.sin(a) * (r - 0.4), 0.8, H - 0.6, 0.8]
    })
  }, [r, H])
  return (
    <group>
      <mesh geometry={g.wall} material={[m.roof, m.colonnade]} castShadow receiveShadow />
      <Boxes items={columns} material={m.red} />
      <mesh geometry={g.roof} position-y={H - 0.6} material={[m.redRoof, m.redRoof]} castShadow receiveShadow />
      <mesh geometry={g.court} rotation-x={-Math.PI / 2} position-y={0.08} material={m.planter} receiveShadow />
    </group>
  )
}

function Tanks({ f, m }) {
  const r = f.size[0] / 2
  const tanks = [[-r * 0.45, r * 0.3], [r * 0.45, r * 0.3], [0, -r * 0.45]]
  return (
    <group>
      {tanks.map(([x, y], i) => (
        <group key={i} position={at(x, y, 0)}>
          <mesh position-y={2.6} material={m.concrete} castShadow receiveShadow>
            <cylinderGeometry args={[r * 0.36, r * 0.36, 5.2, 40]} />
          </mesh>
          <mesh position-y={5.25} material={m.water}>
            <cylinderGeometry args={[r * 0.32, r * 0.32, 0.1, 40]} />
          </mesh>
        </group>
      ))}
    </group>
  )
}

function Low({ f, m }) {
  return <Block p={parts(f)[0]} height={f.height} wall={m.low} m={m} lobby={false} />
}

function Parking({ f, m }) {
  const p = parts(f)[0]
  const long = p.w >= p.d
  const len = long ? p.w : p.d
  const across = long ? p.d : p.w
  const tex = useMemo(() => {
    const c = m.solar.map.clone()
    c.repeat.set(len / 8, across / 8)
    c.needsUpdate = true
    return c
  }, [m, len, across])
  const mat = useMemo(() => new THREE.MeshStandardMaterial({ map: tex, roughness: 0.3, metalness: 0.5 }), [tex])
  useEffect(() => () => {
    tex.dispose()
    mat.dispose()
  }, [tex, mat])
  const posts = useMemo(() => {
    const out = []
    for (let s = -len / 2 + 3; s <= len / 2 - 3; s += 8) out.push(long ? [...at(s, 0, 1.6), 0.3, 3.2, 0.3] : [...at(0, s, 1.6), 0.3, 3.2, 0.3])
    return out
  }, [len, long])
  return (
    <group>
      <Boxes items={posts} material={m.post} />
      <mesh position-y={3.4} rotation={long ? [0.14, 0, 0] : [0, 0, 0.14]} material={mat} castShadow receiveShadow>
        <boxGeometry args={long ? [len, 0.18, across] : [across, 0.18, len]} />
      </mesh>
    </group>
  )
}

function Court({ type, w, d, x = 0, y = 0, rot = 0 }) {
  const tex = useMemo(() => texture(courtCanvas(type, w, d)), [type, w, d])
  useEffect(() => () => tex.dispose(), [tex])
  return (
    <mesh position={at(x, y, 0.07)} rotation={[-Math.PI / 2, 0, rot]} receiveShadow>
      <planeGeometry args={[w, d]} />
      <meshStandardMaterial map={tex} roughness={0.95} />
    </mesh>
  )
}

function Sport({ f }) {
  const [w, d] = f.size
  if (f.shape === 'track') {
    // The pitch inside the track and a small court at each end, all lying along the track (as the render): the courts
    // (18 × 11 m) fit inside the track's rounded ends, beyond the pitch's goal lines.
    const pitchW = w - 40
    const courtX = pitchW / 2 + 1 + 9
    return (
      <group>
        <Court type="football" w={pitchW} d={d - 14} />
        <Court type="futsal" w={18} d={11} x={-courtX} />
        <Court type="basket" w={18} d={11} x={courtX} />
      </group>
    )
  }
  const type = f.id === 'tennis' ? 'tennis' : f.id === 'mini-football' ? 'five' : 'basket'
  return <Court type={type} w={w} d={d} />
}

function Green({ f, m }) {
  const r = f.size[0] / 2
  if (f.id === 'plaza') {
    return (
      <mesh position-y={2.2} material={m.concrete} castShadow>
        <cylinderGeometry args={[0.7, 1.3, 4.4, 16]} />
      </mesh>
    )
  }
  return (
    <group>
      <mesh position-y={0.4} material={m.concrete} castShadow receiveShadow>
        <cylinderGeometry args={[r * 0.32, r * 0.34, 0.8, 40]} />
      </mesh>
      <mesh position-y={0.82} material={m.water}>
        <cylinderGeometry args={[r * 0.28, r * 0.28, 0.05, 40]} />
      </mesh>
      <mesh position-y={2.2} material={m.concrete} castShadow>
        <cylinderGeometry args={[0.4, 0.6, 3, 12]} />
      </mesh>
    </group>
  )
}

/** The orange shell round the selected (or hovered) feature, and its outline. */
function Shell({ f, m, strong }) {
  const geos = useMemo(() => {
    const h = Math.max(f.height, 1.5) + 1.2
    return parts(f).map((p) => {
      const shape = p.r != null ? circleShape(p.r + 0.9) : rectShape(p, 0.9)
      const geo = extrude(shape, h)
      return { geo, edges: new THREE.EdgesGeometry(geo, 30) }
    })
  }, [f])
  useEffect(() => () => geos.forEach((g) => (g.geo.dispose(), g.edges.dispose())), [geos])
  return geos.map((g, i) => (
    <group key={i}>
      <mesh geometry={g.geo} material={m.shell} renderOrder={5} raycast={() => null} scale={[1, 1, 1]} visible={strong} />
      <lineSegments geometry={g.edges} material={m.edge} raycast={() => null} />
    </group>
  ))
}

/** The student's own building lights up: a warm glowing shell, its outline and a light over it. */
function MineGlow({ f, m }) {
  const geos = useMemo(
    () =>
      parts(f).map((p) => {
        const geo = extrude(p.r != null ? circleShape(p.r + 0.6) : rectShape(p, 0.6), f.height + 0.8)
        return { geo, edges: new THREE.EdgesGeometry(geo, 30) }
      }),
    [f],
  )
  useEffect(() => () => geos.forEach((g) => (g.geo.dispose(), g.edges.dispose())), [geos])
  return (
    <group>
      {geos.map((g, i) => (
        <group key={i}>
          <mesh geometry={g.geo} material={m.mine} renderOrder={5} raycast={() => null} />
          <lineSegments geometry={g.edges} material={m.mineEdge} raycast={() => null} />
        </group>
      ))}
      <pointLight position={[0, f.height + 14, 0]} color="#ffb066" intensity={4000} distance={90} decay={2} />
    </group>
  )
}

/** The student's floor, in orange round every part of the building. */
function FloorBand({ f, floor, m }) {
  const geos = useMemo(() => parts(f).map((p) => extrude(rectShape(p, 0.7), FLOOR_HEIGHT - 0.4)), [f])
  useEffect(() => () => geos.forEach((g) => g.dispose()), [geos])
  return geos.map((g, i) => <mesh key={i} geometry={g} position-y={(floor - 1) * FLOOR_HEIGHT + 0.2} material={m.band} raycast={() => null} />)
}

function Feature({ f, m, state, onHover, onSelect, mine, labels }) {
  const handlers = useMemo(
    () => ({
      onPointerOver: (e) => {
        e.stopPropagation()
        onHover(f.id)
        document.body.style.cursor = 'pointer'
      },
      onPointerOut: () => {
        onHover(null)
        document.body.style.cursor = ''
      },
      onClick: (e) => {
        e.stopPropagation()
        if (e.delta > 6) return // a drag that ended on the feature
        onSelect(f.id)
      },
    }),
    [f.id, onHover, onSelect],
  )
  const [wx, wz] = f.world
  let body
  if (f.kind === 'dorm') body = <Dorm f={f} m={m} />
  else if (f.style === 'office') body = <Dorm f={f} m={m} office />
  else if (f.kind === 'academic') body = <Hall f={f} m={m} />
  else if (f.shape === 'main') body = <Main f={f} m={m} />
  else if (f.style === 'colonnade') body = <Colonnade f={f} m={m} />
  else if (f.style === 'tanks') body = <Tanks f={f} m={m} />
  else if (f.shape === 'round' && f.kind === 'service') body = <Round f={f} m={m} />
  else if (f.kind === 'service') body = <Low f={f} m={m} />
  else if (f.kind === 'parking') body = <Parking f={f} m={m} />
  else if (f.kind === 'sport') body = <Sport f={f} />
  else body = <Green f={f} m={m} />
  const top = Math.max(f.height, 4)
  return (
    <group position={[wx, 0, wz]} rotation-y={(f.rot * Math.PI) / 180}>
      <group {...handlers}>
        {body}
        {/* An invisible box so flat features (courts, gardens) can be picked too. */}
        {f.height === 0 &&
          parts(f).map((p, i) => (
            <mesh key={i} position={at(p.cx, p.cy, 0.5)} visible={false}>
              <boxGeometry args={p.r != null ? [p.r * 2, 1, p.r * 2] : [p.w, 1, p.d]} />
            </mesh>
          ))}
      </group>
      {state && !mine && <Shell f={f} m={m} strong={state === 'selected'} />}
      {state === 'selected' && (
        // A column of light over the picked place, so it is found at a glance.
        <mesh position={[0, top + 32, 0]} material={m.beam} renderOrder={6} raycast={() => null}>
          <cylinderGeometry args={[2.2, 3.4, 60, 24, 1, true]} />
        </mesh>
      )}
      {mine && <MineGlow f={f} m={m} />}
      {mine && mine.floor >= 1 && mine.floor <= f.floors && <FloorBand f={f} floor={mine.floor} m={m} />}
      {mine && <Label position={[0, top + 3, 0]} text={t('Your room {room}', { room: mine.room })} tone="pin" />}
      {!mine && labels && f.block && <Label position={[0, top + 2, 0]} text={f.block} tone="block" />}
    </group>
  )
}

// ---------------------------------------------------------------- ground, trees, lamps

function Ground() {
  const map = useMemo(() => texture(paintGround().color), [])
  useEffect(() => () => map.dispose(), [map])
  const [cx, cz] = toWorld(PLAN.center)
  const water = useMemo(() => {
    const sh = new THREE.Shape()
    river.forEach((p, i) => {
      const [x, z] = toWorld(p)
      if (i === 0) sh.moveTo(x, -z)
      else sh.lineTo(x, -z)
    })
    sh.closePath()
    return sh
  }, [])
  return (
    <group>
      <mesh rotation-x={-Math.PI / 2} position={[cx, 0, cz]} receiveShadow raycast={() => null}>
        <planeGeometry args={[PLAN.width, PLAN.height]} />
        <meshStandardMaterial map={map} roughness={1} />
      </mesh>
      <mesh rotation-x={-Math.PI / 2} position={[cx, -0.2, cz]} raycast={() => null}>
        <planeGeometry args={[6000, 6000]} />
        <meshStandardMaterial color="#56723c" roughness={1} />
      </mesh>
      {/* The river: still water that mirrors the sky. */}
      <mesh rotation-x={-Math.PI / 2} position-y={0.05} raycast={() => null}>
        <shapeGeometry args={[water]} />
        <meshStandardMaterial color="#6f97ab" roughness={0.06} metalness={0.55} envMapIntensity={1.4} />
      </mesh>
    </group>
  )
}

/** Cars parked under the solar roofs (seeded, the same every time). */
function Cars() {
  const bodies = useRef()
  const cabins = useRef()
  const spots = useMemo(() => {
    let s = 4242
    const rand = () => ((s = (s * 1664525 + 1013904223) % 4294967296) / 4294967296)
    const out = []
    for (const f of features.filter((x) => x.kind === 'parking')) {
      const p = parts(f)[0]
      const long = p.w >= p.d
      const len = long ? p.w : p.d
      const across = long ? p.d : p.w
      const rows = across >= 11 ? [-(across / 2 - 2.6), across / 2 - 2.6] : [0]
      const rot = (f.rot * Math.PI) / 180
      for (const r of rows) {
        for (let t = -len / 2 + 1.6; t <= len / 2 - 1.6; t += 2.7) {
          if (rand() < 0.35) continue
          const lx = long ? t : r
          const ly = long ? r : t
          const px = f.at[0] + lx * Math.cos(rot) - ly * Math.sin(rot)
          const py = f.at[1] + lx * Math.sin(rot) + ly * Math.cos(rot)
          out.push({ at: [px, py], angle: rot + (long ? Math.PI / 2 : 0), rand })
        }
      }
    }
    return out
  }, [])
  useLayoutEffect(() => {
    const m4 = new THREE.Matrix4()
    const q = new THREE.Quaternion()
    const c = new THREE.Color()
    const COLORS = ['#f4f4f2', '#1d1f24', '#8b9096', '#b8221f', '#2b4f8c', '#d9d6cf', '#4a5058']
    spots.forEach(({ at: [x, y], angle }, i) => {
      const [wx, wz] = toWorld([x, y])
      q.setFromAxisAngle(new THREE.Vector3(0, 1, 0), angle)
      m4.compose(new THREE.Vector3(wx, 0.75, wz), q, new THREE.Vector3(4.4, 1.0, 1.8))
      bodies.current.setMatrixAt(i, m4)
      bodies.current.setColorAt(i, c.set(COLORS[(i * 5) % COLORS.length]))
      m4.compose(new THREE.Vector3(wx, 1.55, wz), q, new THREE.Vector3(2.3, 0.7, 1.6))
      cabins.current.setMatrixAt(i, m4)
    })
    for (const r of [bodies, cabins]) {
      r.current.instanceMatrix.needsUpdate = true
      r.current.computeBoundingSphere()
    }
    bodies.current.instanceColor.needsUpdate = true
  }, [spots])
  return (
    <group>
      <instancedMesh ref={bodies} args={[undefined, undefined, spots.length]} castShadow receiveShadow raycast={() => null}>
        <boxGeometry />
        <meshStandardMaterial roughness={0.35} metalness={0.4} />
      </instancedMesh>
      <instancedMesh ref={cabins} args={[undefined, undefined, spots.length]} castShadow raycast={() => null}>
        <boxGeometry />
        <meshStandardMaterial color="#2a323b" roughness={0.15} metalness={0.6} />
      </instancedMesh>
    </group>
  )
}

// ---------------------------------------------------------------- trees

/**
 * Trees are painted cards, as in architectural renders: a trunk and a crown of a few hundred leaf clusters, dark at the
 * core and lit at the top (the sun is behind the camera). The view is fixed, so every card faces the camera.
 * Four kinds: broad shade tree, round tree, tall slim tree, palm.
 */
const TREE_KINDS = [
  { id: 'broad', aspect: 1.0, height: 10 },
  { id: 'round', aspect: 0.85, height: 9 },
  { id: 'tall', aspect: 0.55, height: 13 },
  { id: 'palm', aspect: 0.75, height: 12 },
]
const TREE_W = 256

function treeCanvas(kind, seed) {
  const H = Math.round(TREE_W / kind.aspect)
  let s = seed
  const rand = () => ((s = (s * 1664525 + 1013904223) % 4294967296) / 4294967296)
  return canvas(TREE_W, H, (g, W) => {
    g.clearRect(0, 0, W, H)
    const cx = W / 2
    if (kind.id === 'palm') {
      // A slim curved trunk and fronds fanning from its top.
      const topX = cx + (rand() - 0.5) * 30
      const topY = H * 0.3
      g.strokeStyle = '#7b6650'
      g.lineWidth = 7
      g.lineCap = 'round'
      g.beginPath()
      g.moveTo(cx, H - 2)
      g.quadraticCurveTo(cx - 10, H * 0.65, topX, topY)
      g.stroke()
      for (let f = 0; f < 11; f++) {
        const a = -Math.PI + (f / 10) * Math.PI + (rand() - 0.5) * 0.3
        const len = W * (0.32 + rand() * 0.14)
        const ex = topX + Math.cos(a) * len
        const ey = topY + Math.sin(a) * len * 0.55 + len * 0.35
        for (let k = 0; k <= 16; k++) {
          const t = k / 16
          const x = topX + (ex - topX) * t
          const y = topY + (ey - topY) * t - Math.sin(t * Math.PI) * len * 0.25
          g.fillStyle = k % 2 ? '#3f7a30' : '#5d9a3f'
          g.beginPath()
          g.ellipse(x, y, 9 * (1 - t * 0.6), 4 * (1 - t * 0.5), a, 0, Math.PI * 2)
          g.fill()
        }
      }
      return
    }
    const crown = { broad: [0.47, 0.36, 0.38], round: [0.42, 0.4, 0.42], tall: [0.4, 0.44, 0.47] }[kind.id]
    const rx = W * crown[0]
    const ry = H * crown[1]
    const cy = H * crown[2]
    // Trunk and a few branches into the crown.
    g.fillStyle = '#6a513b'
    g.beginPath()
    g.moveTo(cx - 7, H - 2)
    g.lineTo(cx + 7, H - 2)
    g.lineTo(cx + 3, cy + ry * 0.3)
    g.lineTo(cx - 3, cy + ry * 0.3)
    g.closePath()
    g.fill()
    g.strokeStyle = '#5a4532'
    g.lineWidth = 3
    for (let b = 0; b < 4; b++) {
      g.beginPath()
      g.moveTo(cx, cy + ry * 0.45)
      g.lineTo(cx + (rand() - 0.5) * rx * 1.1, cy + (rand() - 0.2) * ry * 0.5)
      g.stroke()
    }
    const blob = (n, rMin, rMax, color, bias) => {
      for (let i = 0; i < n; i++) {
        const t = Math.sqrt(rand())
        const a = rand() * Math.PI * 2
        let x = cx + Math.cos(a) * rx * t
        let y = cy + Math.sin(a) * ry * t
        if (bias) y -= ry * bias * rand()
        const r = rMin + rand() * (rMax - rMin)
        g.fillStyle = typeof color === 'function' ? color(y) : color
        g.beginPath()
        g.ellipse(x, y, r, r * (0.8 + rand() * 0.3), rand() * Math.PI, 0, Math.PI * 2)
        g.fill()
      }
    }
    // Dark core, mid foliage shaded top to bottom, lit clusters at the top, a few sun flecks.
    blob(150, 12, 24, '#264d22')
    blob(320, 7, 15, (y) => {
      const k = Math.min(1, Math.max(0, (y - (cy - ry)) / (2 * ry)))
      const r = Math.round(78 - k * 34)
      const gg = Math.round(138 - k * 50)
      const b = Math.round(58 - k * 22)
      return `rgb(${r},${gg},${b})`
    })
    blob(170, 4, 9, 'rgba(132,180,86,0.9)', 0.55)
    blob(90, 2, 4, 'rgba(196,222,128,0.85)', 0.75)
  })
}

/** One kind for each spot, the same every time; the forest has no palms. */
function treeKinds(spots, forest) {
  let s = forest ? 991 : 517
  const rand = () => ((s = (s * 1664525 + 1013904223) % 4294967296) / 4294967296)
  return spots.map(() => {
    const r = rand()
    if (forest) return r < 0.5 ? 0 : r < 0.85 ? 1 : 2
    return r < 0.34 ? 0 : r < 0.68 ? 1 : r < 0.86 ? 2 : 3
  })
}

function Trees({ spots, shadows, forest = false }) {
  const kinds = useMemo(() => treeKinds(spots, forest), [spots, forest])
  const mats = useMemo(
    () =>
      TREE_KINDS.map((k, i) => {
        const map = texture(treeCanvas(k, 31 + i * 17))
        return new THREE.MeshStandardMaterial({ map, alphaTest: 0.45, side: THREE.DoubleSide, roughness: 1 })
      }),
    [],
  )
  const card = useMemo(() => new THREE.PlaneGeometry(1, 1).translate(0, 0.5, 0), [])
  useEffect(() => () => {
    mats.forEach((m) => (m.map.dispose(), m.dispose()))
    card.dispose()
  }, [mats, card])
  const refs = useRef([])
  const shadowRef = useRef()
  useLayoutEffect(() => {
    const m4 = new THREE.Matrix4()
    // Every card turned to face the fixed camera (upright).
    const q = new THREE.Quaternion().setFromAxisAngle(new THREE.Vector3(0, 1, 0), Math.atan2(AZIMUTH.x, AZIMUTH.y))
    const one = new THREE.Quaternion()
    const c = new THREE.Color()
    const counts = [0, 0, 0, 0]
    spots.forEach(([x, y, s], i) => {
      const k = kinds[i]
      const kind = TREE_KINDS[k]
      const [wx, wz] = toWorld([x, y])
      const h = kind.height * s * (forest ? 1.15 : 1)
      m4.compose(new THREE.Vector3(wx, 0, wz), q, new THREE.Vector3(h * kind.aspect, h, 1))
      const mesh = refs.current[k]
      mesh.setMatrixAt(counts[k], m4)
      // A little colour difference from tree to tree.
      mesh.setColorAt(counts[k], c.setHSL(0.22 + ((i * 37) % 10) / 400, 0.15 + ((i * 13) % 10) / 100, 0.88 + ((i * 7) % 10) / 100))
      counts[k]++
      if (shadows) {
        m4.compose(new THREE.Vector3(wx, h * 0.62, wz), one, new THREE.Vector3(h * kind.aspect * 0.38, h * 0.3, h * kind.aspect * 0.38))
        shadowRef.current.setMatrixAt(i, m4)
      }
    })
    refs.current.forEach((mesh, k) => {
      if (!mesh) return
      mesh.count = counts[k]
      mesh.instanceMatrix.needsUpdate = true
      if (mesh.instanceColor) mesh.instanceColor.needsUpdate = true
      mesh.computeBoundingSphere()
    })
    if (shadows) {
      shadowRef.current.instanceMatrix.needsUpdate = true
      shadowRef.current.computeBoundingSphere()
    }
  }, [spots, kinds, shadows, forest])
  return (
    <group>
      {mats.map((mat, k) => (
        <instancedMesh key={k} ref={(el) => (refs.current[k] = el)} args={[card, mat, spots.length]} receiveShadow raycast={() => null} />
      ))}
      {shadows && (
        // The crowns' shadows on the ground, cast by hidden round shapes (the cards would cast flat slivers).
        <instancedMesh ref={shadowRef} args={[undefined, undefined, spots.length]} castShadow raycast={() => null}>
          <icosahedronGeometry args={[1, 1]} />
          <meshBasicMaterial colorWrite={false} depthWrite={false} />
        </instancedMesh>
      )}
    </group>
  )
}

function Lamps({ m }) {
  const poles = useMemo(
    () =>
      lampSpots().map(([x, y]) => {
        const [wx, wz] = toWorld([x, y])
        return [wx, 2, wz, 0.14, 4, 0.14]
      }),
    [],
  )
  return <Boxes items={poles} material={m.post} shadow={false} />
}

// ---------------------------------------------------------------- labels

const FONT = '"Be Vietnam Pro", "Inter Variable", system-ui, sans-serif'

/** A marker drawn into a texture: a round Block letter, or the "Your room" pill with a stem. */
function labelTexture(text, tone) {
  const ratio = 3
  const c = document.createElement('canvas')
  const g = c.getContext('2d')
  const font = `700 ${tone === 'pin' ? 14 : 13}px ${FONT}`
  g.font = font
  const textW = Math.ceil(g.measureText(text).width)
  const w = tone === 'pin' ? textW + 24 : 26
  const head = tone === 'pin' ? 28 : 26
  const stem = tone === 'pin' ? 14 : 7
  c.width = (w + 4) * ratio
  c.height = (head + stem + 4) * ratio
  g.scale(ratio, ratio)
  g.font = font
  const fill = tone === 'pin' ? BRAND : '#f28c38'
  g.shadowColor = 'rgba(0,0,0,0.28)'
  g.shadowBlur = 3
  g.shadowOffsetY = 1
  g.fillStyle = fill
  g.beginPath()
  g.roundRect(2, 2, w, head, head / 2)
  g.fill()
  g.shadowColor = 'transparent'
  g.lineWidth = 2
  g.strokeStyle = '#ffffff'
  g.stroke()
  g.fillStyle = tone === 'pin' ? fill : '#ffffff'
  g.fillRect(2 + w / 2 - 1, 2 + head, 2, stem)
  g.fillStyle = '#ffffff'
  g.textAlign = 'center'
  g.textBaseline = 'middle'
  g.fillText(text, 2 + w / 2, 2 + head / 2 + 0.5)
  const tex = new THREE.CanvasTexture(c)
  tex.colorSpace = THREE.SRGBColorSpace
  return { tex, px: [c.width / ratio, c.height / ratio] }
}

/** A label that keeps its size on screen and stays visible over the buildings, drawn by WebGL (no DOM over the map). */
function Label({ position, text, tone }) {
  const { tex, px } = useMemo(() => labelTexture(text, tone), [text, tone])
  useEffect(() => () => tex.dispose(), [tex])
  const height = useThree((s) => s.size.height)
  const camera = useThree((s) => s.camera)
  // With sizeAttenuation off, a scale of 1 spans 2 / P11 of the screen height (P11 = 1 / tan(fov / 2)).
  const unit = (2 * Math.tan(THREE.MathUtils.degToRad(camera.fov) / 2)) / height
  return (
    <sprite position={position} scale={[px[0] * unit, px[1] * unit, 1]} center={[0.5, 0]} renderOrder={10} raycast={() => null}>
      <spriteMaterial map={tex} sizeAttenuation={false} depthTest={false} depthWrite={false} transparent toneMapped={false} />
    </sprite>
  )
}

// ---------------------------------------------------------------- the way to the picked place

/** The walking route along the walkways: a blue line with a white edge (it stands out from the brick paths), white dashes, a dot at each end. */
function Route({ points }) {
  const line = useMemo(() => points.map((p) => {
    const [x, z] = toWorld(p)
    return [x, 0.45, z]
  }), [points])
  const [sx, , sz] = line[0]
  const [ex, , ez] = line.at(-1)
  return (
    <group>
      <Line points={line.map(([x, y, z]) => [x, y - 0.05, z])} color="#ffffff" lineWidth={5} worldUnits toneMapped={false} depthTest={false} transparent renderOrder={20} />
      <Line points={line} color="#1a73e8" lineWidth={3.4} worldUnits toneMapped={false} depthTest={false} transparent renderOrder={20} />
      <Line points={line.map(([x, y, z]) => [x, y + 0.05, z])} color="#fff4e6" lineWidth={0.7} worldUnits dashed dashSize={2.5} gapSize={2} toneMapped={false} depthTest={false} transparent renderOrder={20} />
      <mesh position={[sx, 0.6, sz]} rotation-x={-Math.PI / 2} renderOrder={21}>
        <circleGeometry args={[3, 24]} />
        <meshBasicMaterial color="#1f9d55" toneMapped={false} depthTest={false} transparent />
      </mesh>
      <mesh position={[ex, 0.6, ez]} rotation-x={-Math.PI / 2} renderOrder={21}>
        <ringGeometry args={[2.2, 3.6, 24]} />
        <meshBasicMaterial color="#1a73e8" toneMapped={false} depthTest={false} transparent />
      </mesh>
    </group>
  )
}

// ---------------------------------------------------------------- camera

const ELEVATION = Math.PI / 4 // 45° down onto the campus
const AZIMUTH = new THREE.Vector2(Math.sin(THREE.MathUtils.degToRad(38.7)), -Math.cos(THREE.MathUtils.degToRad(38.7))) // from the north-east (38.7° east of north), the pitch side

/** The site's outline and the tops of its buildings: what the one fixed view must hold. */
const FRAME_POINTS = [
  ...boundary.map((p) => {
    const [x, z] = toWorld(p)
    return new THREE.Vector3(x, 0, z)
  }),
  ...features.filter((f) => f.height > 0).map((f) => new THREE.Vector3(f.world[0], f.height, f.world[1])),
]

/**
 * One fixed camera: 45° down from the north (the pitch side), framing the whole site with a small margin. Nothing turns or
 * zooms it; it only refits when the map's frame changes size. `apiRef.project(id)` gives a feature's top on screen.
 */
function FixedCamera({ apiRef }) {
  const camera = useThree((s) => s.camera)
  const size = useThree((s) => s.size)
  const invalidate = useThree((s) => s.invalidate)

  useLayoutEffect(() => {
    const dir = new THREE.Vector3(AZIMUTH.x * Math.cos(ELEVATION), Math.sin(ELEVATION), AZIMUTH.y * Math.cos(ELEVATION))
    const target = new THREE.Vector3(0, 0, 0)
    // The site's extent on screen (NDC) from a distance, without any shift of the picture.
    const bounds = (d) => {
      camera.clearViewOffset()
      camera.position.copy(target).addScaledVector(dir, d)
      camera.lookAt(target)
      camera.updateMatrixWorld()
      camera.updateProjectionMatrix()
      const b = { minX: Infinity, maxX: -Infinity, minY: Infinity, maxY: -Infinity }
      for (const p of FRAME_POINTS) {
        const v = p.clone().project(camera)
        b.minX = Math.min(b.minX, v.x)
        b.maxX = Math.max(b.maxX, v.x)
        b.minY = Math.min(b.minY, v.y)
        b.maxY = Math.max(b.maxY, v.y)
      }
      return b
    }
    // Margins in pixels: above, room for the labels over the roofs (Block letters, "Your room") and the map's buttons.
    const MARGIN = { top: 64, bottom: 14, side: 14 }
    const top = 1 - (2 * MARGIN.top) / size.height
    const bottom = -1 + (2 * MARGIN.bottom) / size.height
    const side = 1 - (2 * MARGIN.side) / size.width
    // The nearest distance at which the site fits between those margins.
    const fits = (d) => {
      const b = bounds(d)
      return b.maxX - b.minX <= 2 * side && b.maxY - b.minY <= top - bottom
    }
    let lo = 150
    let hi = 2500
    for (let i = 0; i < 30; i++) {
      const mid = (lo + hi) / 2
      if (fits(mid)) hi = mid
      else lo = mid
    }
    // Centre the site in the frame: perspective leaves more room above it, so the picture is shifted (not turned).
    const b = bounds(hi)
    const cx = (b.minX + b.maxX) / 2
    // Centre between the margins (the top one is the larger).
    const cy = (b.minY + b.maxY) / 2 - (top + bottom) / 2
    camera.setViewOffset(size.width, size.height, (cx * size.width) / 2, (-cy * size.height) / 2, size.width, size.height)
    camera.updateProjectionMatrix()
    invalidate()
  }, [camera, size.width, size.height, invalidate])

  useEffect(() => {
    apiRef.current = {
      /** A feature's top in pixels of the map's frame, or null when it is off screen. */
      project: (id) => {
        const f = features.find((x) => x.id === id)
        if (!f) return null
        const v = new THREE.Vector3(f.world[0], Math.max(f.height, 2), f.world[1]).project(camera)
        if (Math.abs(v.x) > 1 || Math.abs(v.y) > 1) return null
        return [((v.x + 1) / 2) * size.width, ((1 - v.y) / 2) * size.height]
      },
      /** A plan point on the ground, in pixels of the map's frame. */
      projectPlan: (p) => {
        const [x, z] = toWorld(p)
        const v = new THREE.Vector3(x, 0.5, z).project(camera)
        return [((v.x + 1) / 2) * size.width, ((1 - v.y) / 2) * size.height]
      },
    }
    return () => {
      apiRef.current = null
    }
  }, [apiRef, camera, size.width, size.height])

  return null
}

// ---------------------------------------------------------------- the scene

export default function CampusScene({ apiRef, selected, hovered, onHover, onSelect, onMiss, layers, mine, route, effects = true }) {
  const m = useMaterials()
  useEffect(() => () => {
    m.textures.forEach((tex) => tex.dispose())
    Object.values(m).forEach((x) => x?.isMaterial && x.dispose())
  }, [m])
  useEffect(() => () => (document.body.style.cursor = ''), [])
  const trees = useMemo(() => treeSpots(), [])
  const woods = useMemo(() => forestSpots(), [])

  const stateOf = (f) => (f.id === selected ? 'selected' : f.id === hovered ? 'hovered' : null)
  return (
    <Canvas
      shadows
      flat={effects}
      dpr={[1, 2]}
      frameloop="demand"
      camera={{ position: [-150, 400, 380], fov: 30, near: 2, far: 4000 }}
      onPointerMissed={onMiss}
      gl={{ antialias: true, powerPreference: 'high-performance' }}
      aria-label={t('3D campus map')}
      style={{ background: SKY }}
    >
      <color attach="background" args={[SKY]} />
      <fog attach="fog" args={[SKY, ...FOG]} />
      {effects && <SoftShadows size={22} samples={14} focus={0.55} />}
      <hemisphereLight args={['#eef4fa', '#61744a', 0.9]} />
      <directionalLight
        position={[110, 240, -190]}
        color="#fff0d8"
        intensity={2.9}
        castShadow
        shadow-mapSize={[4096, 4096]}
        shadow-camera-left={-260}
        shadow-camera-right={260}
        shadow-camera-top={260}
        shadow-camera-bottom={-260}
        shadow-camera-far={900}
        shadow-bias={-0.0003}
        shadow-normalBias={0.5}
      />
      {/* Soft sky light for the glass and the water, made here (no image download). */}
      <Environment resolution={256} environmentIntensity={0.6}>
        <Lightformer form="rect" intensity={2.2} position={[0, 20, -30]} scale={[60, 14, 1]} color="#eaf2ff" />
        <Lightformer form="rect" intensity={1.3} position={[-30, 8, 10]} rotation-y={Math.PI / 2} scale={[40, 10, 1]} />
        <Lightformer form="rect" intensity={0.9} position={[30, 6, 10]} rotation-y={-Math.PI / 2} scale={[40, 10, 1]} color="#fff3e2" />
        <Lightformer form="circle" intensity={3} position={[10, 40, -10]} rotation-x={Math.PI / 2} scale={12} color="#fff6e8" />
      </Environment>

      <Ground />
      {layers.trees && <Trees spots={trees} shadows />}
      {layers.trees && <Trees spots={woods} shadows={false} forest />}
      <Lamps m={m} />
      <Cars />
      {features.map((f) =>
        layers[f.kind] ? (
          <Feature key={f.id} f={f} m={m} state={stateOf(f)} onHover={onHover} onSelect={onSelect} mine={mine?.feature?.id === f.id ? mine : null} labels={layers.labels} />
        ) : null,
      )}
      {route && <Route points={route.points} />}
      <FixedCamera apiRef={apiRef} />
      {effects && (
        <EffectComposer multisampling={8} enableNormalPass={false}>
          <N8AO aoRadius={6} distanceFalloff={1} intensity={2.6} quality="high" color="#1b2116" />
          <ToneMapping mode={ToneMappingMode.ACES_FILMIC} />
        </EffectComposer>
      )}
    </Canvas>
  )
}
