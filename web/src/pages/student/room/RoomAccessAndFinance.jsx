
import { useEffect, useState } from 'react'
import { Bed, Calendar, ChevronRight, Clock, CreditCard, ExternalLink, Eye, EyeOff, KeyRound, MapPin, QrCode, Repeat, Users } from 'lucide-react'
import { Link } from 'react-router'
import { api } from '@/api/endpoints'
import { useMutation, useQuery } from '@/api/hooks'
import { useSession } from '@/app/session'
import { useToast } from '@/app/toast'
import { Button } from '@/components/ui/Button'
import { Alert, Card, Note } from '@/components/ui/Display'
import { Field, FilePicker, Textarea } from '@/components/ui/Field'
import { StatusTag } from '@/components/ui/Tag'
import { Tooltip } from '@/components/ui/Tooltip'
import { DatePicker } from '@/components/ui/date-time'
import { formatDate, formatDateRange, formatDateTime, formatVnd } from '@/lib/format'
import { t, tr, tx } from '@/i18n'

const SHOW_SECONDS = 30

export function InfoRow({ icon: Glyph, label, value }) {
  return (
    <div className="flex items-start gap-2.5">
      <Glyph size={16} aria-hidden="true" className="mt-0.5 shrink-0 text-fg-secondary" />
      <div className="flex min-w-0 flex-col">
        <span className="text-sm text-fg-tertiary">{tx(label)}</span>
        <span className="text-base font-medium text-fg tabular">{tx(value)}</span>
      </div>
    </div>
  )
}

function MoreLink({ icon: Glyph, to, href, children }) {
  const classes = 'flex items-center gap-2.5 rounded-md py-2 text-sm text-fg transition-colors hover:text-fg-brand'
  const body = (
    <>
      <Glyph size={16} aria-hidden="true" className="shrink-0 text-fg-secondary" />
      <span className="flex-1">{tx(children)}</span>
      {href ? <ExternalLink size={16} aria-hidden="true" className="text-fg-secondary" /> : <ChevronRight size={16} aria-hidden="true" className="text-fg-secondary" />}
    </>
  )
  return href ? (
    <a href={href} target="_blank" rel="noreferrer" className={classes}>
      {body}
    </a>
  ) : (
    <Link to={to} className={classes}>
      {body}
    </Link>
  )
}

export function BalanceCard({ balance }) {
  if (!balance) return null
  return (
    <Card className="flex shrink-0 flex-col gap-2.5">
      <div className="flex items-center justify-between gap-3">
        <h2 className="flex items-center gap-2 text-base font-semibold text-fg">
          <CreditCard size={17} aria-hidden="true" className="text-fg-brand" />
          {t('Balance')}
        </h2>
        <StatusTag status={balance.status} />
      </div>
      <div className="flex flex-col gap-0.5">
        <p className="text-h2 font-semibold text-fg tabular">{formatVnd(balance.amount)}</p>
        <p className="text-sm text-fg-secondary tabular">
          {balance.status === 'Paid' ? t('Paid {date}', { date: formatDate(balance.paidAt) }) : t('Due {date}', { date: formatDate(balance.dueAt) })}
        </p>
      </div>
      {balance.status === 'Paid' ? (
        <Button block to="/student/invoices">
          View invoices
        </Button>
      ) : (
        <Button variant="primary" block icon={CreditCard} to={`/student/invoices/${balance.invoiceId}/pay`}>
          Pay balance
        </Button>
      )}
    </Card>
  )
}

