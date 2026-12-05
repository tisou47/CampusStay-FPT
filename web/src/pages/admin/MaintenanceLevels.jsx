import { useEffect, useMemo, useState } from 'react'
import { ArrowDown, ArrowUp, Check, Eye, Plus, Trash2 } from 'lucide-react'
import { Link } from 'react-router'
import { api } from '@/api/endpoints'
import { useMutation, useQuery } from '@/api/hooks'
import { useToast } from '@/app/toast'
import { useUnsavedChanges } from '@/app/unsaved'
import { PageHeader } from '@/components/layout/BackOfficeLayout'
import { Button, IconButton } from '@/components/ui/Button'
import { Switch } from '@/components/ui/Choice'
import { Alert, Card } from '@/components/ui/Display'
import { Input, Select, Textarea } from '@/components/ui/Field'
import { QueryState } from '@/components/ui/States'
import { Table, TBody, THead, Td, Th, Tr } from '@/components/ui/Table'
import { Tabs } from '@/components/ui/Tabs'
import { StatusTag } from '@/components/ui/Tag'
import { formatNumber } from '@/lib/format'
import { rememberLevels } from '@/lib/maintenanceLevels'
import { t, tr, useI18n } from '@/i18n'

// SCR-CFG-28 Maintenance levels (user decision 02/12/2026): what was fixed in code is now the Admin's.
// GET /admin/maintenance-levels → { priorities: [{ code, name, nameVi, tone, urgent, active, requests, removable }],
//   severities: [{ code, name, nameVi, priority (code), active, items, removable }],
//   rules: { studentNormal, studentUrgent, furniture: [{ furnitureTypeId|null, condition, priority }] },
//   furnitureTypes: [{ id, code, name, nameVi, active }], conditions: [{ code, name, nameVi }], tones: [string] }
// PUT /admin/maintenance-levels/priorities { items: [{ code (empty: new), name, nameVi, tone, urgent, active }] } → 204
// PUT /admin/maintenance-levels/severities { items: [{ code (empty: new), name, nameVi, priority, active }] } → 204
// PUT /admin/maintenance-levels/rules { studentNormal, studentUrgent, furniture } → 204
// Each list is saved whole, in the order shown (the first is the most pressing or the most serious).

const TONE_VARIANT = { Danger: 'overdue', Warning: 'pending', Info: 'assigned', Success: 'done', Neutral: 'neutral' }
const TONE_LABELS = { Danger: 'Red', Warning: 'Amber', Info: 'Blue', Success: 'Green', Neutral: 'Grey' }
const INVALIDATES = ['admin-maintenance-levels', 'maintenance-levels', 'maintenance-level-guide', 'admin-checklists', 'maintenance']

const move = (list, i, by) => {
  const j = i + by
  if (j < 0 || j >= list.length) return list
  const copy = [...list]
  ;[copy[i], copy[j]] = [copy[j], copy[i]]
  return copy
}

let nextKey = 0
const newKey = () => `new-${++nextKey}`

/** The editor of one list: rows kept locally until saved, with the save state and the unsaved-changes guard. */
function useRows(source, toRow) {
  const initial = useMemo(() => (source ?? []).map(toRow), [source])
  const [rows, setRows] = useState(initial)
  useEffect(() => setRows(initial), [initial])
  const dirty = JSON.stringify(rows) !== JSON.stringify(initial)
  useUnsavedChanges(dirty)
  const setRow = (key, field, value) => setRows((list) => list.map((r) => (r.key === key ? { ...r, [field]: value } : r)))
  return { rows, setRows, setRow, dirty, reset: () => setRows(initial) }
}

function OrderButtons({ index, count, onMove }) {
  return (
    <div className="flex gap-1">
      <IconButton size="sm" icon={ArrowUp} aria-label={t('Move up')} disabled={index === 0} onClick={() => onMove(-1)} />
      <IconButton size="sm" icon={ArrowDown} aria-label={t('Move down')} disabled={index === count - 1} onClick={() => onMove(1)} />
    </div>
  )
}

