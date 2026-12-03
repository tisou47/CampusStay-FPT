/*
 * The campus as a flat site plan (SVG), shown when the browser cannot draw WebGL. Same data, same selection.
 */
import { t } from '@/i18n'
import { EXTENT, boundary, featureName, features, kindOf } from './mapData'
import { polygons } from './geometry'

const PAD = 12
const H = EXTENT[1]
const P = ([x, y]) => [x + PAD, H - y + PAD]
const points = (list) => list.map((p) => P(p).join(',')).join(' ')

export default function SvgPlan({ selected, onSelect, layers, mine }) {
  const shown = features.filter((f) => layers[f.kind])
  const order = ['green', 'sport', 'parking', 'utility', 'service', 'academic', 'dorm']
  shown.sort((a, b) => order.indexOf(a.kind) - order.indexOf(b.kind))
  return (
    <svg
      viewBox={`0 0 ${EXTENT[0] + PAD * 2} ${H + PAD * 2}`}
      className="size-full bg-[#e6e0d2]"
      role="group"
      aria-label={t('Campus site plan')}
      onClick={() => onSelect(null)}
    >
      <polygon points={points(boundary)} fill="#cfe0b9" stroke="#8f969e" strokeWidth="2" />
      {shown.map((f) => {
        const { color } = kindOf(f.kind)
        const active = f.id === selected
        const isMine = mine?.feature?.id === f.id
        const common = {
          fill: color,
          fillOpacity: active || isMine ? 0.95 : 0.55,
          stroke: active ? '#111827' : isMine ? '#f27024' : color,
          strokeWidth: active || isMine ? 2.5 : 1,
          role: 'button',
          tabIndex: 0,
          'aria-label': featureName(f),
          'aria-pressed': active,
          className: 'cursor-pointer outline-none focus-visible:stroke-black',
          onClick: (e) => {
            e.stopPropagation()
            onSelect(f.id)
          },
          onKeyDown: (e) => {
            if (e.key === 'Enter' || e.key === ' ') {
              e.preventDefault()
              onSelect(f.id)
            }
          },
        }
        const [cx, cy] = P(f.at)
        return (
          <g key={f.id}>
            {f.shape === 'round' ? (
              <circle cx={cx} cy={cy} r={f.size[0] / 2} {...common} />
            ) : (
              polygons(f).map((poly, i) => <polygon key={i} points={points(poly)} {...common} />)
            )}
            {layers.labels && f.block && (
              <text x={cx} y={cy} textAnchor="middle" dominantBaseline="central" fontSize="9" fontWeight="700" fill="#fff" pointerEvents="none">
                {f.block}
              </text>
            )}
          </g>
        )
      })}
    </svg>
  )
}
