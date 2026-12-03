import { useMemo, useState } from 'react'
import { Link } from 'react-router'
import { ArrowLeft, Siren } from 'lucide-react'
import { api } from '@/api/endpoints'
import { useQuery } from '@/api/hooks'
import { useSession } from '@/app/session'
import { PageHeader } from '@/components/layout/BackOfficeLayout'
import { Button } from '@/components/ui/Button'
import { Alert, Card } from '@/components/ui/Display'
import { Input } from '@/components/ui/Field'
import { QueryState } from '@/components/ui/States'
import { Table, TBody, THead, Td, Th, Tr } from '@/components/ui/Table'
import { Tabs } from '@/components/ui/Tabs'
import { StatusTag, Tag } from '@/components/ui/Tag'
import { t, tr, useI18n } from '@/i18n'

// SCR-MNT-14 Maintenance levels (user decision 02/12/2026): what Admin › Maintenance levels decides, read only, for the
// people who inspect and repair. A request's priority comes from these rules alone; nobody changes it by hand.
// GET /maintenance-requests/level-guide → { priorities: [{ code, name, nameVi, tone, urgent, description }],
//   severities: [{ code, name, nameVi, priority, description }], conditions: [{ code, name, nameVi, remainingPercent, sign }],
//   studentNormal, studentUrgent, categories: [{ code, label, normal, urgent, own }],
//   furniture: [{ id, code, name, nameVi, cells: [{ condition, priority, sign, ownRule, ownSign }] }],
//   checklistItems: [{ checklist, label, category, severity, priority }] }

const TONE_VARIANT = { Danger: 'overdue', Warning: 'pending', Info: 'assigned', Success: 'done', Neutral: 'neutral' }

const TABS = [
  { key: 'priorities', label: 'Priority levels' },
  { key: 'checklist', label: 'Failed checklist items' },
  { key: 'furniture', label: 'Furniture conditions' },
  { key: 'students', label: 'Requests students send' },
]

function useLevelNames(data) {
  const { lang } = useI18n()
  return useMemo(() => {
    const byCode = new Map((data?.priorities ?? []).map((p) => [p.code, p]))
    const severities = new Map((data?.severities ?? []).map((s) => [s.code, s]))
    const name = (x) => (x ? (lang === 'vi' ? x.nameVi : x.name) : '—')
    return { byCode, severities, name }
  }, [data, lang])
}

/** A priority level by its code, in its colour. */
function PriorityTag({ code, names }) {
  const p = names.byCode.get(code)
  if (!p) return <span className="text-fg-tertiary">—</span>
  return <StatusTag tone={TONE_VARIANT[p.tone]}>{names.name(p)}</StatusTag>
}

function Priorities({ data, names }) {
  return (
    <div className="flex flex-col gap-3">
      {data.priorities.map((p, i) => (
        <Card key={p.code} className="flex flex-col gap-2">
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-sm text-fg-tertiary tabular">#{i + 1}</span>
            <PriorityTag code={p.code} names={names} />
            {p.urgent && (
              <Tag tone="error" dot={false}>
                <Siren size={13} aria-hidden="true" />
                {t('Urgent SLA')}
              </Tag>
            )}
          </div>
          <p className="text-base whitespace-pre-line text-fg">
            {(p.description ? p.description.replaceAll('hạn SLA khẩn', 'hạn xử lý khẩn') : null) || t('Admin has not described this level yet.')}
          </p>
        </Card>
      ))}
      <Card className="flex flex-col gap-3">
        <h2 className="text-base font-semibold text-fg">{t('Severity if failed')}</h2>
        <p className="text-sm text-fg-secondary">{t('Each item of the room checklist has a severity. When you mark it Fail, the request it opens takes the priority shown here.')}</p>
        <Table>
          <THead>
            <tr>
              <Th className="w-48">Severity if failed</Th>
              <Th className="w-36">Request priority</Th>
              <Th>When to use it</Th>
            </tr>
          </THead>
          <TBody>
            {data.severities.map((s) => (
              <Tr key={s.code}>
                <Td className="font-medium">{names.name(s)}</Td>
                <Td>
                  <PriorityTag code={s.priority} names={names} />
                </Td>
                <Td className="whitespace-pre-line text-fg-secondary">{s.description || '—'}</Td>
              </Tr>
            ))}
          </TBody>
        </Table>
      </Card>
    </div>
  )
}

function ChecklistItems({ data, names }) {
  const [q, setQ] = useState('')
  const needle = q.trim().toLowerCase()
  const items = data.checklistItems.filter((i) => !needle || `${i.checklist} ${i.label} ${tr(i.category)}`.toLowerCase().includes(needle))
  return (
    <Card className="flex flex-col gap-4">
      <p className="text-sm text-fg-secondary">{t('Every item of the published room checklists, with what a Fail opens. Check the severity before you mark an item Fail.')}</p>
      <Input aria-label={t('Search')} value={q} onChange={(e) => setQ(e.target.value)} placeholder={t('Search an item, a checklist or a category…')} className="max-w-md" />
      <Table>
        <THead>
          <tr>
            <Th>Checklist item</Th>
            <Th className="w-40">Category</Th>
            <Th className="w-40">Severity if failed</Th>
            <Th className="w-36">Request priority</Th>
          </tr>
        </THead>
        <TBody>
          {items.map((i, n) => (
            <Tr key={`${i.checklist}-${n}`}>
              <Td>
                <div className="flex flex-col gap-0.5">
                  <span className="text-fg">{tr(i.label)}</span>
                  <span className="text-sm text-fg-tertiary">{tr(i.checklist)}</span>
                </div>
              </Td>
              <Td>{tr(i.category)}</Td>
              <Td>{names.severities.has(i.severity) ? names.name(names.severities.get(i.severity)) : i.severity}</Td>
              <Td>
                <PriorityTag code={i.priority} names={names} />
              </Td>
            </Tr>
          ))}
          {items.length === 0 && (
            <Tr>
              <Td colSpan={4} className="text-center text-fg-tertiary">
                {t('No checklist item matches.')}
              </Td>
            </Tr>
          )}
        </TBody>
      </Table>
    </Card>
  )
}