function SaveBar({ dirty, pending, disabled, onSave, onReset, error }) {
  return (
    <div className="flex flex-col gap-3">
      {error && (
        <Alert type="error" title="Could not save">
          {error.fields?.items ?? error.fields?.furniture ?? error.fields?.studentNormal ?? error.fields?.studentUrgent ?? error.summary}
        </Alert>
      )}
      <div className="flex justify-end gap-2">
        <Button onClick={onReset} disabled={!dirty || pending}>
          Undo changes
        </Button>
        <Button variant="primary" icon={Check} onClick={onSave} disabled={!dirty || pending || disabled}>
          Save
        </Button>
      </div>
    </div>
  )
}

/** When to use each level, in words Staff and Managers read on Maintenance › Maintenance levels. */
function Criteria({ rows, setRow }) {
  return (
    <section className="flex flex-col gap-3 border-t border-line pt-4">
      <div className="flex flex-col gap-1">
        <h2 className="text-base font-semibold text-fg">{t('When to use each level')}</h2>
        <p className="text-sm text-fg-secondary">{t('Describe clearly which problems belong to each level, with examples. Staff and Managers read it when they inspect and repair.')}</p>
      </div>
      {rows.map((r) => (
        <label key={r.key} className="flex flex-col gap-1.5 text-sm font-medium text-fg">
          {r.nameVi || r.name || t('New level')}
          <Textarea rows={2} maxLength={500} value={r.description ?? ''} onChange={(e) => setRow(r.key, 'description', e.target.value)} placeholder="e.g. Power cut, short circuit, burst or leaking water pipe…" />
        </label>
      ))}
    </section>
  )
}

// ---------------------------------------------------------------- priority levels

function PriorityLevels({ data }) {
  const { notify } = useToast()
  const tones = data.tones ?? Object.keys(TONE_VARIANT)
  const { rows, setRows, setRow, dirty, reset } = useRows(data.priorities, (p) => ({ ...p, key: p.code }))
  const save = useMutation(
    () =>
      api.admin.maintenanceLevels.setPriorities({
        items: rows.map((r) => ({ code: r.code, name: r.name.trim(), nameVi: r.nameVi.trim(), tone: r.tone, urgent: r.urgent, active: r.active, description: (r.description ?? '').trim() })),
      }),
    { invalidates: INVALIDATES, onSuccess: () => notify({ title: 'Priority levels saved', message: 'Changes are written to the audit log.' }), onError: () => {} },
  )
  const filled = rows.length > 0 && rows.every((r) => r.name.trim() && r.nameVi.trim()) && rows.some((r) => r.active)
  const add = () => setRows((list) => [...list, { key: newKey(), code: null, name: '', nameVi: '', tone: 'Neutral', urgent: false, active: true, requests: 0, removable: true, description: '' }])
  return (
    <Card className="flex flex-col gap-4">
      <p className="text-sm text-fg-secondary">
        {t('The priority of a Maintenance Request, the most pressing first. Every request gets it from the rules (Staff and Managers cannot change it); an urgent level uses the Block’s urgent SLA timer for requests opened by inspections and furniture findings, and counts as urgent on the dashboards.')}
      </p>
      <Table>
        <THead>
          <tr>
            <Th className="w-16">Order</Th>
            <Th>Name (Vietnamese)</Th>
            <Th>Name (English)</Th>
            <Th className="w-36">Colour</Th>
            <Th className="w-20">Urgent</Th>
            <Th className="w-20">In use</Th>
            <Th className="w-20" align="right">
              Requests
            </Th>
            <Th className="w-12">
              <span className="sr-only">{t('Actions')}</span>
            </Th>
          </tr>
        </THead>
        <TBody>
          {rows.map((r, i) => (
            <Tr key={r.key}>
              <Td>
                <OrderButtons index={i} count={rows.length} onMove={(by) => setRows((list) => move(list, i, by))} />
              </Td>
              <Td>
                <Input aria-label={t('Name (Vietnamese)')} value={r.nameVi} maxLength={40} onChange={(e) => setRow(r.key, 'nameVi', e.target.value)} placeholder="e.g. Emergency" />
              </Td>
              <Td>
                <Input aria-label={t('Name (English)')} value={r.name} maxLength={40} onChange={(e) => setRow(r.key, 'name', e.target.value)} placeholder="e.g. Emergency (English)" />
              </Td>
              <Td>
                <div className="flex flex-col items-start gap-1.5">
                  <Select wrapperClassName="w-full" aria-label={t('Colour')} value={r.tone} onChange={(e) => setRow(r.key, 'tone', e.target.value)} options={tones.map((tone) => ({ value: tone, label: TONE_LABELS[tone] ?? tone }))} />
                  <StatusTag tone={TONE_VARIANT[r.tone]}>{r.nameVi || r.name || '—'}</StatusTag>
                </div>
              </Td>
              <Td>
                <Switch aria-label={t('Urgent')} checked={r.urgent} onChange={(v) => setRow(r.key, 'urgent', v)} />
              </Td>
              <Td>
                <Switch aria-label={t('In use')} checked={r.active} onChange={(v) => setRow(r.key, 'active', v)} />
              </Td>
              <Td align="right" className="tabular">
                {formatNumber(r.requests ?? 0)}
              </Td>
              <Td>
                <IconButton
                  icon={Trash2}
                  aria-label={t('Remove level')}
                  title={r.removable ? undefined : t('In use: turn it off instead')}
                  disabled={!r.removable || rows.length === 1}
                  onClick={() => setRows((list) => list.filter((x) => x.key !== r.key))}
                />
              </Td>
            </Tr>
          ))}
        </TBody>
      </Table>
      <Button icon={Plus} onClick={add} className="self-start" disabled={rows.length >= 10}>
        Add a level
      </Button>
      <Criteria rows={rows} setRow={setRow} />
      <SaveBar dirty={dirty} pending={save.pending} disabled={!filled} onSave={() => save.run()} onReset={reset} error={save.error} />
    </Card>
  )
}