/** The Room's door code (ADR-23): shown on request for a short time; every view is written to the Audit Log. */
export function DoorCodeCard({ compact = false } = {}) {
  const query = useQuery(['door-code'], ({ signal }) => api.me.doorCode(undefined, { signal }))
  const [code, setCode] = useState(null)
  const reveal = useMutation(() => api.me.revealDoorCode(), { onSuccess: (res) => setCode(res.code), onError: () => { } })
  useEffect(() => {
    if (!code) return undefined
    const timer = setTimeout(() => setCode(null), SHOW_SECONDS * 1000)
    return () => clearTimeout(timer)
  }, [code])
  const d = query.data
  if (!d) return null

  if (compact) {
    return (
      <Card padding="sm" className="flex shrink-0 flex-col gap-2 px-4 py-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex min-w-0 flex-wrap items-center gap-2.5">
            <h2 className="flex items-center gap-2 text-base font-semibold text-fg">
              <KeyRound size={17} aria-hidden="true" className="text-fg-brand" />
              {t('Door code')}
            </h2>
            <StatusTag status={d.status} />
            {d.status === 'Ready' ? (
              <span className="text-xs text-fg-tertiary">
                {t('Changed {date}. It changes whenever someone leaves the room; never share it.', { date: formatDateTime(d.changedAt) })}
              </span>
            ) : (
              <span className="text-sm text-fg-secondary">{tr(d.note)}</span>
            )}
          </div>
          {d.status === 'Ready' && (
            <div className="flex shrink-0 items-center gap-2">
              {code ? (
                <div className="flex items-center gap-2.5 rounded-lg bg-subtle px-3 py-1.5">
                  <span className="font-mono text-lg font-semibold tracking-[0.25em] text-fg tabular">{code}</span>
                  <Button size="sm" variant="text" icon={EyeOff} onClick={() => setCode(null)}>
                    Hide
                  </Button>
                </div>
              ) : (
                <Button
                  size="sm"
                  tip="Keep it to yourself: never share the code with people who do not live in your room."
                  variant="primary"
                  icon={Eye}
                  onClick={() => reveal.run()}
                  disabled={reveal.pending}
                >
                  Show door code
                </Button>
              )}
            </div>
          )}
        </div>
        {reveal.error && <Alert type="error" title="Could not show the code">{reveal.error.message}</Alert>}
      </Card>
    )
  }

  return (
    <Card className="flex shrink-0 flex-col gap-2.5">
      <div className="flex items-center justify-between gap-3">
        <h2 className="flex items-center gap-2 text-base font-semibold text-fg">
          <KeyRound size={17} aria-hidden="true" className="text-fg-brand" />
          {t('Door code')}
        </h2>
        <StatusTag status={d.status} />
      </div>
      {d.status === 'Ready' ? (
        <>
          {code ? (
            <div className="flex items-center justify-between gap-3 rounded-lg bg-subtle px-3 py-2">
              <span className="font-mono text-h2 font-semibold tracking-[0.3em] text-fg tabular">{code}</span>
              <Button size="sm" variant="text" icon={EyeOff} onClick={() => setCode(null)}>
                Hide
              </Button>
            </div>
          ) : (
            <div>
              <Button tip="Keep it to yourself: never share the code with people who do not live in your room." variant="primary" size="sm" icon={Eye} onClick={() => reveal.run()} disabled={reveal.pending}>
                Show door code
              </Button>
            </div>
          )}
          {reveal.error && <Alert type="error" title="Could not show the code">{reveal.error.message}</Alert>}
          <p className="text-xs text-fg-tertiary">
            {t('Changed {date}. It changes whenever someone leaves the room; never share it.', { date: formatDateTime(d.changedAt) })}
          </p>
        </>
      ) : (
        <div className="flex flex-col gap-1 rounded-lg bg-subtle/70 px-3 py-2.5">
          {d.room && <span className="text-xs font-medium text-fg-tertiary">{t('Room {code}', { code: d.room })}</span>}
          <p className="text-sm leading-relaxed text-fg-secondary">{tr(d.note)}</p>
        </div>
      )}
    </Card>
  )
}

/**
 * Compact summary card on My Room: keeps the narrow right sidebar balanced and links straight to the horizontal
 * detailed view under Requests › Other requests.
 */
