import { useEffect, useRef, useState } from 'react'
import { FastForward } from 'lucide-react'
import { api } from '@/api/endpoints'
import { invalidateAll, useMutation, useQuery } from '@/api/hooks'
import { Button } from '@/components/ui/Button'
import { Field, Input } from '@/components/ui/Field'
import { Modal } from '@/components/ui/Overlay'
import { ErrorState, LoadingState } from '@/components/ui/States'
import { getLang, t } from '@/i18n'
import { groupScenarios } from '@/lib/demoScenarios'
import DemoJumpLog from './DemoJumpLog'
import DemoProgress from './DemoProgress'
import DemoRoute from './DemoRoute'
import DemoStageReset from './DemoStageReset'
import DemoTimeline from './DemoTimeline'

// Spec "demo page redesign" §5.3: the Term timeline, the live progress of a jump, the demo route with evidence and the
// jump log. GET /admin/demo/clock → { offsetSeconds, demoNow, realNow, milestones, running, jumps, timeline, route };
// POST /admin/demo/clock { to, confirm: "TUA" } → 202 { jumpId }. While a jump runs the page asks again every second.
// `view`: "route" (timeline, progress, route with the scenario accounts' live states) or "log" (the jump log). The
// accounts (GET /admin/demo/accounts) load with the route, never in the one-second loop.
export default function DemoClockPanel({ view = 'route' }) {
  const query = useQuery(['admin', 'demo', 'clock'], ({ signal }) => api.admin.demo.clock(undefined, { signal }))
  const accounts = useQuery(['admin', 'demo', 'accounts'], ({ signal }) => api.admin.demo.accounts(undefined, { signal }), { enabled: view === 'route' })
  const [target, setTarget] = useState(null)
  const [stage, setStage] = useState(null)
  const [confirm, setConfirm] = useState('')
  const running = query.data?.running
  const wasRunning = useRef(false)
  const jump = useMutation((to) => api.admin.demo.jump({ to, confirm }), {
    onSuccess: () => {
      setTarget(null)
      setConfirm('')
      // A short jump may end before the next answer: still refresh every screen and show the step it reached.
      wasRunning.current = true
      // Only the clock: it shows the progress and disables the stage loads; the accounts reload when the jump ends.
      query.reload()
    },
  })

  const isRunning = Boolean(running)
  const reload = query.reload
  useEffect(() => {
    if (!isRunning) return undefined
    const id = setInterval(reload, 1000)
    return () => clearInterval(id)
  }, [isRunning, reload])

  // A jump ended: every screen's data may have changed; show the step it reached.
  useEffect(() => {
    if (isRunning) {
      wasRunning.current = true
    } else if (wasRunning.current) {
      wasRunning.current = false
      invalidateAll()
      requestAnimationFrame(() => document.querySelector('[data-route-last-passed]')?.scrollIntoView({ block: 'center', behavior: 'smooth' }))
    }
  }, [isRunning])

  if (!query.data) return query.error ? <ErrorState error={query.error} onRetry={query.reload} /> : <LoadingState variant="form" />
  const d = query.data
  const vi = getLang() === 'vi'
  const label = (key) => {
    if (key === '+1h') return t('+1 hour')
    if (key === '+1d') return t('+1 day')
    const m = d.milestones.find((x) => x.key === key)
    return m ? `${m.termCode} · ${vi ? m.labelVi : m.label}` : key
  }
  const busy = Boolean(running) || jump.pending
  if (view === 'log') return <DemoJumpLog jumps={d.jumps} />
  const { steps, ongoing } = groupScenarios(d.route ?? [], accounts.data?.items ?? [])
  return (
    <div className="flex shrink-0 flex-col gap-4">
      <DemoTimeline status={d} busy={busy} onJump={setTarget} />
      {running && <DemoProgress jump={running} />}
      <DemoRoute route={d.route} busy={busy} onJump={setTarget} onLoadStage={setStage} groups={steps} ongoing={ongoing} />
      {/* key: a new confirmation (and no old error) every time a stage's modal opens */}
      <DemoStageReset key={stage ?? 'closed'} stage={stage} onClose={() => setStage(null)} />
      <Modal
        open={target != null}
        onClose={() => setTarget(null)}
        icon={<FastForward size={20} aria-hidden="true" className="text-warning-fg" />}
        title={t('Move the demo clock to: {target}', { target: label(target) })}
        description={t('It cannot go back. To return, reset a stage. Every scheduled job then runs, day by day, for every user.')}
        footer={
          <>
            <Button onClick={() => setTarget(null)}>Cancel</Button>
            <Button variant="danger" icon={FastForward} disabled={confirm.trim() !== 'TUA' || jump.pending} onClick={() => jump.run(target)}>
              {t('Move the clock')}
            </Button>
          </>
        }
      >
        {jump.error && <p className="mb-3 text-base text-error-fg">{jump.error.message}</p>}
        <Field label="Type TUA to confirm" error={jump.error?.fields?.confirm ?? jump.error?.fields?.to}>
          {(id) => <Input id={id} value={confirm} autoFocus onChange={(e) => setConfirm(e.target.value)} />}
        </Field>
      </Modal>
    </div>
  )
}