// ---------------------------------------------------------------- severity levels

function SeverityLevels({ data, priorityOptions }) {
  const { notify } = useToast()
  const { rows, setRows, setRow, dirty, reset } = useRows(data.severities, (s) => ({ ...s, key: s.code }))
  const save = useMutation(
    () =>
      api.admin.maintenanceLevels.setSeverities({
        items: rows.map((r) => ({ code: r.code, name: r.name.trim(), nameVi: r.nameVi.trim(), priority: r.priority, active: r.active, description: (r.description ?? '').trim() })),
      }),
    { invalidates: INVALIDATES, onSuccess: (res) => notify({ title: 'Severity levels saved', message: t('{n} open requests from failed checklist items were updated.', { n: res?.openRequestsUpdated ?? 0 }) }), onError: () => {} },
  )
  const filled = rows.length > 0 && rows.every((r) => r.name.trim() && r.nameVi.trim() && r.priority) && rows.some((r) => r.active)
  const add = () => setRows((list) => [...list, { key: newKey(), code: null, name: '', nameVi: '', priority: priorityOptions[0]?.value ?? '', active: true, items: 0, removable: true, description: '' }])
  return (
    <Card className="flex flex-col gap-4">
      <p className="text-sm text-fg-secondary">
        {t('The “Severity if failed” of each inspection checklist item, the most serious first. A failed item opens a Maintenance Request with the priority chosen here. Published checklist versions keep the level they were saved with; a level turned off cannot be chosen for new items.')}
      </p>
      <Table>
        <THead>
          <tr>
            <Th className="w-16">Order</Th>
            <Th>Name (Vietnamese)</Th>
            <Th>Name (English)</Th>
            <Th className="w-44">Request priority</Th>
            <Th className="w-20">In use</Th>
            <Th className="w-28" align="right">
              Checklist items
            </Th>
            <Th className="w-12">
              <span className="sr-only">{t('Actions')}</span>
            </Th>
          </tr>
        </THead>
        <TBody>
          {rows.map((r, i) => (
            <Tr key={r.key}>
              <Td>
                <OrderButtons index={i} count={rows.length} onMove={(by) => setRows((list) => move(list, i, by))} />
              </Td>
              <Td>
                <Input aria-label={t('Name (Vietnamese)')} value={r.nameVi} maxLength={40} onChange={(e) => setRow(r.key, 'nameVi', e.target.value)} placeholder="e.g. Moderate" />
              </Td>
              <Td>
                <Input aria-label={t('Name (English)')} value={r.name} maxLength={40} onChange={(e) => setRow(r.key, 'name', e.target.value)} placeholder="e.g. Moderate (English)" />
              </Td>
              <Td>
                <Select aria-label={t('Request priority')} value={r.priority} onChange={(e) => setRow(r.key, 'priority', e.target.value)} options={priorityOptions} />
              </Td>
              <Td>
                <Switch aria-label={t('In use')} checked={r.active} onChange={(v) => setRow(r.key, 'active', v)} />
              </Td>
              <Td align="right" className="tabular">
                {formatNumber(r.items ?? 0)}
              </Td>
              <Td>
                <IconButton
                  icon={Trash2}
                  aria-label={t('Remove level')}
                  title={r.removable ? undefined : t('In use: turn it off instead')}
                  disabled={!r.removable || rows.length === 1}
                  onClick={() => setRows((list) => list.filter((x) => x.key !== r.key))}
                />
              </Td>
            </Tr>
          ))}
        </TBody>
      </Table>
      <Button icon={Plus} onClick={add} className="self-start" disabled={rows.length >= 10}>
        Add a level
      </Button>
      <Criteria rows={rows} setRow={setRow} />
      <SaveBar dirty={dirty} pending={save.pending} disabled={!filled} onSave={() => save.run()} onReset={reset} error={save.error} />
    </Card>
  )
}

