import { useNavigate } from 'react-router'
import { Card } from '@/components/ui/Display'
import { formatVnd } from '@/lib/format'
import { OptionCard, WizardActions, WizardLayout, isTwoBed, useWizard } from './wizard'
import { t } from '@/i18n'
import { typeName } from '@/lib/furniture'

// SCR-APP-01 Application Wizard – 2 Room preference (Figma 14:355)
// Room Type and Room Class (no stay length since spec 2026-12-05 R3). Roommate options (and the optional preference matching) live on the
// Roommate step, which appears for 2-bed Rooms.
export default function ApplyRoom() {
  const navigate = useNavigate()
  const wizard = useWizard()
  const { draft, setDraft, catalog, helpers } = wizard
  const roomTypes = catalog.data?.roomTypes ?? []
  const roomClasses = catalog.data?.roomClasses ?? []

  return (
    <WizardLayout
      wizard={wizard}
      stepKey="room"
      actions={<WizardActions backTo={wizard.prev('room')} onNext={() => navigate(wizard.next('room'))} nextDisabled={!draft.roomTypeId || !draft.roomClassId} />}
    >
      <Card padding="lg" className="flex shrink-0 flex-col gap-3">
        <div className="flex flex-col gap-0.5">
          <h2 className="text-h3 font-semibold text-fg">{t('Room type')}</h2>
          <p className="text-base text-fg-secondary">{t('Number of beds in the room. Prices are per bed for the whole term.')}</p>
        </div>
        <div className="flex flex-col gap-3 lg:flex-row lg:items-stretch lg:gap-4" role="radiogroup" aria-label={t('Room type')}>
          {roomTypes.map((rt) => {
            const from = helpers.fromPrice(rt.id)
            return (
              <OptionCard
                key={rt.id}
                name="roomType"
                value={rt.id}
                selected={draft.roomTypeId === rt.id}
                onSelect={(v) => setDraft({ roomTypeId: v })}
                title={rt.name}
                price={from != null ? t('from {price}', { price: formatVnd(from) }) : null}
                lines={[rt.description ?? (isTwoBed(rt) ? 'Name one roommate, or be matched automatically.' : 'Matched automatically by gender.')]}
              />
            )
          })}
        </div>
      </Card>

      <Card padding="lg" className="flex shrink-0 flex-col gap-3">
        <div className="flex flex-col gap-0.5">
          <h2 className="text-h3 font-semibold text-fg">{t('Room tier')}</h2>
          <p className="text-base text-fg-secondary">{t('Each room of a class has the furniture listed. The price is set for each room type and tier of the term.')}</p>
        </div>
        <div className="flex flex-col gap-3 lg:flex-row lg:items-stretch lg:gap-4" role="radiogroup" aria-label={t('Room tier')}>
          {roomClasses.map((c) => {
            const price = draft.roomTypeId ? helpers.termPrice(draft.roomTypeId, c.id) : null
            return (
              <OptionCard
                key={c.id}
                name="roomClass"
                value={c.id}
                selected={draft.roomClassId === c.id}
                onSelect={(v) => setDraft({ roomClassId: v })}
                title={c.name}
                price={price != null ? formatVnd(price) : 'Choose a Room Type'}
                lines={(c.furniture ?? []).map((l) => `${l.quantity} × ${typeName(l)}`)}
              />
            )
          })}
        </div>
      </Card>
    </WizardLayout>
  )
}
