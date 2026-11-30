import { useSearchParams } from 'react-router'
import { api } from '@/api/endpoints'
import { useQuery } from '@/api/hooks'
import { PageHeader } from '@/components/layout/BackOfficeLayout'
import { Alert } from '@/components/ui/Display'
import { ErrorState, LoadingState } from '@/components/ui/States'
import { Tabs } from '@/components/ui/Tabs'
import { formatDateTime } from '@/lib/format'
import { t } from '@/i18n'
import DemoClockPanel from './demo/DemoClockPanel'
import DemoFiles from './demo/DemoFiles'

const TABS = [
  { key: 'route', label: 'Demo route' },
  { key: 'log', label: 'Jump log' },
  { key: 'files', label: 'Sample files' },
]

// SCR-CFG-27 Demo data (spec §15; layout: spec "demo page tabs"), demo servers only (DEMO_TOOLS=true), in three tabs:
// the demo route (Term timeline, live progress of a jump, the steps with their scenario accounts and stage loads), the
// jump log and the sample files. The tab is kept in the URL (?tab=).
export default function DemoData() {
  const query = useQuery(['admin', 'demo'], ({ signal }) => api.admin.demo.status(undefined, { signal }))
  const [params, setParams] = useSearchParams()
  const tab = TABS.some((x) => x.key === params.get('tab')) ? params.get('tab') : 'route'
  if (!query.data) return query.error ? <ErrorState error={query.error} onRetry={query.reload} /> : <LoadingState variant="form" />
  const d = query.data
  return (
    <>
      <PageHeader title="Demo data" />
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto pb-2">
        {!d.enabled ? (
          <Alert type="info" title="The demo tools are off on this server">
            {t('Set DEMO_TOOLS=true in the server settings and restart the API to use them.')}
          </Alert>
        ) : (
          <>
            <div className="flex shrink-0 flex-wrap items-end justify-between gap-x-6 gap-y-2">
              <Tabs label={t('Demo data')} items={TABS} value={tab} panelId="demo-tab" onChange={(key) => setParams({ tab: key }, { replace: true })} />
              <p className="text-sm text-fg-tertiary">
                {d.lastReset
                  ? t('Last reset: stage {stage}, {at}, by {by}.', { stage: d.lastReset.stage, at: formatDateTime(d.lastReset.at), by: d.lastReset.by })
                  : t('Not reset yet on this server.')}{' '}
                {t('Password of every demo account: 123')}
              </p>
            </div>
            <div role="tabpanel" id="demo-tab" aria-labelledby={`demo-tab-${tab}`} className="flex flex-col gap-4">
              {tab === 'files' ? <DemoFiles files={d.files} /> : <DemoClockPanel view={tab} />}
            </div>
          </>
        )}
      </div>
    </>
  )
}