// ---------------------------------------------------------------- rules

const ANY = 'any'
const ruleKey = (typeId, condition) => `${typeId ?? ANY}:${condition}`

function PriorityRules({ data, priorityOptions }) {
  const { notify } = useToast()
  const { lang } = useI18n()
  const toState = (rules) => {
    const cells = {}
    for (const r of rules?.furniture ?? []) cells[ruleKey(r.furnitureTypeId, r.condition)] = r.priority
    const categories = {}
    for (const c of rules?.categories ?? []) categories[c.category] = { normal: c.normal ?? '', urgent: c.urgent ?? '' }
    return { studentNormal: rules?.studentNormal ?? '', studentUrgent: rules?.studentUrgent ?? '', cells, categories }
  }
  const initial = useMemo(() => toState(data.rules), [data.rules])
  const [state, setState] = useState(initial)
  useEffect(() => setState(initial), [initial])
  const dirty = JSON.stringify(state) !== JSON.stringify(initial)
  useUnsavedChanges(dirty)
  const setCell = (key, value) => setState((s) => ({ ...s, cells: { ...s.cells, [key]: value } }))
  const furniture = Object.entries(state.cells)
    .filter(([, priority]) => priority)
    .map(([key, priority]) => {
      const [type, condition] = key.split(':')
      return { furnitureTypeId: type === ANY ? null : type, condition, priority }
    })
  const save = useMutation(() => api.admin.maintenanceLevels.setRules({
        studentNormal: state.studentNormal,
        studentUrgent: state.studentUrgent,
        furniture,
        categories: Object.entries(state.categories).map(([category, c]) => ({ category, normal: c.normal || null, urgent: c.urgent || null })),
      }), {
    invalidates: INVALIDATES,
    onSuccess: (res) => notify({ title: 'Priority rules saved', message: t('New requests get their priority from them; {n} open requests were updated.', { n: res?.openRequestsUpdated ?? 0 }) }),
    onError: () => {},
  })
  const conditions = data.conditions ?? []
  const filled = state.studentNormal && state.studentUrgent && conditions.every((c) => state.cells[ruleKey(null, c.code)])
  const sameAsAny = [{ value: '', label: t('Same as any type') }, ...priorityOptions]
  const sameAsAnyCategory = [{ value: '', label: t('Same as any category') }, ...priorityOptions]
  const setCategory = (code, field, value) =>
    setState((s) => ({ ...s, categories: { ...s.categories, [code]: { normal: '', urgent: '', ...s.categories[code], [field]: value } } }))
  const name = (x) => (lang === 'vi' ? x.nameVi : x.name)
  return (
    <Card className="flex flex-col gap-6">
      <section className="flex flex-col gap-3">
        <h2 className="text-base font-semibold text-fg">{t('Requests students send')}</h2>
        <p className="text-sm text-fg-secondary">{t('The priority of a student’s request, by its repair category and the urgency the student chose. A category’s row wins over “Any category”. Staff and Managers cannot change it on the request.')}</p>
        <Table>
          <THead>
            <tr>
              <Th>Repair category</Th>
              <Th className="w-52">Normal request</Th>
              <Th className="w-52">Urgent request</Th>
            </tr>
          </THead>
          <TBody>
            <Tr>
              <Td className="font-medium">{t('Any category')}</Td>
              <Td>
                <Select aria-label={`${t('Any category')} · ${t('Normal request')}`} value={state.studentNormal} onChange={(e) => setState((s) => ({ ...s, studentNormal: e.target.value }))} options={priorityOptions} />
              </Td>
              <Td>
                <Select aria-label={`${t('Any category')} · ${t('Urgent request')}`} value={state.studentUrgent} onChange={(e) => setState((s) => ({ ...s, studentUrgent: e.target.value }))} options={priorityOptions} />
              </Td>
            </Tr>
            {(data.categories ?? []).map((c) => (
              <Tr key={c.code}>
                <Td>{tr(c.label)}</Td>
                {['normal', 'urgent'].map((field) => (
                  <Td key={field}>
                    <Select
                      aria-label={`${tr(c.label)} · ${t(field === 'normal' ? 'Normal request' : 'Urgent request')}`}
                      value={state.categories[c.code]?.[field] ?? ''}
                      onChange={(e) => setCategory(c.code, field, e.target.value)}
                      options={sameAsAnyCategory}
                    />
                  </Td>
                ))}
              </Tr>
            ))}
          </TBody>
        </Table>
      </section>
      <section className="flex flex-col gap-3">
        <h2 className="text-base font-semibold text-fg">{t('Furniture found worn, damaged or missing')}</h2>
        <p className="text-sm text-fg-secondary">
          {t('Room inspections, check-in inventories, check-outs and Room visits open a request for each item found in these conditions. The row of the item’s own type wins over “Any type”.')}
        </p>
        <Table>
          <THead>
            <tr>
              <Th>Furniture type</Th>
              {conditions.map((c) => (
                <Th key={c.code} className="w-52">
                  {name(c)}
                </Th>
              ))}
            </tr>
          </THead>
          <TBody>
            <Tr>
              <Td className="font-medium">{t('Any type')}</Td>
              {conditions.map((c) => (
                <Td key={c.code}>
                  <Select aria-label={`${t('Any type')} · ${name(c)}`} value={state.cells[ruleKey(null, c.code)] ?? ''} onChange={(e) => setCell(ruleKey(null, c.code), e.target.value)} options={priorityOptions} />
                </Td>
              ))}
            </Tr>
            {(data.furnitureTypes ?? []).map((type) => (
              <Tr key={type.id}>
                <Td>
                  <div className="flex flex-col gap-0.5">
                    <span className="text-fg">{name(type)}</span>
                    <span className="text-sm text-fg-tertiary">
                      {type.code}
                      {type.active ? '' : ` · ${t('Inactive')}`}
                    </span>
                  </div>
                </Td>
                {conditions.map((c) => (
                  <Td key={c.code}>
                    <Select aria-label={`${name(type)} · ${name(c)}`} value={state.cells[ruleKey(type.id, c.code)] ?? ''} onChange={(e) => setCell(ruleKey(type.id, c.code), e.target.value)} options={sameAsAny} />
                  </Td>
                ))}
              </Tr>
            ))}
          </TBody>
        </Table>
      </section>
      <SaveBar dirty={dirty} pending={save.pending} disabled={!filled} onSave={() => save.run()} onReset={() => setState(initial)} error={save.error} />
    </Card>
  )
}