function Furniture({ data, names }) {
  const { lang } = useI18n()
  const cname = (c) => (lang === 'vi' ? c.nameVi : c.name)
  const conditions = new Map(data.conditions.map((c) => [c.code, c]))
  return (
    <div className="flex flex-col gap-4">
      <Card className="flex flex-col gap-3">
        <h2 className="text-base font-semibold text-fg">{t('What each condition means')}</h2>
        <dl className="grid grid-cols-1 gap-3 md:grid-cols-3">
          {data.conditions.map((c) => (
            <div key={c.code} className="flex flex-col gap-1 rounded-md bg-subtle px-3 py-2">
              <dt className="text-sm font-semibold text-fg">
                {cname(c)} <span className="font-normal text-fg-tertiary">· {t('{n}% of its value left', { n: c.remainingPercent })}</span>
              </dt>
              <dd className="text-sm text-fg-secondary">{c.sign || '—'}</dd>
            </div>
          ))}
        </dl>
      </Card>
      <Card className="flex flex-col gap-3">
        <h2 className="text-base font-semibold text-fg">{t('By furniture type')}</h2>
        <p className="text-sm text-fg-secondary">{t('Inspections, check-in inventories, check-outs and Room visits open a request for each item found in one of these conditions, with the priority shown.')}</p>
        <Table>
          <THead>
            <tr>
              <Th className="w-40">Furniture type</Th>
              {data.conditions.map((c) => (
                <Th key={c.code}>{cname(c)}</Th>
              ))}
            </tr>
          </THead>
          <TBody>
            {data.furniture.map((f) => (
              <Tr key={f.id}>
                <Td>
                  <div className="flex flex-col gap-0.5">
                    <span className="font-medium text-fg">{names.name(f)}</span>
                    <span className="text-sm text-fg-tertiary">{f.code}</span>
                  </div>
                </Td>
                {f.cells.map((cell) => (
                  <Td key={cell.condition} className="align-top">
                    <div className="flex flex-col items-start gap-1.5">
                      <PriorityTag code={cell.priority} names={names} />
                      <span className="text-sm text-fg-secondary">{cell.sign || conditions.get(cell.condition)?.sign || '—'}</span>
                    </div>
                  </Td>
                ))}
              </Tr>
            ))}
          </TBody>
        </Table>
      </Card>
    </div>
  )
}

function Students({ data, names }) {
  return (
    <Card className="flex flex-col gap-3">
      <p className="text-sm text-fg-secondary">{t('A student’s request takes its priority from its repair category and the urgency the student chose.')}</p>
      <Table>
        <THead>
          <tr>
            <Th>Repair category</Th>
            <Th className="w-44">Normal request</Th>
            <Th className="w-44">Urgent request</Th>
          </tr>
        </THead>
        <TBody>
          {data.categories.map((c) => (
            <Tr key={c.code}>
              <Td className="font-medium">{tr(c.label)}</Td>
              <Td>
                <PriorityTag code={c.normal} names={names} />
              </Td>
              <Td>
                <PriorityTag code={c.urgent} names={names} />
              </Td>
            </Tr>
          ))}
          <Tr>
            <Td className="text-fg-secondary">{t('Any other category')}</Td>
            <Td>
              <PriorityTag code={data.studentNormal} names={names} />
            </Td>
            <Td>
              <PriorityTag code={data.studentUrgent} names={names} />
            </Td>
          </Tr>
        </TBody>
      </Table>
    </Card>
  )
}

export default function MaintenanceGuide() {
  const query = useQuery(['maintenance-level-guide'], ({ signal }) => api.maintenance.levelGuide(undefined, { signal }))
  const names = useLevelNames(query.data)
  const [tab, setTab] = useState('priorities')
  const { user } = useSession()
  return (
    <>
      <PageHeader
        title="Maintenance levels"
        description="What each priority and severity means and which priority every kind of problem gets. Admin sets them; you use them to inspect and plan repairs."
        actions={
          user?.role === 'admin' && (
            <Button icon={ArrowLeft} to="/admin/maintenance-levels">
              {t('Back')}
            </Button>
          )
        }
      />
      <Alert title="The priority of a request is set by these rules" className="shrink-0">
        {t('A new request takes its priority from them, and nobody changes it on the request. When Admin changes a rule, every request follows it, open or finished.')}
        {user?.role === 'admin' && (
          <>
            {' '}
            <Link to="/admin/maintenance-levels" className="font-semibold text-fg-brand underline">
              {t('Edit the levels')}
            </Link>
          </>
        )}
      </Alert>
      <Tabs items={TABS} value={tab} onChange={setTab} label={t('Maintenance levels')} panelId="maintenance-guide" />
      <div role="tabpanel" id="maintenance-guide" aria-labelledby={`maintenance-guide-${tab}`} className="flex flex-col gap-4">
        <QueryState query={query}>
          {(data) => (
            <>
              {tab === 'priorities' && <Priorities data={data} names={names} />}
              {tab === 'checklist' && <ChecklistItems data={data} names={names} />}
              {tab === 'furniture' && <Furniture data={data} names={names} />}
              {tab === 'students' && <Students data={data} names={names} />}
            </>
          )}
        </QueryState>
      </div>
    </>
  )
}
