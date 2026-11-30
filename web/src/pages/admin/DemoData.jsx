import { api } from '@/api/endpoints'
import { useQuery } from '@/api/hooks'
import { PageHeader } from '@/components/layout/BackOfficeLayout'
import { Alert } from '@/components/ui/Display'
import { ErrorState, LoadingState } from '@/components/ui/States'
import { t } from '@/i18n'
import DemoClockPanel from './demo/DemoClockPanel'
import DemoTools from './demo/DemoTools'

// SCR-CFG-27 Demo data (spec §15; layout: spec "demo page redesign" §5.3), demo servers only (DEMO_TOOLS=true): the Term
// timeline and the demo clock, the demo route with its evidence, the jump log, then the tools (stages, sample files,
// scenario accounts) folded at the end.
export default function DemoData() {
  const query = useQuery(['admin', 'demo'], ({ signal }) => api.admin.demo.status(undefined, { signal }))
  if (!query.data) return query.error ? <ErrorState error={query.error} onRetry={query.reload} /> : <LoadingState variant="form" />
  const enabled = query.data.enabled
  return (
    <>
      <PageHeader title="Demo data" />
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto pb-2">
        {!enabled && (
          <Alert type="info" title="The demo tools are off on this server">
            {t('Set DEMO_TOOLS=true in the server settings and restart the API to use them.')}
          </Alert>
        )}
        {enabled && <DemoClockPanel />}
        <DemoTools />
      </div>
    </>
  )
}