// ---------------------------------------------------------------- condition signs

/** What Worn, Damaged and Missing look like, for any furniture type and for each type (blank: as for any type). */
function ConditionSigns({ data }) {
  const { notify } = useToast()
  const { lang } = useI18n()
  const name = (x) => (lang === 'vi' ? x.nameVi : x.name)
  const initial = useMemo(() => {
    const cells = {}
    for (const s of data.signs ?? []) cells[ruleKey(s.furnitureTypeId, s.condition)] = s.description
    return cells
  }, [data.signs])
  const [cells, setCells] = useState(initial)
  useEffect(() => setCells(initial), [initial])
  const dirty = JSON.stringify(cells) !== JSON.stringify(initial)
  useUnsavedChanges(dirty)
  const save = useMutation(
    () =>
      api.admin.maintenanceLevels.setSigns({
        items: Object.entries(cells)
          .filter(([, d]) => d?.trim())
          .map(([key, description]) => {
            const [type, condition] = key.split(':')
            return { furnitureTypeId: type === ANY ? null : type, condition, description: description.trim() }
          }),
      }),
    { invalidates: INVALIDATES, onSuccess: () => notify({ title: 'Condition signs saved', message: 'Staff and Managers see them on Maintenance levels.' }), onError: () => {} },
  )
  const conditions = data.conditions ?? []
  const rows = [{ id: null, label: t('Any type'), code: null }, ...(data.furnitureTypes ?? []).filter((x) => x.active).map((x) => ({ id: x.id, label: name(x), code: x.code }))]
  return (
    <Card className="flex flex-col gap-4">
      <p className="text-sm text-fg-secondary">
        {t('Describe what each condition looks like, so whoever inspects a Room or takes an inventory chooses the same one. A blank box uses the description for any type.')}
      </p>
      <Table>
        <THead>
          <tr>
            <Th className="w-40">Furniture type</Th>
            {conditions.map((c) => (
              <Th key={c.code}>
                {name(c)}
                {c.remainingPercent != null && <span className="font-normal text-fg-tertiary"> · {t('{n}% left', { n: c.remainingPercent })}</span>}
              </Th>
            ))}
          </tr>
        </THead>
        <TBody>
          {rows.map((row) => (
            <Tr key={row.id ?? ANY}>
              <Td className="align-top">
                <div className="flex flex-col gap-0.5">
                  <span className="font-medium text-fg">{row.label}</span>
                  {row.code && <span className="text-sm text-fg-tertiary">{row.code}</span>}
                </div>
              </Td>
              {conditions.map((c) => {
                const key = ruleKey(row.id, c.code)
                return (
                  <Td key={c.code}>
                    <Textarea
                      rows={3}
                      maxLength={300}
                      aria-label={`${row.label} · ${name(c)}`}
                      value={cells[key] ?? ''}
                      onChange={(e) => setCells((s) => ({ ...s, [key]: e.target.value }))}
                      placeholder={row.id ? t('As for any type') : undefined}
                    />
                  </Td>
                )
              })}
            </Tr>
          ))}
        </TBody>
      </Table>
      <SaveBar dirty={dirty} pending={save.pending} onSave={() => save.run()} onReset={() => setCells(initial)} error={save.error} />
    </Card>
  )
}

