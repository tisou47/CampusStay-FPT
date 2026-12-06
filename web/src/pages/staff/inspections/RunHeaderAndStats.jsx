import { useEffect, useId, useMemo, useRef, useState } from 'react'
import { CalendarDays, Check, ChevronDown, ChevronLeft, ChevronRight, Download, Printer } from 'lucide-react'
import { PageHeader } from '@/components/layout/BackOfficeLayout'
import { Button, IconButton } from '@/components/ui/Button'
import { Alert } from '@/components/ui/Display'
import { SearchInput } from '@/components/ui/Field'
import { Tag } from '@/components/ui/Tag'
import { cx } from '@/lib/cx'
import { formatDate, formatNumber } from '@/lib/format'
import { t, tr } from '@/i18n'
import { ProgressSegmentBar } from '../checkin-reports/components/ReportUI'

/** A Manager paused the run's schedule (user decision 26/11/2026): it is read only until resumed. */
export function PausedRunNote() {
  return (
    <Alert type="warning" title={t('A Manager paused this inspection')}>
      {t('The run is on hold: nothing can be saved or submitted until a Manager resumes the schedule. What you saved is kept, and you are notified when it resumes.')}
    </Alert>
  )
}

function runStatusMeta(r) {
  if (r.status === 'Paused') return { label: t('Paused'), tone: 'neutral' }
  if (r.status === 'Submitted') return { label: t('Submitted'), tone: 'success' }
  if (r.overdue) return { label: t('Overdue'), tone: 'error' }
  return { label: t('Open'), tone: 'info' }
}

