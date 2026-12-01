/*
 * Student › Campus map: the FPT education complex in Tân Uyên in 3D, traced from the official aerial render, with the
 * student's own Block and floor marked. Without WebGL it falls back to a flat site plan (SvgPlan).
 */
import { Component, Suspense, lazy, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { useSearchParams } from 'react-router'
import { BedDouble, Building2, ChevronDown, ChevronRight, Footprints, Layers as LayersIcon, MapPin, RotateCw, Sofa, Users, X } from 'lucide-react'
import { api } from '@/api/endpoints'
import { useQuery } from '@/api/hooks'
import { useSession } from '@/app/session'
import { useMobileBar } from '@/components/layout/MobileBar'
import { Card } from '@/components/ui/Display'
import { SearchInput } from '@/components/ui/Field'
import { Popover } from '@/components/ui/Popover'
import { InfoTip } from '@/components/ui/Tooltip'
import { Switch } from '@/components/ui/Choice'
import { cx } from '@/lib/cx'
import { formatNumber } from '@/lib/format'
import { getLang, t, tr } from '@/i18n'
import { FLOOR_HEIGHT, KINDS, featureForBlock, featureName, features, kindOf, walkways } from './mapData'
import { buildGraph, gateOf, route as findRoute } from './routing'
import SvgPlan from './SvgPlan'

const CampusScene = lazy(() => import('./CampusScene'))

function hasWebGL() {
  try {
    const c = document.createElement('canvas')
    return Boolean(window.WebGLRenderingContext && (c.getContext('webgl2') || c.getContext('webgl')))
  } catch {
    return false
  }
}

/** A 3D scene that fails to start (lost context, old driver) shows the flat plan instead of breaking the page. */
class SceneBoundary extends Component {
  state = { failed: false }
  static getDerivedStateFromError() {
    return { failed: true }
  }
  render() {
    return this.state.failed ? this.props.fallback : this.props.children
  }
}

// The walkway network, built once.
const GRAPH = buildGraph(walkways, features)
const GATE = gateOf(walkways)

const ALL_LAYERS = { ...Object.fromEntries(KINDS.map((k) => [k.id, true])), trees: true, labels: true }

export default function CampusMap() {
  useMobileBar('Campus map')
  const { term } = useSession()
  const [params] = useSearchParams()
  const allocation = useQuery(['allocation', term?.id], ({ signal }) => api.me.allocation({ termId: term?.id }, { signal }))
  const blocks = useQuery(['campus-blocks'], ({ signal }) => api.campus.blocks(undefined, { signal }))
  const catalog = useQuery(['catalog', term?.id], ({ signal }) => api.catalog.get({ termId: term?.id }, { signal }))
  const a = allocation.data?.allocation

  const mine = useMemo(() => {
    const feature = featureForBlock(a?.block)
    return a && feature ? { feature, floor: a.floor, room: a.room, bed: a.bed, block: a.blockLabel ?? a.block } : null
  }, [a])

  const webgl = useMemo(hasWebGL, [])
  const [selected, setSelected] = useState(() => features.find((f) => f.id === params.get('b'))?.id ?? null)
  const [hovered, setHovered] = useState(null)
  const [layers, setLayers] = useState(ALL_LAYERS)
  // Ambient occlusion and bloom cost a phone too much: they are kept for wider screens.
  const effects = useMemo(() => {
    try {
      return window.matchMedia('(min-width: 768px)').matches
    } catch {
      return true
    }
  }, [])
  const api3d = useRef(null)
  const frame = useRef(null)
  const current = features.find((f) => f.id === selected) ?? null
  // The way there: from the student's building, or from the east gate for a student without a room.
  const way = useMemo(() => {
    if (!current || current.id === mine?.feature?.id) return null
    const r = findRoute(GRAPH, mine?.feature ?? GATE, current)
    return r && { ...r, from: mine ? 'mine' : 'gate' }
  }, [current, mine])

  // From My room ("View on the map"): open the student's building once the allocation is known.
  const focusedMine = useRef(false)
  useEffect(() => {
    if (focusedMine.current || params.get('focus') !== 'mine' || !mine) return
    focusedMine.current = true
    setSelected(mine.feature.id)
  }, [params, mine])

  // Where the popup points: the selected building's top on screen, found once the 3D view is ready and on resize.
  const [anchor, setAnchor] = useState(null)
  const [avoid, setAvoid] = useState([])
  useLayoutEffect(() => {
    if (!selected || !webgl) return setAnchor(null)
    let frameId
    let tries = 0
    const routePoints = () => {
      // The route on screen, every ~10 m, so the popup can keep off it.
      const pts = []
      const list = way?.points ?? []
      for (let i = 1; i < list.length; i++) {
        const [ax, ay] = list[i - 1]
        const [bx, by] = list[i]
        const n = Math.max(1, Math.ceil(Math.hypot(bx - ax, by - ay) / 10))
        for (let k = 0; k <= n; k++) pts.push(api3d.current.projectPlan([ax + ((bx - ax) * k) / n, ay + ((by - ay) * k) / n]))
      }
      return pts
    }
    const place = () => {
      const p = api3d.current?.project(selected)
      if (p) {
        setAnchor(p)
        setAvoid(routePoints())
      } else if (tries++ < 120) frameId = requestAnimationFrame(place)
    }
    place()
    const box = frame.current
    const observer = new ResizeObserver(() =>
      requestAnimationFrame(() => {
        if (!api3d.current) return
        setAnchor(api3d.current.project(selected))
        setAvoid(routePoints())
      }),
    )
    if (box) observer.observe(box)
    return () => {
      cancelAnimationFrame(frameId)
      observer.disconnect()
    }
  }, [selected, webgl, way])

  const onMiss = useCallback(() => setSelected(null), [])
  const plan = <SvgPlan selected={selected} onSelect={setSelected} layers={layers} mine={mine} />
  const blockOf = (f) => blocks.data?.items?.find((b) => b.code === f?.block) ?? null

  return (
    // One screen on a computer: the map fills the window under the header, the side panel's list scrolls inside it.
    <div className="mx-auto flex w-full flex-col px-4 pt-2 pb-4 lg:min-h-0 lg:max-w-[1600px] lg:flex-1 lg:px-6 lg:py-4">
      <header className="flex items-baseline gap-3 max-lg:sr-only lg:mb-3 lg:shrink-0">
        <h1 className="text-h1 font-bold tracking-tight text-fg">{t('Campus map')}</h1>
        <p className="flex min-w-0 items-center gap-1.5 text-base text-fg-secondary">
          <span className="truncate">{t('FPT education complex, Tân Uyên: dormitories, lecture halls and facilities')}</span>
          <InfoTip label={t('A model drawn from the official perspective render of the complex: positions, sizes and floors are approximate, not survey drawings. Block letters are placed on the dormitories for orientation.')} side="bottom" align="start" className="shrink-0" />
        </p>
      </header>

      <div className="flex flex-col gap-3 lg:min-h-0 lg:flex-1 lg:flex-row lg:gap-4">
        {/* The map: one fixed 45° view; buildings are picked by a click */}
        <Card padding="none" className="relative h-[62vh] min-h-[380px] overflow-hidden lg:h-auto lg:min-h-0 lg:flex-1">
          <div ref={frame} className="absolute inset-0 select-none">
            {webgl ? (
              <SceneBoundary fallback={plan}>
                <Suspense fallback={<SceneLoading />}>
                  <CampusScene
                    apiRef={api3d}
                    selected={selected}
                    hovered={hovered}
                    onHover={setHovered}
                    onSelect={setSelected}
                    onMiss={onMiss}
                    layers={layers}
                    mine={mine}
                    route={way}
                    effects={effects}
                  />
                </Suspense>
              </SceneBoundary>
            ) : (
              plan
            )}
          </div>

          <div className="pointer-events-none absolute top-3 right-3 z-40 flex items-center gap-2">
            <div className="pointer-events-auto">
              <LayersButton layers={layers} onChange={(k, v) => setLayers((l) => ({ ...l, [k]: v }))} />
            </div>
          </div>


          {current && (
            <BuildingPopup
              f={current}
              anchor={webgl ? anchor : null}
              frame={frame}
              block={blockOf(current)}
              blocksLoading={blocks.loading}
              blocksError={!blocks.data && Boolean(blocks.error)}
              onRetry={blocks.reload}
              way={way}
              avoid={avoid}
              classes={catalog.data?.roomClasses}
              mine={mine?.feature?.id === current.id ? mine : null}
              onClose={() => setSelected(null)}
            />
          )}
        </Card>
        <p className="text-sm text-fg-tertiary lg:hidden">{t('A model drawn from the official perspective render of the complex: positions, sizes and floors are approximate, not survey drawings. Block letters are placed on the dormitories for orientation.')}</p>

        {/* The side panel: the complex and your room on top, the list fills the rest and scrolls */}
        <Card as="aside" padding="none" aria-label={t('Map details')} className="flex flex-col overflow-hidden lg:min-h-0 lg:w-[320px] lg:shrink-0">
          <Overview mine={mine} allocationLoading={allocation.loading} hasAllocation={Boolean(a)} onShowMine={() => mine && setSelected(mine.feature.id)} />
          <PlaceList selected={selected} mine={mine} onPick={setSelected} layers={layers} blocks={blocks.data?.items} />
        </Card>
      </div>
    </div>
  )
}

function SceneLoading() {
  return (
    <div className="flex size-full items-center justify-center bg-[#dfe9f2] text-base text-fg-secondary" role="status">
      {t('Loading the 3D map…')}
    </div>
  )
}

function LayersButton({ layers, onChange }) {
  const hidden = KINDS.filter((k) => !layers[k.id]).length
  return (
    <Popover
      width={248}
      trigger={({ toggle, props }) => (
        <button
          type="button"
          onClick={toggle}
          {...props}
          aria-label={t('Layers')}
          className="flex h-8 items-center gap-1.5 rounded-md border border-line-strong bg-surface px-2.5 text-base whitespace-nowrap text-fg shadow-card hover:border-primary hover:text-fg-brand lg:px-3"
        >
          <LayersIcon size={16} aria-hidden="true" />
          <span className="max-sm:hidden">{t('Layers')}</span>
          {hidden > 0 && <span className="max-sm:hidden rounded-full bg-primary-subtle px-1.5 text-xs font-medium text-fg-brand tabular">{t('{n} hidden', { n: hidden })}</span>}
        </button>
      )}
    >
      <div className="flex flex-col gap-2.5 p-4">
        {KINDS.map((k) => (
          <label key={k.id} className="flex cursor-pointer items-center gap-2 text-base text-fg">
            <input type="checkbox" className="size-4 accent-[var(--color-primary)]" checked={layers[k.id]} onChange={(e) => onChange(k.id, e.target.checked)} />
            <span className="size-2.5 shrink-0 rounded-full" style={{ background: k.color }} aria-hidden="true" />
            {t(k.label)}
          </label>
        ))}
        <div className="mt-1 flex flex-col gap-2.5 border-t border-line pt-3">
          <Switch size="sm" checked={layers.trees} onChange={(v) => onChange('trees', v)} label="Trees" />
          <Switch size="sm" checked={layers.labels} onChange={(v) => onChange('labels', v)} label="Block letters" />
        </div>
      </div>
    </Popover>
  )
}

/** One sentence on what a place is, from what the renders show. */
function describe(f) {
  if (f.kind === 'dorm') return t('Student housing, {n} floors, a balcony to every room and a glazed lobby.', { n: f.floors })
  if (f.kind === 'academic') return t('Lecture block round a light well, ribbon windows on every floor.')
  if (f.shape === 'main') return t('Shifted floors behind red fins, with planted terraces: the centre of the campus.')
  if (f.style === 'colonnade') return t('Round hall ringed by red columns, open to the sky in the middle.')
  if (f.style === 'tanks') return t('Water treatment tanks.')
  if (f.style === 'office') return t('Office building, {n} floors.', { n: f.floors })
  if (f.shape === 'round' && f.kind === 'service') return t('Round hall with a ribbon of windows.')
  if (f.kind === 'service') return t('Low-rise building on the west road.')
  if (f.shape === 'track') return t('Football pitch inside a running track, with a small court at each end.')
  if (f.kind === 'sport') return t('Outdoor sports ground.')
  if (f.kind === 'parking') return t('Parking under solar roofs.')
  return t('Landscaped open space.')
}

/** A row of short figures: value on top, label under it. */
function Stats({ items }) {
  return (
    <dl className="grid divide-x divide-line rounded-lg bg-subtle/70" style={{ gridTemplateColumns: `repeat(${items.length}, minmax(0, 1fr))` }}>
      {items.map(([label, value]) => (
        <div key={label} className="flex min-w-0 flex-col items-center px-1 py-1.5">
          <dd className="truncate text-sm font-semibold text-fg tabular">{value}</dd>
          <dt className="truncate text-xs text-fg-tertiary">{t(label)}</dt>
        </div>
      ))}
    </dl>
  )
}

/** "1–4", "1–4, 9": a sorted list of Floors as ranges. */
function floorRanges(floors) {
  const out = []
  for (const n of floors) {
    const last = out.at(-1)
    if (last && n === last[1] + 1) last[1] = n
    else out.push([n, n])
  }
  return out.map(([a, b]) => (a === b ? String(a) : `${a}–${b}`)).join(', ')
}

const furnitureName = (line) => (getLang() === 'vi' ? line.typeVi || line.type : line.type)

/**
 * The small window over a building: what it is and, for a dormitory, who lives there, its Room Classes by Floor with
 * their furniture and its Room Types (GET /campus/blocks and /catalog). Placed over the building, kept inside the map.
 */
function BuildingPopup({ f, anchor, avoid = [], frame, block, blocksLoading, blocksError, onRetry, way, classes, mine, onClose }) {
  const ref = useRef(null)
  const [style, setStyle] = useState({ visibility: 'hidden' })
  useLayoutEffect(() => {
    const box = frame.current?.getBoundingClientRect()
    const el = ref.current
    if (!box || !el) return
    const w = el.offsetWidth
    const h = el.offsetHeight
    if (!anchor) {
      // No 3D position (flat plan, or not ready): bottom-left corner.
      setStyle({ left: 12, bottom: 12 })
      return
    }
    // Above the building when that covers neither the building nor the route; else the corner of the map that covers
    // the fewest route points (the building's top counts most), nearest the building on a tie.
    const [x, y] = anchor
    const gap = 18
    const pad = 12
    const top0 = 56 // below the Night and Layers buttons
    const candidates = [
      { left: Math.min(Math.max(x - w / 2, pad), box.width - w - pad), top: y - h - gap },
      { left: pad, top: top0 },
      { left: box.width - w - pad, top: top0 },
      { left: pad, top: box.height - h - pad },
      { left: box.width - w - pad, top: box.height - h - pad },
    ].filter((c) => c.top >= pad && c.top + h <= box.height - pad + 1)
    const covers = (c, [px, py]) => px >= c.left - 8 && px <= c.left + w + 8 && py >= c.top - 8 && py <= c.top + h + 8
    const score = (c) => (covers(c, [x, y]) ? 1000 : 0) + avoid.filter((p) => covers(c, p)).length
    const best = candidates
      .map((c, i) => ({ c, s: score(c) + (i === 0 ? -0.5 : 0), d: Math.hypot(c.left + w / 2 - x, c.top + h / 2 - y) }))
      .sort((a, b) => a.s - b.s || a.d - b.d)[0]
    setStyle(best ? { left: best.c.left, top: best.c.top } : { left: pad, top: top0 })
  }, [anchor, avoid, frame, f, block, classes, mine, way, blocksError])

  const kind = kindOf(f.kind)
  const isDorm = f.kind === 'dorm'
  const furnitureOf = (id) => (classes ?? []).find((c) => String(c.id) === String(id))?.furniture ?? []

  return (
    <section
      ref={ref}
      role="dialog"
      aria-label={featureName(f)}
      style={style}
      className="absolute z-50 flex w-[300px] max-w-[calc(100%-24px)] flex-col gap-2.5 rounded-xl border border-line bg-surface p-3.5 shadow-dropdown"
    >
      <div className="flex items-start gap-2">
        <div className="flex min-w-0 flex-1 flex-col">
          <span className="flex items-center gap-1.5 text-xs font-medium text-fg-tertiary">
            <span className="size-2 rounded-full" style={{ background: kind.color }} aria-hidden="true" />
            {t(kind.label)}
          </span>
          <h2 className="flex items-center gap-2 text-base font-semibold text-fg">
            <span className="truncate">{featureName(f)}</span>
            {f.block && !featureName(f).endsWith(` ${f.block}`) && <span className="shrink-0 rounded bg-primary-subtle px-1.5 py-0.5 text-xs font-semibold text-fg-brand">{t('Block {code}', { code: f.block })}</span>}
          </h2>
        </div>
        <button type="button" onClick={onClose} aria-label={t('Close')} title={t('Close')} className="-mt-1 -mr-1 flex size-7 shrink-0 items-center justify-center rounded-md text-fg-tertiary hover:bg-subtle hover:text-fg">
          <X size={16} aria-hidden="true" />
        </button>
      </div>

      {way && (
        <p className="flex items-center gap-1.5 rounded-md bg-[#e8f0fe] px-2.5 py-1.5 text-sm text-[#1557b0]">
          <Footprints size={15} aria-hidden="true" className="shrink-0" />
          <span>
            <b className="font-semibold tabular">{t('≈{m} m · {min} min walk', { m: formatNumber(way.metres), min: way.minutes })}</b>{' '}
            {way.from === 'mine' ? t('from your building (blue line).') : t('from the east gate (blue line).')}
          </span>
        </p>
      )}

      {mine && (
        <p className="rounded-md bg-primary px-2.5 py-1.5 text-sm font-medium text-fg-on-brand">
          {t('You live here: room {room}, bed {bed}, floor {floor}.', { room: mine.room, bed: mine.bed, floor: mine.floor })}
        </p>
      )}

      {isDorm && block ? (
        <>
          <div className="flex flex-wrap gap-1.5">
            <span className={cx('inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-xs font-semibold', block.gender === 'Female' ? 'bg-[#fde7f1] text-[#b4236b]' : 'bg-[#e3effd] text-[#1d5fb8]')}>
              <Users size={13} aria-hidden="true" />
              {block.gender === 'Female' ? t('For female students') : t('For male students')}
            </span>
            <span className="inline-flex items-center rounded-full bg-subtle px-2 py-0.5 text-xs font-medium text-fg-secondary">{t('{n} floors', { n: block.floors })}</span>
            <span className="inline-flex items-center rounded-full bg-subtle px-2 py-0.5 text-xs font-medium text-fg-secondary tabular">{t('{rooms} rooms · {beds} beds', { rooms: formatNumber(block.rooms), beds: formatNumber(block.beds) })}</span>
            {block.status !== 'Active' && <span className="inline-flex items-center rounded-full bg-warning-bg px-2 py-0.5 text-xs font-medium text-warning-fg">{t('Not in use')}</span>}
          </div>

          {block.classes.length > 0 && (
            <div className="flex flex-col gap-1.5">
              <h3 className="text-xs font-semibold tracking-wide text-fg-tertiary uppercase">{t('Room classes')}</h3>
              <ul className="flex flex-col gap-1.5">
                {block.classes.map((c) => {
                  const items = furnitureOf(c.roomClassId)
                  return (
                    <li key={c.roomClassId} className="flex flex-col rounded-md bg-subtle/70 px-2.5 py-1.5">
                      <span className="flex items-baseline justify-between gap-2 text-sm">
                        <span className="font-semibold text-fg">{tr(c.roomClass)}</span>
                        <span className="text-xs text-fg-tertiary">{t('Floors {range}', { range: floorRanges(c.floors) })}</span>
                      </span>
                      {items.length > 0 && (
                        <span className="flex items-start gap-1 text-xs text-fg-secondary">
                          <Sofa size={12} aria-hidden="true" className="mt-0.5 shrink-0" />
                          <span className="[text-wrap:pretty]">{items.map((x) => (x.quantity > 1 ? `${furnitureName(x)} ×${x.quantity}` : furnitureName(x))).join(', ')}</span>
                        </span>
                      )}
                    </li>
                  )
                })}
              </ul>
            </div>
          )}

          {block.roomTypes.length > 0 && (
            <p className="flex items-center gap-1.5 text-sm text-fg-secondary">
              <BedDouble size={14} aria-hidden="true" className="shrink-0 text-fg-tertiary" />
              {t('Rooms of {list} beds', { list: block.roomTypes.map((rt) => rt.beds).join(', ') })}
            </p>
          )}
        </>
      ) : isDorm && f.block && blocksError ? (
        <div className="flex items-center justify-between gap-2 rounded-md bg-warning-bg px-2.5 py-1.5 text-sm text-warning-fg">
          <span>{t('Could not load this Block from the server.')}</span>
          <button type="button" onClick={onRetry} className="flex shrink-0 items-center gap-1 font-medium underline-offset-2 hover:underline">
            <RotateCw size={13} aria-hidden="true" />
            {t('Retry')}
          </button>
        </div>
      ) : isDorm && f.block && (blocksLoading || !block) ? (
        <p className="text-sm text-fg-tertiary">{blocksLoading ? t('Loading…') : t('Block {code} is not in the system yet.', { code: f.block })}</p>
      ) : isDorm ? (
        <p className="text-sm text-fg-tertiary">{t('Not linked to a Block of the system yet.')}</p>
      ) : (
        <>
          <p className="text-sm text-fg-secondary">{describe(f)}</p>
          <Stats
            items={[
              ...(f.floors > 0 ? [['Floors', f.floors]] : []),
              ['Plan size', f.shape === 'round' ? t('Ø {n} m', { n: f.size[0] }) : `${Math.round(f.size[0])}×${Math.round(f.size[1])} m`],
              ['Area', t('{n} m²', { n: formatNumber(f.area) })],
            ]}
          />
        </>
      )}
    </section>
  )
}

function Overview({ mine, allocationLoading, hasAllocation, onShowMine }) {
  return (
    <section className="flex shrink-0 flex-col gap-2 border-b border-line px-4 py-3">
      <div className="flex items-center gap-2">
        <Building2 size={16} aria-hidden="true" className="shrink-0 text-fg-brand" />
        <h2 className="text-base font-semibold text-fg">{t('FPT education complex')}</h2>
      </div>
      <p className="text-xs text-fg-tertiary">
        {t('{ha} ha · ≈{n} students · started {date}', { ha: formatNumber(8.4, { decimals: 1 }), n: formatNumber(4000), date: '06/2025' })}
      </p>
      {mine ? (
        <button
          type="button"
          onClick={onShowMine}
          className="flex items-center gap-2.5 rounded-lg border border-primary/30 bg-primary-subtle px-3 py-2 text-left hover:border-primary"
        >
          <MapPin size={18} aria-hidden="true" className="shrink-0 text-fg-brand" />
          <span className="flex min-w-0 flex-1 flex-col">
            <span className="text-sm font-semibold text-fg-brand">{t('Your room {room}', { room: mine.room })}</span>
            <span className="text-xs text-fg-secondary">{t('{block} · floor {floor} · lit on the map', { block: tr(mine.block), floor: mine.floor })}</span>
          </span>
          <span className="shrink-0 text-xs font-medium text-fg-brand">{t('Show')}</span>
        </button>
      ) : (
        <p className="text-sm text-fg-secondary">
          {!allocationLoading && !hasAllocation ? t('Once a room is assigned to you, its building is lit on the map.') + ' ' : ''}
          {t('Click a building on the map to see it.')}
        </p>
      )}
    </section>
  )
}

/** The places by kind, in groups that open and close (dormitories open); search opens every group. */
function PlaceList({ selected, mine, onPick, layers, blocks }) {
  const [query, setQuery] = useState('')
  const [open, setOpen] = useState({ dorm: true })
  const q = query.trim().toLowerCase()
  const match = (f) => !q || featureName(f).toLowerCase().includes(q) || (f.block && t('Block {code}', { code: f.block }).toLowerCase().includes(q))
  const groups = KINDS.map((k) => ({ kind: k, list: features.filter((f) => f.kind === k.id && match(f)) })).filter((g) => g.list.length)
  const genderOf = (f) => blocks?.find((b) => b.code === f.block)?.gender
  return (
    <section className="flex flex-col lg:min-h-0 lg:flex-1" aria-label={t('Places on the map')}>
      <div className="shrink-0 px-4 pt-3 pb-2">
        <SearchInput size="sm" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Find a building or Block…" aria-label={t('Find a building or Block…')} />
      </div>
      <div className="flex flex-col pb-2 lg:min-h-0 lg:flex-1 lg:overflow-y-auto">
        {groups.length === 0 && <p className="px-4 py-6 text-center text-sm text-fg-tertiary">{t('No building matches.')}</p>}
        {groups.map(({ kind: k, list }) => {
          const expanded = Boolean(q) || Boolean(open[k.id])
          return (
            <div key={k.id} className="border-t border-line first:border-t-0">
              <button
                type="button"
                onClick={() => setOpen((o) => ({ ...o, [k.id]: !o[k.id] }))}
                aria-expanded={expanded}
                className="flex h-9 w-full items-center gap-2 px-4 text-left text-sm font-semibold text-fg hover:bg-subtle"
              >
                {expanded ? <ChevronDown size={15} aria-hidden="true" className="text-fg-tertiary" /> : <ChevronRight size={15} aria-hidden="true" className="text-fg-tertiary" />}
                <span className="size-2 rounded-full" style={{ background: k.color }} aria-hidden="true" />
                <span className="flex-1">{t(k.label)}</span>
                <span className="rounded-full bg-subtle px-1.5 text-xs font-medium text-fg-tertiary tabular">{list.length}</span>
              </button>
              {expanded && (
                <ul className="pb-1">
                  {list.map((f) => {
                    const gender = genderOf(f)
                    const isMine = mine?.feature?.id === f.id
                    return (
                      <li key={f.id}>
                        <button
                          type="button"
                          onClick={() => onPick(f.id)}
                          disabled={!layers[f.kind]}
                          aria-current={f.id === selected ? 'true' : undefined}
                          className={cx(
                            'flex h-9 w-full items-center gap-2.5 pr-4 pl-6 text-left text-sm disabled:opacity-45',
                            f.id === selected ? 'bg-primary-subtle font-medium text-fg-brand' : 'text-fg hover:bg-subtle',
                          )}
                        >
                          {f.kind === 'dorm' && (
                            <span className={cx('flex size-6 shrink-0 items-center justify-center rounded-full text-xs font-bold', f.block ? 'bg-[#f28c38] text-white' : 'bg-subtle text-fg-tertiary')}>
                              {f.block ?? '–'}
                            </span>
                          )}
                          <span className="min-w-0 flex-1 truncate">{featureName(f)}</span>
                          {isMine && <span className="shrink-0 rounded-full bg-primary px-2 py-0.5 text-xs font-medium text-fg-on-brand">{t('Yours')}</span>}
                          {gender && (
                            <span className={cx('shrink-0 rounded-full px-2 py-0.5 text-xs font-medium', gender === 'Female' ? 'bg-[#fde7f1] text-[#b4236b]' : 'bg-[#e3effd] text-[#1d5fb8]')}>
                              {gender === 'Female' ? t('Female') : t('Male')}
                            </span>
                          )}
                          {f.kind !== 'dorm' && f.floors > 0 && <span className="shrink-0 text-xs text-fg-tertiary">{t('{n} fl.', { n: f.floors })}</span>}
                        </button>
                      </li>
                    )
                  })}
                </ul>
              )}
            </div>
          )
        })}
      </div>
    </section>
  )
}