export function LateCheckInCard() {
  const query = useQuery(['late-check-in'], ({ signal }) => api.me.lateCheckIn(undefined, { signal }))
  const d = query.data
  if (!d || (!d.request && !d.canRequest)) return null
  const r = d.request
  return (
    <Card padding="lg" className="flex shrink-0 flex-col gap-3">
      <div className="flex items-center justify-between gap-3">
        <h2 className="text-h3 font-semibold text-fg">{t('Late check-in')}</h2>
        {r && <StatusTag status={r.status} />}
      </div>
      {r ? (
        <>
          <InfoRow icon={Calendar} label="Arrival asked for" value={formatDate(r.requestedFor)} />
          {r.status === 'Approved' && <InfoRow icon={Clock} label="Approved until" value={formatDate(r.deadline)} />}
          <Button block size="sm" to="/student/requests?tab=other">
            {t('View details in Requests')}
          </Button>
        </>
      ) : (
        <>
          <p className="text-sm text-fg-secondary">
            {t('Cannot arrive by {date}? Ask for a late check-in with a document that explains why.', { date: formatDate(d.checkInEnd) })}
          </p>
          <Button block size="sm" to="/student/requests?tab=other&compose=1">
            {t('Ask for a late check-in')}
          </Button>
        </>
      )}
    </Card>
  )
}

/**
 * Horizontal detailed panel for Requests › Other requests: places the request details / form on the left and the
 * check-in & utility rules / warnings side-by-side on the right.
 */
