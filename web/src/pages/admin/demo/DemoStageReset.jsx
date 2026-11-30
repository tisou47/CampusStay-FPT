import { useState } from 'react'
import { RotateCcw } from 'lucide-react'
import { api } from '@/api/endpoints'
import { invalidateAll, useMutation } from '@/api/hooks'
import { useToast } from '@/app/toast'
import { Button } from '@/components/ui/Button'
import { Field, Input } from '@/components/ui/Field'
import { Modal } from '@/components/ui/Overlay'
import { t } from '@/i18n'

// Loading a stage from its route step (spec "demo page tabs"): POST /admin/demo/reset { stage, confirm: "RESET" }
// replaces every business record, for every user, and puts the clock back to real time.
export default function DemoStageReset({ stage, onClose }) {
  const { notify } = useToast()
  const [confirm, setConfirm] = useState('')
  const reset = useMutation(() => api.admin.demo.reset({ stage, confirm }), {
    onSuccess: (res) => {
      setConfirm('')
      onClose()
      invalidateAll()
      notify({
        title: t('Stage {stage} loaded', { stage: res.stage }),
        message: t('{terms} terms, {applications} applications, {allocations} allocations, {invoices} invoices.', res.counts),
      })
    },
  })
  return (
    <Modal
      open={stage != null}
      onClose={onClose}
      icon={<RotateCcw size={20} aria-hidden="true" className="text-error-fg" />}
      title={t('Load stage {stage}', { stage })}
      description={t('Every business record is replaced, for every user. The reset is written to the audit log.')}
      footer={
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="danger" icon={RotateCcw} disabled={confirm.trim() !== 'RESET' || reset.pending} onClick={() => reset.run()}>
            {reset.pending ? t('Loading the stage…') : t('Reset to stage {stage}', { stage })}
          </Button>
        </>
      }
    >
      {reset.error && <p className="mb-3 text-base text-error-fg">{reset.error.message}</p>}
      <Field label="Type RESET to confirm" error={reset.error?.fields?.confirm}>
        {(id) => <Input id={id} value={confirm} autoFocus onChange={(e) => setConfirm(e.target.value)} />}
      </Field>
    </Modal>
  )
}
