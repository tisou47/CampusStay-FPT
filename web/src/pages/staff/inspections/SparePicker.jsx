import { useEffect } from 'react'
import { PackageOpen } from 'lucide-react'
import { api } from '@/api/endpoints'
import { useQuery } from '@/api/hooks'
import { Checkbox } from '@/components/ui/Choice'
import { Select } from '@/components/ui/Field'
import { Tag } from '@/components/ui/Tag'
import { conditionName, typeName } from '@/lib/furniture'
import { t } from '@/i18n'

/** Damaged or Missing furniture may be replaced at once by a spare of its type from the Block store. */
export const canTakeSpare = (condition) => condition === 'Damaged' || condition === 'Missing'

/**
 * "Take a spare from the Block store" and, once ticked, the free items of the item's type in the store to choose
 * from: the chosen one moves into the Room (and the item's Bed) when the Room is saved, the item goes to the store
 * for its maintenance request.
 */
export function SparePicker({ run, room, item, value, onChange }) {
  const checked = Boolean(value?.restock)
  const query = useQuery(
    ['inspections', 'spares', run.id, room.room, item.id],
    ({ signal }) => api.inspections.spares(run.id, room.room, item.id, { signal }),
    { enabled: checked },
  )
  const spares = query.data?.items ?? []
  const chosen = spares.find((s) => String(s.id) === String(value?.spareId))

  // The first free spare (Good ones come first) is chosen until Staff pick another one.
  useEffect(() => {
    if (checked && spares.length > 0 && !chosen) {
      onChange({ restock: true, spareId: spares[0].id })
    }
  }, [checked, spares.length, chosen])

  return (
    <div className="flex flex-col gap-1.5">
      <Checkbox
        label="Take a spare from the Block store"
        checked={checked}
        onChange={(e) => onChange({ restock: e.target.checked, spareId: e.target.checked ? value?.spareId ?? null : null })}
      />
      {checked &&
        (query.loading && !query.data ? (
          <span className="text-xs text-fg-secondary">{t('Loading the Block store…')}</span>
        ) : query.error ? (
          <span className="text-xs text-error-fg">{t('Could not load the Block store.')}</span>
        ) : spares.length === 0 ? (
          <span className="max-w-72 text-xs text-warning-fg">
            {t('No free {type} in the Block store: a maintenance request will be created.', { type: item.name })}
          </span>
        ) : (
          <div className="flex flex-col gap-1">
            <Select
              size="sm"
              wrapperClassName="w-72"
              aria-label={t('Spare for {item}', { item: item.label })}
              value={value?.spareId ?? ''}
              onChange={(e) => onChange({ restock: true, spareId: e.target.value })}
            >
              {spares.map((s) => (
                <option key={s.id} value={s.id}>
                  {`${s.assetCode} · ${typeName(s)} · ${conditionName(s.condition, run.conditionLevels)}${s.note ? ` · ${s.note}` : ''}`}
                </option>
              ))}
            </Select>
            {chosen && (
              <span className="flex max-w-72 items-start gap-1 text-xs text-fg-secondary">
                <PackageOpen size={14} strokeWidth={1.5} aria-hidden="true" className="mt-0.5 shrink-0 text-fg-brand" />
                {t('{code} moves into the room when you save; {old} goes to the Block {block} store for repair.', {
                  code: chosen.assetCode,
                  old: item.assetCode,
                  block: chosen.block,
                })}
              </span>
            )}
          </div>
        ))}
    </div>
  )
}

/** Tags of an item replaced in this inspection (it went to the store) or of the spare that took its place. */
export function SpareTags({ item }) {
  if (item.replacedBy) {
    return <Tag tone="warning">{t('Replaced by {code}', { code: item.replacedBy })}</Tag>
  }
  if (item.replaces) {
    return <Tag tone="info">{t('From the store, replaces {code}', { code: item.replaces })}</Tag>
  }
  return null
}
