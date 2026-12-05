import { useState } from 'react'
import { useNavigate } from 'react-router'
import { api } from '@/api/endpoints'
import { useMutation } from '@/api/hooks'
import { useToast } from '@/app/toast'
import { Button } from '@/components/ui/Button'
import { Alert, Card } from '@/components/ui/Display'
import { Field, Input } from '@/components/ui/Field'
import { StudentPage } from './shared'
import { YourRoomNow } from './swap'
import { t } from '@/i18n'

// SCR-REQ-03 Room Swap – Specific Student (Figma 104:2080): a swap of next-Term Beds in the requests window (spec §6.10)
// POST /swaps { studentCode, reason } → { id }
const rules = [
  'Same gender, both keep their beds for the next term',
  'No overdue invoices for either student',
  'No price difference: each pays the next-term fee of the bed they get',
  'Your partner must accept before the request deadline, when the invitation expires',
  'One invitation per term: you can cancel it before the request deadline, but not send another',
  'A swap or a room change, not both',
]

export default function SwapSpecific() {
  const navigate = useNavigate()
  const { notify } = useToast()
  const [code, setCode] = useState('')
  const [reason, setReason] = useState('')
  const send = useMutation(() => api.swaps.create({ studentCode: code.trim().toUpperCase(), reason: reason.trim() || undefined }), {
    invalidates: ['requests'],
    onSuccess: () => {
      notify({ title: 'Swap invitation sent', message: 'If the code is eligible, they get your invitation.' })
      navigate('/student/requests?tab=swaps')
    },
    onError: () => {},
  })

  return (
    <StudentPage breadcrumb={[{ label: 'Requests', to: '/student/requests' }, { label: 'Room swap' }]} title="Swap your room">
      <div className="flex flex-col gap-3 lg:min-h-0 lg:flex-1 lg:flex-row lg:items-stretch lg:gap-6">
        <div className="flex min-w-0 flex-1 flex-col gap-4">
          <Card padding="lg" className="flex flex-1 flex-col gap-4">
            {send.error && (
              <Alert type="error" title="This swap cannot be requested">
                {send.error.message}
              </Alert>
            )}
            <Field label="Student code of the person you swap with" helper="For privacy we never show who the code belongs to.">
              {(id) => <Input id={id} size="lg" value={code} onChange={(e) => setCode(e.target.value)} placeholder="e.g. SE190702" autoComplete="off" />}
            </Field>
            <Field label="Reason (optional)">{(id) => <Input id={id} size="lg" value={reason} onChange={(e) => setReason(e.target.value)} />}</Field>
            <p className="text-base font-medium text-fg">{t('Rules checked after you send')}</p>
            <ul className="flex flex-col gap-2">
              {rules.map((rule) => (
                <li key={rule} className="flex gap-2.5 text-base text-fg-secondary">
                  <span aria-hidden="true">•</span>
                  {t(rule)}
                </li>
              ))}
            </ul>
            <Alert type="info" title="One message for every problem">
              {t('If the code cannot be used for any reason, you see the same message: “This student cannot swap with you.”')}
            </Alert>
          </Card>
          <div className="flex shrink-0 justify-end gap-3">
            <Button size="lg" to="/student/room">
              Cancel
            </Button>
            <Button variant="primary" size="lg" onClick={() => send.run()} disabled={!code.trim() || send.pending}>
              {send.pending ? t('Sending…') : t('Send swap invitation')}
            </Button>
          </div>
        </div>
        <YourRoomNow />
      </div>
    </StudentPage>
  )
}