export function RunSwitcher({ runs, value, onChange }) {
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [filter, setFilter] = useState('all')
  const boxRef = useRef(null)
  const searchRef = useRef(null)
  const searchId = useId()

  useEffect(() => {
    if (!open) return undefined
    const timer = requestAnimationFrame(() => searchRef.current?.focus({ preventScroll: true }))
    const onDown = (e) => {
      if (!boxRef.current?.contains(e.target)) setOpen(false)
    }
    const onKey = (e) => {
      if (e.key === 'Escape') setOpen(false)
    }
    document.addEventListener('mousedown', onDown)
    document.addEventListener('keydown', onKey)
    return () => {
      cancelAnimationFrame(timer)
      document.removeEventListener('mousedown', onDown)
      document.removeEventListener('keydown', onKey)
    }
  }, [open])

  const counts = useMemo(() => {
    let openCount = 0
    let mineCount = 0
    let sentCount = 0
    for (const r of runs) {
      if (r.status === 'Submitted') sentCount += 1
      else openCount += 1
      if (r.mine) mineCount += 1
    }
    return { all: runs.length, open: openCount, mine: mineCount, sent: sentCount }
  }, [runs])

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase()
    return runs.filter((r) => {
      if (filter === 'open' && r.status === 'Submitted') return false
      if (filter === 'mine' && !r.mine) return false
      if (filter === 'sent' && r.status !== 'Submitted') return false
      if (!q) return true
      const haystack = [
        r.id,
        r.scheduleName,
        tr(r.scheduleName),
        r.scope,
        tr(r.scope),
        r.assigneeName,
        r.inspectorName,
        r.block,
      ]
        .filter(Boolean)
        .join(' ')
        .toLowerCase()
      return haystack.includes(q)
    })
  }, [runs, filter, query])

  if (runs.length === 0) return null

  const activeIndex = Math.max(0, runs.findIndex((r) => r.id === value))
  const current = runs[activeIndex] ?? runs[0]
  const currentDone = (current.inspected ?? 0) + (current.unreachable ?? 0)
  const currentMeta = runStatusMeta(current)

  const filterButtons = [
    { key: 'all', label: t('All'), count: counts.all },
    { key: 'open', label: t('Open'), count: counts.open },
    { key: 'mine', label: t('Assigned to me'), count: counts.mine },
    { key: 'sent', label: t('Submitted'), count: counts.sent },
  ]

  return (
    <div ref={boxRef} className="relative flex flex-wrap items-center justify-between gap-2">
      <div className="flex min-w-0 flex-1 items-center gap-2">
        <button
          type="button"
          aria-expanded={open}
          onClick={() => setOpen((v) => !v)}
          className={cx(
            'flex min-h-9 min-w-0 flex-1 cursor-pointer items-center justify-between gap-3 rounded-lg border px-3 py-1.5 text-left transition-colors sm:max-w-2xl',
            'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus',
            open
              ? 'border-primary bg-primary-subtle/50 text-fg shadow-xs'
              : 'border-line-strong bg-surface text-fg hover:border-primary/60 hover:bg-subtle/60',
            current.status === 'Paused' && 'opacity-75',
          )}
        >
          <span className="flex min-w-0 flex-1 items-center gap-2.5">
            <span className="shrink-0 rounded bg-primary-subtle px-2 py-0.5 font-mono text-xs font-semibold text-fg-brand">
              {current.id}
            </span>
            <span className="min-w-0 truncate text-sm font-semibold text-fg">
              {tr(current.scheduleName) || t('Inspection')}
            </span>
            <Tag tone={currentMeta.tone}>{currentMeta.label}</Tag>
          </span>
          <span className="flex shrink-0 items-center gap-2">
            <span className="rounded bg-subtle px-2 py-0.5 text-xs font-semibold text-fg tabular">
              {currentDone}/{current.rooms}
            </span>
            {runs.length > 1 && (
              <span className="hidden text-xs font-medium text-fg-brand sm:inline">
                {t('Switch run ({n})', { n: runs.length })}
              </span>
            )}
            <ChevronDown
              size={16}
              aria-hidden="true"
              className={cx('shrink-0 text-fg-secondary transition-transform', open && 'rotate-180')}
            />
          </span>
        </button>

        {runs.length > 1 && (
          <div className="flex shrink-0 items-center gap-1">
            <IconButton
              size="sm"
              icon={ChevronLeft}
              aria-label={t('Previous inspection run')}
              disabled={activeIndex <= 0}
              onClick={() => onChange(runs[activeIndex - 1].id)}
            />
            <span className="px-1 text-xs font-medium text-fg-secondary tabular">
              {activeIndex + 1}/{runs.length}
            </span>
            <IconButton
              size="sm"
              icon={ChevronRight}
              aria-label={t('Next inspection run')}
              disabled={activeIndex >= runs.length - 1}
              onClick={() => onChange(runs[activeIndex + 1].id)}
            />
          </div>
        )}
      </div>

      <div className="hidden shrink-0 items-center gap-2 text-xs text-fg-secondary lg:flex">
        <span className="rounded-full bg-subtle px-2.5 py-1 font-medium text-fg tabular">
          {t('{open} open · {sent} submitted', { open: counts.open, sent: counts.sent })}
        </span>
      </div>

      {open && (
        <div className="absolute top-full left-0 z-30 mt-1.5 flex w-full max-w-2xl flex-col gap-2.5 rounded-xl border border-line-strong bg-surface p-3 shadow-dropdown">
          <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
            <label htmlFor={searchId} className="sr-only">
              {t('Search inspection runs')}
            </label>
            <SearchInput
              id={searchId}
              ref={searchRef}
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder={t('Search by run code, name or assignee…')}
              wrapperClassName="flex-1"
            />
          </div>

          <div className="flex flex-wrap items-center gap-1.5 border-b border-line pb-2">
            {filterButtons.map((fb) => {
              const active = filter === fb.key
              return (
                <button
                  key={fb.key}
                  type="button"
                  aria-pressed={active}
                  onClick={() => setFilter(fb.key)}
                  className={cx(
                    'inline-flex min-h-7 cursor-pointer items-center gap-1.5 rounded-full border px-2.5 py-0.5 text-xs font-medium transition-colors',
                    'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus',
                    active
                      ? 'border-primary bg-primary-subtle text-fg-brand'
                      : 'border-line bg-surface text-fg-secondary hover:bg-subtle hover:text-fg',
                  )}
                >
                  <span>{fb.label}</span>
                  <span className={cx('tabular', active ? 'font-semibold text-fg-brand' : 'text-fg-tertiary')}>
                    {fb.count}
                  </span>
                </button>
              )
            })}
          </div>

          {filtered.length === 0 ? (
            <div className="flex flex-col items-center justify-center gap-2 py-6 text-center">
              <p className="text-sm text-fg-secondary">{t('No inspection runs match your search.')}</p>
              {(query || filter !== 'all') && (
                <Button
                  size="sm"
                  onClick={() => {
                    setQuery('')
                    setFilter('all')
                  }}
                >
                  {t('Clear filters')}
                </Button>
              )}
            </div>
          ) : (
            <ul role="list" className="flex max-h-80 flex-col gap-1 overflow-y-auto pr-0.5">
              {filtered.map((r) => {
                const selected = r.id === value
                const done = (r.inspected ?? 0) + (r.unreachable ?? 0)
                const meta = runStatusMeta(r)
                const person = r.assigneeName ?? r.inspectorName
                return (
                  <li key={r.id}>
                    <button
                      type="button"
                      onClick={() => {
                        onChange(r.id)
                        setOpen(false)
                      }}
                      className={cx(
                        'flex w-full cursor-pointer items-start justify-between gap-3 rounded-lg border px-3 py-2 text-left transition-colors',
                        'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus',
                        selected
                          ? 'border-primary bg-primary-subtle/60 text-fg'
                          : 'border-transparent bg-surface text-fg hover:border-line hover:bg-subtle/70',
                        r.status === 'Paused' && 'opacity-70 grayscale',
                      )}
                    >
                      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                        <span className="flex flex-wrap items-center gap-2">
                          <span className="font-mono text-xs font-semibold text-fg-brand">{r.id}</span>
                          <span className="text-sm font-medium text-fg">
                            {tr(r.scheduleName) || t('Inspection')}
                          </span>
                          <Tag tone={meta.tone}>{meta.label}</Tag>
                        </span>
                        <span className="flex flex-wrap items-center gap-x-2 gap-y-0.5 text-xs text-fg-secondary">
                          {r.scope && <span>{tr(r.scope)}</span>}
                          {person && <span>· {person}</span>}
                          {r.dueAt && (
                            <span className={cx('tabular', r.overdue && 'font-medium text-error-fg')}>
                              · {t('Due {date}', { date: formatDate(r.dueAt) })}
                            </span>
                          )}
                          {(r.failed ?? 0) > 0 && (
                            <span className="font-medium text-error-fg tabular">
                              · {t('{n} failed', { n: r.failed })}
                            </span>
                          )}
                        </span>
                      </span>

                      <span className="flex shrink-0 items-center gap-2 pt-0.5">
                        <span className="rounded bg-subtle px-2 py-0.5 text-xs font-semibold text-fg tabular">
                          {done}/{r.rooms}
                        </span>
                        {selected && <Check size={16} aria-hidden="true" className="shrink-0 text-fg-brand" />}
                      </span>
                    </button>
                  </li>
                )
              })}
            </ul>
          )}
        </div>
      )}
    </div>
  )
}

