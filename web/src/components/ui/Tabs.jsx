import { Link } from 'react-router'
import { tx } from '@/i18n'
import { cx } from '@/lib/cx'
import { formatNumber } from '@/lib/format'
import { Tooltip } from './Tooltip'

/**
 * Underline tabs (Requests, Approvals, Inventories, Check-out, Inspections…):
 * 2 px primary underline on the active tab, optional count pill badge, and optional hint tooltip.
 * Items: { key, label, count?, hint?, to? }.
 * `panelId`: the id of the panel the page renders for the selected tab (role="tabpanel", aria-labelledby
 * `${panelId}-${value}`); each tab then names it (aria-controls) and gets the id `${panelId}-${key}`.
 */
export function Tabs({ items, value, onChange, label, className, panelId }) {
  // Tabs that are links go to other pages: they are navigation (the active one is the current page), not a tablist.
  const isNav = items.some((item) => item.to)
  const Box = isNav ? 'nav' : 'div'
  // Arrow keys move between tabs and Home / End jump to the ends; focus follows the selection (WAI-ARIA tabs).
  const onKeyDown = (e) => {
    const keys = items.map((item) => item.key)
    const i = keys.indexOf(value)
    const next = { ArrowRight: i + 1, ArrowLeft: i - 1, Home: 0, End: keys.length - 1 }[e.key]
    if (next == null || !keys.length) return
    e.preventDefault()
    const key = keys[(next + keys.length) % keys.length]
    onChange?.(key)
    e.currentTarget.querySelector(`[data-tab-key="${CSS.escape(String(key))}"]`)?.focus()
  }

  return (
    <Box
      role={isNav ? undefined : 'tablist'}
      aria-label={label}
      onKeyDown={isNav ? undefined : onKeyDown}
      className={cx('flex max-w-full min-w-0 shrink-0 items-center gap-6 overflow-x-auto border-b border-line scrollbar-none', className)}
    >
      {items.map((item) => {
        const active = item.key === value
        const hasCount = item.count !== undefined
        const classes = cx(
          'relative -mb-px flex cursor-pointer items-center gap-2 border-b-2 pt-1 pb-3 text-base font-medium whitespace-nowrap transition-colors focus-visible:-outline-offset-2 focus-visible:outline-2 focus-visible:outline-focus',
          active ? 'border-primary text-fg-brand' : 'border-transparent text-fg-secondary hover:text-fg',
        )
        const content = (
          <>
            <span>{tx(item.label)}</span>
            {hasCount && (
              <span
                className={cx(
                  'rounded-full px-2 py-0.5 text-xs tabular-nums',
                  active ? 'bg-primary-subtle font-semibold text-fg-brand' : 'bg-subtle font-medium text-fg-secondary',
                )}
              >
                {item.count == null ? '—' : formatNumber(item.count)}
              </span>
            )}
          </>
        )
        const node = item.to ? (
          <Link key={item.key} to={item.to} aria-current={active ? 'page' : undefined} className={classes}>
            {content}
          </Link>
        ) : (
          <button
            key={item.key}
            type="button"
            role={isNav ? undefined : 'tab'}
            data-tab-key={item.key}
            id={panelId && !isNav ? `${panelId}-${item.key}` : undefined}
            aria-controls={panelId && !isNav && active ? panelId : undefined}
            tabIndex={isNav || active || !items.some((x) => x.key === value) ? undefined : -1}
            aria-selected={isNav ? undefined : active}
            aria-current={isNav && active ? 'true' : undefined}
            aria-description={item.hint ? tx(item.hint) : undefined}
            onClick={() => onChange?.(item.key)}
            className={classes}
          >
            {content}
          </button>
        )
        return item.hint ? (
          <Tooltip key={item.key} label={tx(item.hint)}>
            {node}
          </Tooltip>
        ) : (
          node
        )
      })}
    </Box>
  )
}


/** Segmented control (pill group) for compact filters. */
export function Segmented({ options, value, onChange, fullWidth = false, className }) {
  return (
    <div
      role="radiogroup"
      className={cx(
        'scrollbar-none max-w-full shrink-0 overflow-x-auto rounded-lg border border-line-strong bg-subtle/50 p-1',
        fullWidth ? 'flex w-full items-center gap-1' : 'inline-flex items-center gap-1 self-start',
        className,
      )}
    >
      {options.map((opt) => {
        const o = typeof opt === 'string' ? { value: opt, label: opt } : opt
        const active = o.value === value
        return (
          <button
            key={o.value}
            type="button"
            role="radio"
            aria-checked={active}
            onClick={() => onChange(o.value)}
            className={cx(
              'h-8 cursor-pointer rounded-md px-3.5 text-sm font-medium whitespace-nowrap transition-colors',
              fullWidth && 'flex-1 text-center',
              active ? 'bg-surface text-fg-brand shadow-xs ring-1 ring-line' : 'text-fg-secondary hover:text-fg',
            )}
          >
            {tx(o.label)}
          </button>
        )
      })}
    </div>
  )
}
