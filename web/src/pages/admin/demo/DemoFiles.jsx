import { Download, FileText } from 'lucide-react'
import { api } from '@/api/endpoints'
import { useMutation } from '@/api/hooks'
import { useToast } from '@/app/toast'
import { Button } from '@/components/ui/Button'
import { Card } from '@/components/ui/Display'
import { t, tr } from '@/i18n'

// Admin › Demo data › Sample files: files to upload during the demo, made from the stage loaded now
// (GET /admin/demo → files; GET /admin/demo/files/:kind as CSV).
export default function DemoFiles({ files = [] }) {
  const { notify } = useToast()
  const download = useMutation((f) => api.admin.demo.file(f.kind, f.name), {
    onError: (err) => notify({ type: 'error', title: t('Download failed'), message: err.message }),
  })
  return (
    <Card padding="lg" className="flex shrink-0 flex-col gap-3">
      <p className="text-base text-fg-secondary">{t('Made from the stage loaded now; download them again after a reset.')}</p>
      <ul className="flex flex-col divide-y divide-line">
        {files.map((f) => (
          <li key={f.kind} className="flex items-start gap-3 py-2.5">
            <FileText size={18} aria-hidden="true" className="mt-0.5 shrink-0 text-fg-tertiary" />
            <div className="flex min-w-0 flex-1 flex-col">
              <span className="text-base font-medium text-fg">{tr(f.title)}</span>
              <span className="text-sm text-fg-secondary">{tr(f.use)}</span>
            </div>
            <Button size="sm" icon={Download} disabled={download.pending} onClick={() => download.run(f)}>
              CSV
            </Button>
          </li>
        ))}
      </ul>
    </Card>
  )
}