export function LateCheckInPanel({ initialCompose = false }) {
  const { notify } = useToast()
  const { term } = useSession()
  const query = useQuery(['late-check-in'], ({ signal }) => api.me.lateCheckIn(undefined, { signal }))
  const [open, setOpen] = useState(initialCompose)
  const [reason, setReason] = useState('')
  const [day, setDay] = useState('')
  const [file, setFile] = useState(null)
  const send = useMutation(
    () => {
      const data = new FormData()
      data.set('reason', reason.trim())
      data.set('requestedFor', day)
      if (file) data.set('evidence', file)
      return api.me.requestLateCheckIn(data)
    },
    {
      invalidates: ['late-check-in'],
      onSuccess: () => {
        notify({ title: 'Late check-in requested', message: t('A manager will decide it. You will be notified.') })
        setOpen(false)
        query.reload()
      },
      onError: () => { },
    },
  )
  if (query.loading && !query.data) {
    return (
      <Card padding="lg" className="text-sm text-fg-secondary">
        {t('Loading…')}
      </Card>
    )
  }
  const d = query.data
  if (!d || (!d.request && !d.canRequest)) {
    return (
      <Card padding="lg" className="flex flex-col items-center gap-2 py-10 text-center">
        <Calendar size={24} className="text-fg-tertiary" aria-hidden="true" />
        <p className="text-base font-semibold text-fg">{t('No other requests yet')}</p>
        <p className="max-w-md text-sm text-fg-secondary">{t('Late check-in requests and other stay requests appear here.')}</p>
      </Card>
    )
  }
  const r = d.request
  const fields = send.error?.details?.fields ?? {}
  const checkInStart = d.checkInStart ?? term?.checkInStart
  const checkInEnd = d.checkInEnd ?? term?.checkInEnd
  const latestAllowed = d.latestDay ?? (checkInEnd ? (() => {
    const dt = new Date(`${checkInEnd}T00:00:00Z`)
    dt.setUTCDate(dt.getUTCDate() + 14)
    return dt.toISOString().slice(0, 10)
  })() : null)
  const dayExceedsAllowed = Boolean(day && latestAllowed && day > latestAllowed)
  const dayWithinAllowedLate = Boolean(day && checkInEnd && day > checkInEnd && (!latestAllowed || day <= latestAllowed))
  const reqTargetDay = r?.deadline ?? r?.requestedFor
  const reqExceedsAllowed = Boolean(reqTargetDay && latestAllowed && reqTargetDay > latestAllowed)
  const reqIsLate = Boolean(reqTargetDay && checkInEnd && reqTargetDay > checkInEnd)

  return (
    <div className="grid grid-cols-1 gap-4 lg:grid-cols-[minmax(0,1.35fr)_minmax(0,1fr)] lg:items-start lg:gap-5">
      <Card padding="lg" className="flex flex-col gap-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <h2 className="text-h3 font-semibold text-fg">{t('Late check-in')}</h2>
            {r && <StatusTag status={r.status} />}
          </div>
          {d.canRequest && !open && (
            <Button size="sm" variant="primary" onClick={() => setOpen(true)}>
              {t('Ask for a late check-in')}
            </Button>
          )}
        </div>

        {r && (
          <div className="flex flex-col gap-3">
            <div className="grid grid-cols-1 gap-3 rounded-lg border border-line bg-subtle/40 p-3.5 sm:grid-cols-3">
              <InfoRow icon={Calendar} label="Arrival asked for" value={formatDate(r.requestedFor)} />
              {r.status === 'Approved' ? (
                <InfoRow icon={Clock} label="Approved until" value={formatDate(r.deadline)} />
              ) : (
                <InfoRow icon={Clock} label="Sent at" value={r.createdAt ? formatDateTime(r.createdAt) : '—'} />
              )}
              {r.status === 'Approved' ? (
                <InfoRow icon={Clock} label="Sent at" value={r.createdAt ? formatDateTime(r.createdAt) : '—'} />
              ) : (
                checkInEnd && <InfoRow icon={Calendar} label="Standard check-in end" value={formatDate(checkInEnd)} />
              )}
            </div>

            <div className="flex flex-col gap-1.5 rounded-lg border border-line bg-subtle/60 p-3.5 text-sm">
              <span className="font-medium text-fg-secondary">{t('Your reason')}</span>
              <p className="leading-relaxed whitespace-pre-wrap break-words text-fg">{r.reason || '—'}</p>
            </div>

            {(r.evidence?.url || (r.status === 'Approved' && r.decisionReason)) && (
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                {r.evidence?.url && (
                  <div className="flex flex-col gap-1 rounded-lg border border-line px-3.5 py-2.5 text-sm">
                    <span className="text-fg-secondary">{t('Attached document')}</span>
                    <a href={r.evidence.url} target="_blank" rel="noreferrer" className="font-medium break-all text-fg-link hover:underline">
                      {r.evidence.name}
                    </a>
                  </div>
                )}
                {r.status === 'Approved' && r.decisionReason && (
                  <div className="flex flex-col gap-1 rounded-lg border border-line px-3.5 py-2.5 text-sm">
                    <span className="text-fg-secondary">{t("Manager's note")}</span>
                    <span className="text-fg">{r.decisionReason}</span>
                  </div>
                )}
              </div>
            )}
          </div>
        )}

        {d.canRequest &&
          (open ? (
            <div className="flex flex-col gap-3 border-t border-line pt-3">
              {send.error && !send.error.details?.fields && <Alert type="error" title="Could not send the request">{send.error.message}</Alert>}
              <Field label="Why do you arrive late?" required error={fields.reason}>
                {(id) => <Textarea id={id} rows={3} maxLength={500} value={reason} onChange={(e) => setReason(e.target.value)} />}
              </Field>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <Field
                  label="Day you will arrive"
                  required
                  error={fields.requestedFor}
                  helper={
                    checkInStart && checkInEnd
                      ? `Đợt chuẩn: ${formatDate(checkInStart)} – ${formatDate(checkInEnd)}${latestAllowed ? ` · Gia hạn tối đa: ${formatDate(latestAllowed)}` : ''}`
                      : latestAllowed
                        ? t('Up to {date}', { date: formatDate(latestAllowed) })
                        : undefined
                  }
                >
                  {(id) => <DatePicker id={id} clearable value={day} maxDate={latestAllowed ?? undefined} onChange={setDay} />}
                </Field>
                <Field label="Document (ticket, letter …)" required error={fields.evidence}>
                  {(id) => <FilePicker id={id} size="lg" file={file} onChange={setFile} accept="image/*,application/pdf" placeholder="Choose a photo or PDF" />}
                </Field>
              </div>
              <div className="flex flex-wrap justify-end gap-2 pt-1">
                <Button onClick={() => setOpen(false)}>Cancel</Button>
                <Button variant="primary" disabled={send.pending || !reason.trim() || !day || !file} onClick={() => send.run()}>
                  {send.pending ? t('Sending…') : t('Send request')}
                </Button>
              </div>
            </div>
          ) : (
            !r && (
              <p className="text-sm text-fg-secondary">
                {t('Cannot arrive by {date}? Ask for a late check-in with a document that explains why.', { date: formatDate(d.checkInEnd) })}
              </p>
            )
          ))}
      </Card>

      <div className="flex flex-col gap-3">
        {r?.status === 'Rejected' && r.decisionReason && (
          <Alert type="warning" title="Not approved">
            {r.decisionReason}
          </Alert>
        )}
        {dayExceedsAllowed && (
          <Alert type="warning" title="Warning: past the allowed late check-in">
            Ngày dự kiến nhận phòng của bạn ({formatDate(day)}) vượt quá khung thời gian gia hạn nhận phòng tối đa mà Quản lý cấu hình ({formatDate(latestAllowed)}). Bạn vẫn được nhận mã cửa và làm biên bản kiểm kê phòng khi đến, nhưng <strong>bạn sẽ chịu thiệt về điện nước vì hệ thống sẽ tính điện nước từ ngày đầu tiên bắt đầu đợt nhận phòng ({formatDate(checkInStart)})</strong>.
          </Alert>
        )}
        {dayWithinAllowedLate && (
          <Alert type="info" title="Within the allowed late check-in">
            Ngày bạn chọn ({formatDate(day)}) nằm trong khung gia hạn nhận phòng muộn cho phép (tối đa đến {formatDate(latestAllowed)}). Khi đến nhận phòng và làm biên bản kiểm kê + chốt công tơ đúng hạn này, điện nước sẽ được ghi nhận tính từ thời điểm biên bản Final của bạn. Lưu ý: nếu bạn đến muộn quá hạn cho phép, hệ thống sẽ tính điện nước từ ngày đầu tiên nhận phòng ({formatDate(checkInStart)}).
          </Alert>
        )}
        {reqExceedsAllowed ? (
          <Alert type="warning" title="Warning: later than the system allows">
            Ngày nhận phòng muộn {r?.deadline ? 'được duyệt' : 'bạn xin'} ({formatDate(reqTargetDay)}) vượt quá khung gia hạn tối đa của hệ thống ({formatDate(latestAllowed)}). Bạn vẫn được cấp mã cửa và làm biên bản kiểm kê tài sản phòng khi đến KTX, tuy nhiên bạn sẽ chịu thiệt phần điện nước: <strong>hệ thống sẽ tính tiền điện nước từ ngày đầu tiên bắt đầu nhận phòng ({formatDate(checkInStart)})</strong>.
          </Alert>
        ) : reqIsLate ? (
          <Alert type="info" title="Utility on a late check-in">
            Bạn đăng ký nhận phòng muộn sau ngày kết thúc nhận phòng chuẩn ({formatDate(checkInEnd)}). Nếu bạn đến nhận phòng và nộp biên bản kiểm kê cùng chỉ số công tơ đúng hạn gia hạn ({formatDate(reqTargetDay)}), điện nước sẽ tính từ thời điểm bạn hoàn tất kiểm kê. Nếu bạn đến trễ hơn thời gian hệ thống cho phép ({formatDate(latestAllowed)}), bạn sẽ chịu thiệt vì hệ thống sẽ lấy mốc tính điện nước từ ngày đầu tiên nhận phòng ({formatDate(checkInStart)}).
          </Alert>
        ) : (
          <Card padding="lg" className="flex flex-col gap-2">
            <h3 className="text-base font-semibold text-fg">{t('Check-in and utility rules')}</h3>
            <p className="text-sm leading-relaxed text-fg-secondary">
              {checkInStart && checkInEnd
                ? `Đợt nhận phòng chuẩn: ${formatDate(checkInStart)} – ${formatDate(checkInEnd)}${latestAllowed ? ` · Gia hạn tối đa: ${formatDate(latestAllowed)}` : ''}.`
                : t('Cannot arrive by {date}? Ask for a late check-in with a document that explains why.', { date: formatDate(d.checkInEnd) })}
            </p>
            {r?.status === 'Approved' && <Note>{t('Your balance deadline and your arrival move to the end of that day.')}</Note>}
          </Card>
        )}
      </div>
    </div>
  )
}