function PrintMenu({ printing, printingBatch, onPrintForms, onPrintBatch }) {
  const [open, setOpen] = useState(false)
  const boxRef = useRef(null)

  useEffect(() => {
    if (!open) return undefined
    const onDown = (e) => {
      if (!boxRef.current?.contains(e.target)) setOpen(false)
    }
    const onKey = (e) => {
      if (e.key === 'Escape') setOpen(false)
    }
    document.addEventListener('mousedown', onDown)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('mousedown', onDown)
      document.removeEventListener('keydown', onKey)
    }
  }, [open])

  const busy = printing || printingBatch !== null

  return (
    <div ref={boxRef} className="relative">
      <Button
        size="sm"
        icon={Printer}
        iconAfter={ChevronDown}
        disabled={busy}
        aria-expanded={open}
        onClick={() => setOpen((v) => !v)}
      >
        {t('Print forms')}
      </Button>
      {open && (
        <div className="absolute right-0 z-30 mt-1.5 flex w-68 flex-col rounded-lg border border-line bg-surface p-1 shadow-dropdown">
          <button
            type="button"
            onClick={() => {
              setOpen(false)
              onPrintForms()
            }}
            className="flex items-center gap-2 rounded-md px-3 py-2 text-left text-xs font-medium text-fg transition-colors hover:bg-subtle focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
          >
            <Printer size={14} strokeWidth={1.5} className="shrink-0 text-fg-secondary" aria-hidden="true" />
            <span>{t('Print Report 1 forms')}</span>
          </button>
          <button
            type="button"
            onClick={() => {
              setOpen(false)
              onPrintBatch('todo')
            }}
            className="flex items-center gap-2 rounded-md px-3 py-2 text-left text-xs font-medium text-fg transition-colors hover:bg-subtle focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
          >
            <Printer size={14} strokeWidth={1.5} className="shrink-0 text-fg-secondary" aria-hidden="true" />
            <span>{t('Print all unfinished forms')}</span>
          </button>
          <button
            type="button"
            onClick={() => {
              setOpen(false)
              onPrintBatch('done')
            }}
            className="flex items-center gap-2 rounded-md px-3 py-2 text-left text-xs font-medium text-fg transition-colors hover:bg-subtle focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
          >
            <Printer size={14} strokeWidth={1.5} className="shrink-0 text-fg-secondary" aria-hidden="true" />
            <span>{t('Print all completed forms')}</span>
          </button>
        </div>
      )}
    </div>
  )
}

