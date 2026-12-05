import { useEffect, useState } from 'react'
import { createPortal } from 'react-dom'
import { Camera, ChevronLeft, ChevronRight, Droplets, Smartphone, X, Zap } from 'lucide-react'
import { Button } from '@/components/ui/Button'
import { Alert } from '@/components/ui/Display'
import { Tag } from '@/components/ui/Tag'
import { conditionName, conditionTone, typeName } from '@/lib/furniture'
import { formatDateTime } from '@/lib/format'
import { t } from '@/i18n'

// Check-out › what the student declared in the CampusStay app before leaving: each item and a photo of each meter.
// GET /check-outs/:allocationId/furniture → { declarationSubmittedAt, studentMeters { electricity: { id, url, meter,
//   takenAt } | null, water: … | null, updatedAt }, items: [{ …, studentReportedCondition, studentReportedNote,
//   studentReportedPhotos: [url] }] }

/** A photo large over the page, with a close button (and Esc), and the previous and next ones. */
function PhotoLightbox({ urls, start, onClose }) {
  const [index, setIndex] = useState(start)
  const many = urls.length > 1
  const go = (step) => setIndex((n) => (n + step + urls.length) % urls.length)
  useEffect(() => {
    const onKey = (e) => {
      if (e.key === 'Escape') onClose()
      if (many && e.key === 'ArrowLeft') go(-1)
      if (many && e.key === 'ArrowRight') go(1)
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  })
  return createPortal(
    <div role="dialog" aria-modal="true" className="fixed inset-0 z-[100] flex items-center justify-center bg-black/80 p-4" onClick={onClose}>
      <button
        type="button"
        aria-label={t('Close')}
        onClick={onClose}
        className="absolute top-4 right-4 flex size-10 items-center justify-center rounded-full bg-white/15 text-white transition hover:bg-white/25"
      >
        <X size={22} aria-hidden="true" />
      </button>
      {many && (
        <>
          <button
            type="button"
            aria-label={t('Previous photo')}
            onClick={(e) => (e.stopPropagation(), go(-1))}
            className="absolute left-4 flex size-10 items-center justify-center rounded-full bg-white/15 text-white hover:bg-white/25"
          >
            <ChevronLeft size={22} aria-hidden="true" />
          </button>
          <button
            type="button"
            aria-label={t('Next photo')}
            onClick={(e) => (e.stopPropagation(), go(1))}
            className="absolute right-4 flex size-10 items-center justify-center rounded-full bg-white/15 text-white hover:bg-white/25"
          >
            <ChevronRight size={22} aria-hidden="true" />
          </button>
        </>
      )}
      <img src={urls[index]} alt="" onClick={(e) => e.stopPropagation()} className="max-h-[85vh] max-w-[90vw] rounded-lg object-contain shadow-2xl" />
      {many && <span className="absolute bottom-4 rounded-full bg-white/15 px-3 py-1 text-sm text-white tabular">{index + 1} / {urls.length}</span>}
    </div>,
    document.body,
  )
}

/** Small photos; a click shows one large over the page. */
function Thumbs({ urls, size = 'size-12' }) {
  const [open, setOpen] = useState(null)
  if (!urls?.length) return null
  return (
    <div className="flex flex-wrap gap-1.5">
      {urls.map((u, n) => (
        <button
          key={u}
          type="button"
          onClick={() => setOpen(n)}
          aria-label={t('Open photo {n}', { n: n + 1 })}
          className={`${size} overflow-hidden rounded-md border border-line transition hover:ring-2 hover:ring-primary/50`}
        >
          <img src={u} alt="" className="size-full object-cover" />
        </button>
      ))}
      {open != null && <PhotoLightbox urls={urls} start={open} onClose={() => setOpen(null)} />}
    </div>
  )
}

const photoUrls = (list) => (list ?? []).map((p) => (typeof p === 'string' ? p : p?.url)).filter(Boolean)

/** One meter photo the student sent, large enough to read; a click opens it over the page. */
function MeterPhoto({ icon: Icon, tone, label, photo }) {
  const [open, setOpen] = useState(false)
  return (
    <div className="flex min-w-0 flex-1 flex-col gap-1.5">
      <span className="flex items-center gap-1.5 text-xs font-semibold text-fg">
        <Icon size={14} aria-hidden="true" className={tone} />
        {label}
      </span>
      {photo ? (
        <>
          <button
            type="button"
            onClick={() => setOpen(true)}
            aria-label={t('Open the photo: {meter}', { meter: label })}
            className="aspect-[4/3] w-full overflow-hidden rounded-lg border border-line bg-subtle transition hover:ring-2 hover:ring-primary/50"
          >
            <img src={photo.url} alt="" className="size-full object-cover" />
          </button>
          {photo.takenAt && <span className="text-xs text-fg-tertiary">{formatDateTime(photo.takenAt)}</span>}
          {open && <PhotoLightbox urls={[photo.url]} start={0} onClose={() => setOpen(false)} />}
        </>
      ) : (
        <span className="flex aspect-[4/3] w-full items-center justify-center rounded-lg border border-dashed border-line bg-subtle/60 px-2 text-center text-xs text-fg-tertiary">
          {t('No photo yet')}
        </span>
      )}
    </div>
  )
}

/** Step 1: the photos of the meters the student sent from the app; Staff read the final readings from them. */
export function StudentMeters({ data }) {
  const m = data?.studentMeters
  if (!m?.electricity && !m?.water) {
    return (
      <p className="flex items-center gap-2 rounded-lg bg-subtle/60 px-3 py-2 text-xs text-fg-tertiary">
        <Smartphone size={14} aria-hidden="true" />
        {t('The student has not sent the photos of the meters from the app yet.')}
      </p>
    )
  }
  return (
    <div className="flex flex-col gap-2.5 rounded-lg border border-info/30 bg-info-bg/40 px-3 py-2.5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="flex items-center gap-1.5 text-sm font-semibold text-fg">
          <Smartphone size={14} aria-hidden="true" className="text-info-fg" />
          {t('Meter photos sent by the student')}
        </span>
        <span className="text-xs text-fg-secondary">{t('Read the numbers from the photos and type them above.')}</span>
      </div>
      <div className="flex flex-col gap-3 sm:flex-row">
        <MeterPhoto icon={Zap} tone="text-warning-fg" label={t('Electricity meter')} photo={m.electricity} />
        <MeterPhoto icon={Droplets} tone="text-info-fg" label={t('Water meter')} photo={m.water} />
      </div>
    </div>
  )
}

/** Step 2: the student's check-out declaration — each item's condition, note and photos — when they submitted it. */
export function StudentDeclaration({ data }) {
  const [all, setAll] = useState(false)
  if (!data) return null
  const items = (data.items ?? []).filter((i) => i.studentReportedCondition || i.studentReportedPhotos?.length)
  if (!data.declarationSubmittedAt && !items.length) {
    return (
      <Alert type="info" title="No check-out declaration from the student yet">
        {t('The student declares every item with a photo in the CampusStay app and submits it. You can still check the Room without it.')}
      </Alert>
    )
  }
  const declared = items.filter((i) => i.studentReportedCondition && i.studentReportedCondition !== 'Good')
  const shown = all ? items : declared
  return (
    <section className="flex flex-col gap-2.5 rounded-xl border border-line bg-surface p-4 shadow-card">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Camera size={15} aria-hidden="true" className="text-fg-brand" />
          <p className="text-sm font-semibold text-fg">{t("Student's check-out declaration")}</p>
          {data.declarationSubmittedAt ? (
            <Tag tone="success">{t('Submitted {date}', { date: formatDateTime(data.declarationSubmittedAt) })}</Tag>
          ) : (
            <Tag tone="warning">Not submitted</Tag>
          )}
        </div>
        <span className="text-xs text-fg-secondary">
          {t('{n} not Good · {p} items with a photo', { n: declared.length, p: items.filter((i) => i.studentReportedPhotos?.length).length })}
        </span>
      </div>
      {shown.length === 0 ? (
        <p className="text-sm text-fg-secondary">{t('The student declared every item Good.')}</p>
      ) : (
        <ul className="flex flex-col divide-y divide-line rounded-lg border border-line">
          {shown.map((i) => (
            <li key={i.itemId} className="flex flex-wrap items-center gap-3 px-3 py-2">
              <span className="flex min-w-0 flex-1 flex-col">
                <span className="text-sm font-medium text-fg">{typeName(i)}</span>
                <span className="font-mono text-xs text-fg-tertiary">{i.assetCode}</span>
              </span>
              <Tag tone={conditionTone[i.studentReportedCondition ?? 'Good'] ?? 'neutral'}>{conditionName(i.studentReportedCondition ?? 'Good')}</Tag>
              {i.studentReportedNote && <span className="w-full text-xs text-fg-secondary sm:w-auto">— {i.studentReportedNote}</span>}
              <Thumbs urls={photoUrls(i.studentReportedPhotos)} size="size-10" />
            </li>
          ))}
        </ul>
      )}
      {items.length > declared.length && (
        <div>
          <Button size="sm" onClick={() => setAll((v) => !v)}>
            {all ? t('Only items not Good') : t('All items with photos ({n})', { n: items.length })}
          </Button>
        </div>
      )}
    </section>
  )
}