/** Compact Check-in status widget placed on the top-right of the page header so it never stretches the vertical layout. */
export function CheckInHeaderWidget({ checkIn }) {
  if (!checkIn) return null
  const done = Boolean(checkIn.checkedInAt)
  return (
    <Tooltip
      touch
      side="bottom"
      align="end"
      title={t('Check-in')}
      label={
        done ? (
          <span>{t('Checked in')}: {formatDate(checkIn.checkedInAt)}</span>
        ) : (
          <div className="flex max-w-68 flex-col gap-1.5 pt-1">
            <div className="flex items-center gap-2 tabular">
              <Calendar size={14} aria-hidden="true" className="shrink-0 text-orange-200" />
              <span>{t('Window')}: {formatDateRange(checkIn.start, checkIn.end)}</span>
            </div>
            {checkIn.deskHours && (
              <div className="flex items-center gap-2">
                <Clock size={14} aria-hidden="true" className="shrink-0 text-orange-200" />
                <span>{t('Desk hours')}: {checkIn.deskHours}</span>
              </div>
            )}
            {checkIn.location && (
              <div className="flex items-center gap-2">
                <MapPin size={14} aria-hidden="true" className="shrink-0 text-orange-200" />
                <span>{t('Where')}: {tr(checkIn.location)}</span>
              </div>
            )}
            <p className="border-t border-white/15 pt-1.5 text-white/85">
              {t('Open the CampusStay Android app to show your check-in QR pass.')}
            </p>
          </div>
        )
      }
    >
      <div
        tabIndex={0}
        className="flex cursor-help items-center gap-3 rounded-xl border border-line bg-surface px-3.5 py-2 text-sm outline-none transition-colors hover:border-line-strong focus-visible:ring-2 focus-visible:ring-focus"
      >
        <span className="flex size-8 shrink-0 items-center justify-center rounded-lg bg-brand-subtle text-fg-brand">
          {done ? <Calendar size={16} aria-hidden="true" /> : <QrCode size={16} aria-hidden="true" />}
        </span>
        <div className="flex min-w-0 flex-col">
          <div className="flex items-center gap-1.5">
            <span className="font-semibold text-fg">{t('Check-in')}</span>
            <span className="text-fg-tertiary">·</span>
            <span className="font-medium text-fg-brand tabular">
              {done ? formatDate(checkIn.checkedInAt) : formatDateRange(checkIn.start, checkIn.end)}
            </span>
          </div>
          {!done && checkIn.location && (
            <span className="truncate text-sm text-fg-secondary">
              {tr(checkIn.location)} · {t('Bring your QR pass')}
            </span>
          )}
        </div>
      </div>
    </Tooltip>
  )
}

export function RoomQuickLinksCard({ rulesUrl }) {
  return (
    <Card padding="sm" className="flex shrink-0 flex-col divide-y divide-line px-4">
      {rulesUrl && (
        <MoreLink icon={Bed} href={rulesUrl}>
          Dormitory rules
        </MoreLink>
      )}
      <MoreLink icon={Repeat} to="/student/requests/room-change/new">
        Request a room change for next term
      </MoreLink>
      <MoreLink icon={Users} to="/student/requests/swap/new">
        Swap next-term beds with another student
      </MoreLink>
    </Card>
  )
}