export function RunHeaderAndStats({
  run,
  switcher,
  sent,
  mine,
  exporting,
  printing,
  printingBatch,
  submitPending,
  onOpenCalendar,
  onExport,
  onPrintForms,
  onPrintBatch,
  onOpenReview,
}) {
  const doneCount = (run.inspected ?? 0) + (run.unreachable ?? 0)
  const totalCount = run.rooms ?? 0
  const todoCount = Math.max(0, totalCount - doneCount)
  const assignee = run.assigneeName ?? run.inspectorName

  return (
    <>
      <PageHeader
        compact
        title="Inspections"
        tip={[run.id, formatDate(run.date), tr(run.scheduleName), tr(run.scope), run.block && t('Block {code}', { code: run.block })].filter(Boolean).join(' · ')}
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <ProgressSegmentBar
              compact
              title="inspected"
              done={doneCount}
              total={totalCount}
              note={run.dueAt ? t('Due {date}', { date: formatDate(run.dueAt) }) : null}
              segments={[
                { key: 'done', label: 'Inspected', value: doneCount, className: 'bg-success' },
                { key: 'failed', label: 'Items failed', value: run.failed ?? 0, className: 'bg-error' },
                { key: 'todo', label: 'To do', value: todoCount, className: 'bg-warning' },
              ]}
            />
            <Button size="sm" icon={CalendarDays} onClick={onOpenCalendar}>
              Calendar
            </Button>
            <Button size="sm" icon={Download} onClick={onExport} disabled={exporting}>
              Export CSV
            </Button>
            <PrintMenu
              printing={printing}
              printingBatch={printingBatch}
              onPrintForms={onPrintForms}
              onPrintBatch={onPrintBatch}
            />
            {!sent && mine && (
              <Button size="sm" variant="primary" onClick={onOpenReview} disabled={submitPending || run.status === 'Paused'}>
                Submit results
              </Button>
            )}
          </div>
        }
      />

      {run.status === 'Paused' && <PausedRunNote />}

      {/* Compact single-row Run Picker + Run Metadata: never overflows vertically regardless of run count */}
      <div className="flex shrink-0 flex-col gap-2.5 rounded-lg border border-line bg-surface p-3">
        {switcher}
        <div className="flex flex-wrap items-center justify-between gap-2 border-t border-line/60 pt-2 text-xs text-fg-secondary">
          <div className="flex flex-wrap items-center gap-x-4 gap-y-1">
            <span>
              {t('Assignee')}:{' '}
              <strong className={assignee ? 'font-semibold text-fg' : 'font-medium text-fg-tertiary'}>
                {assignee || t('Unassigned')}
              </strong>
            </span>
            {run.scope && <span>{tr(run.scope)}</span>}
            {run.block && <span>{t('Block {code}', { code: run.block })}</span>}
          </div>
          <div className="flex flex-wrap items-center gap-x-4 gap-y-1 tabular">
            <span>
              {t('Rooms in this run')}: <strong className="font-semibold text-fg">{formatNumber(run.rooms)}</strong>
            </span>
            <span>
              {t('Inspected')}: <strong className="font-semibold text-fg">{formatNumber(run.inspected)}</strong>
            </span>
            <span className={run.failed > 0 ? 'font-medium text-error-fg' : undefined}>
              {t('Items failed')}: <strong className="font-semibold">{formatNumber(run.failed)}</strong>
            </span>
            {run.dueAt && (
              <span className={run.overdue ? 'font-medium text-error-fg' : undefined}>
                {t('Due {date}', { date: formatDate(run.dueAt) })}
              </span>
            )}
          </div>
        </div>
      </div>
    </>
  )
}