// ---------------------------------------------------------------- page

const TABS = [
  { key: 'priorities', label: 'Priority levels' },
  { key: 'severities', label: 'Severity if failed' },
  { key: 'rules', label: 'Priority rules' },
  { key: 'signs', label: 'Condition signs' },
]

export default function MaintenanceLevels() {
  const { lang } = useI18n()
  const query = useQuery(['admin-maintenance-levels'], ({ signal }) => api.admin.maintenanceLevels.get(undefined, { signal }))
  const [tab, setTab] = useState('priorities')
  const data = query.data
  if (data) rememberLevels({ priorities: data.priorities, severities: data.severities })
  const priorityOptions = (data?.priorities ?? [])
    .filter((p) => p.active)
    .map((p) => ({ value: p.code, label: lang === 'vi' ? p.nameVi : p.name }))
  return (
    <>
      <PageHeader
        title="Maintenance levels"
        description="Priority levels of Maintenance Requests, the severity of failed checklist items and the rules that give a new request its priority."
        actions={
          <Link to="/admin/maintenance-guide">
            <Button icon={Eye}>See it as Staff do</Button>
          </Link>
        }
      />
      <Tabs items={TABS} value={tab} onChange={setTab} label={t('Maintenance levels')} panelId="maintenance-levels" />
      <div role="tabpanel" id="maintenance-levels" aria-labelledby={`maintenance-levels-${tab}`} className="flex flex-col gap-4">
        <QueryState query={query}>
          {(loaded) => (
            <>
              {tab === 'priorities' && <PriorityLevels data={loaded} />}
              {tab === 'severities' && <SeverityLevels data={loaded} priorityOptions={priorityOptions} />}
              {tab === 'rules' && <PriorityRules data={loaded} priorityOptions={priorityOptions} />}
              {tab === 'signs' && <ConditionSigns data={loaded} />}
            </>
          )}
        </QueryState>
      </div>
    </>
  )
}
