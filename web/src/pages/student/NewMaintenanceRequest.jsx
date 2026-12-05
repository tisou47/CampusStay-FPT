import { useEffect, useRef, useState } from 'react'
import { PHOTO_ACCEPT, PHOTO_MAX_MB, photoProblem } from '@/lib/uploads'
import { useNavigate } from 'react-router'
import { Check, KeyRound, Upload, X } from 'lucide-react'
import { api } from '@/api/endpoints'
import { useMutation, useQuery } from '@/api/hooks'
import { useToast } from '@/app/toast'
import { allowLeave, useUnsavedChanges } from '@/app/unsaved'
import { Button } from '@/components/ui/Button'
import { Radio } from '@/components/ui/Choice'
import { Alert, Card, StepIndicator } from '@/components/ui/Display'
import { EmptyBlock } from '@/components/ui/States'
import { Field, Input, Select, StaticField, Textarea } from '@/components/ui/Field'
import { StudentPage } from './shared'
import { useMyAllocation } from './swap'
import { t, tr } from '@/i18n'
import { formatNumber } from '@/lib/format'
import { typeName } from '@/lib/furniture'

// SCR-MNT-02 New Maintenance Request (Figma 41:1719)
// GET /maintenance-requests/options → { categories, locations, locationGroups: [{ name, inRoom, locations }],
//   furniture: [{ id, assetCode, type, typeVi, categories, location }] }: an item is listed only under its categories
//   (V197: Electrical → fan, fridge, water heater …) and choosing it fills in where it stands.
// POST /maintenance-requests (multipart) title, description, category, location, urgency, staffMayEnter, furnitureItemId,
//   photos[] → { id }
const MAX_DESCRIPTION = 2000
const MAX_PHOTOS = 5
const nextSteps = ['Submitted', 'Assigned to staff', 'In progress', 'Resolved', 'You confirm the fix']

// Fallback mapping before a running dev server restarts after V197, matching mnt_category_furniture seed rows.
const FALLBACK_CATEGORIES_BY_PREFIX = {
  FAN: ['Electrical', 'Other'],
  FRG: ['Electrical', 'Other'],
  WH: ['Electrical', 'Plumbing', 'Other'],
  AC: ['Air conditioning', 'Other'],
  BED: ['Furniture', 'Other'],
  WRD: ['Furniture', 'Other'],
  DESK: ['Furniture', 'Other'],
}
const FALLBACK_LOCATION_BY_PREFIX = { WH: 'Bathroom' }
const NO_FURNITURE_CATEGORIES = new Set(['Internet', 'Cleaning'])

function itemCategories(f) {
  if (Array.isArray(f.categories)) return f.categories
  const prefix = String(f.assetCode ?? '').split('-')[0]
  return FALLBACK_CATEGORIES_BY_PREFIX[prefix] ?? ['Other']
}

function itemLocation(f, availableLocations) {
  if (f.location) return f.location
  const prefix = String(f.assetCode ?? '').split('-')[0]
  const loc = FALLBACK_LOCATION_BY_PREFIX[prefix]
  if (loc && (!availableLocations?.length || availableLocations.includes(loc))) return loc
  if (availableLocations?.includes('Sleeping and study area')) return 'Sleeping and study area'
  if (availableLocations?.includes('Room')) return 'Room'
  return availableLocations?.[0] ?? ''
}

export default function NewMaintenanceRequest() {
  const navigate = useNavigate()
  const { notify } = useToast()
  const fileInput = useRef(null)
  const options = useQuery(['maintenance-options'], ({ signal }) => api.maintenance.options({ for: 'student' }, { signal }))
  const allocation = useMyAllocation()
  const a = allocation.data?.allocation
  const [form, setForm] = useState({ category: '', location: '', furniture: '', title: '', description: '', urgency: 'Normal', entry: true })
  const [photos, setPhotos] = useState([]) // { file, url }
  const [touched, setTouched] = useState(false)
  // Anything typed or a photo added asks before leaving the page or switching the language.
  useUnsavedChanges(Boolean(form.category || form.location || form.furniture || form.title.trim() || form.description.trim() || photos.length))
  const set = (key) => (e) => setForm((f) => ({ ...f, [key]: e.target.value }))
  const allFurniture = options.data?.furniture ?? []
  const availableLocations = options.data?.locations ?? []
  // The Room's items the chosen category is about (none before a category is chosen, none for Internet or Cleaning).
  const furniture = form.category ? allFurniture.filter((f) => itemCategories(f).includes(form.category)) : []
  const item = allFurniture.find((f) => f.id === form.furniture)
  const itemLoc = item ? itemLocation(item, availableLocations) : null
  // Older servers send no groups: one plain list then.
  const locationGroups = options.data?.locationGroups?.length ? options.data.locationGroups : [{ name: null, locations: availableLocations }]
  const chooseCategory = (e) => {
    const category = e.target.value
    // An item of another category no longer fits: drop it (and the location it filled in).
    setForm((f) => {
      const kept = allFurniture.find((x) => x.id === f.furniture && itemCategories(x).includes(category))
      return { ...f, category, furniture: kept ? f.furniture : '', location: kept || !f.furniture ? f.location : '' }
    })
  }
  const chooseItem = (e) => {
    const id = e.target.value
    const picked = allFurniture.find((x) => x.id === id)
    setForm((f) => ({ ...f, furniture: id, location: picked ? itemLocation(picked, availableLocations) : f.location }))
  }
  const titleError = touched && !form.title.trim() ? t('Enter a short title.') : undefined
  const descriptionError = touched && !form.description.trim() ? t('Describe the problem.') : undefined
  // The lists could not load: say so on the field instead of leaving an empty dropdown.
  const categoryError = options.error ? t('Could not load this data') : touched && !form.category ? t('Choose a category.') : undefined
  const locationError = touched && !form.location ? t('Choose where the problem is.') : undefined

  const shown = useRef(photos)
  shown.current = photos
  useEffect(() => () => shown.current.forEach((p) => URL.revokeObjectURL(p.url)), [])

  const addPhotos = (e) => {
    const picked = Array.from(e.target.files ?? [])
    const refused = picked.filter((file) => photoProblem(file))
    if (refused.length) notify({ type: 'warning', title: 'Some photos were not added', message: refused.map((file) => photoProblem(file) === 'size' ? t('{name} is larger than {n} MB. Take a smaller photo.', { name: file.name, n: PHOTO_MAX_MB }) : t('{name} is not a JPEG or PNG photo.', { name: file.name })).join(' ') })
    const files = picked.filter((file) => !photoProblem(file))
    setPhotos((list) => [...list, ...files.map((file) => ({ file, url: URL.createObjectURL(file) }))].slice(0, MAX_PHOTOS))
    e.target.value = ''
  }

  const submit = useMutation(
    () => {
      const data = new FormData()
      data.set('title', form.title.trim())
      data.set('description', form.description.trim())
      data.set('category', form.category)
      data.set('location', form.location)
      data.set('urgency', form.urgency)
      data.set('staffMayEnter', String(form.entry))
      if (form.furniture) data.set('furnitureItemId', form.furniture)
      photos.forEach((p) => data.append('photos', p.file))
      return api.maintenance.create(data)
    },
    {
      invalidates: ['requests', 'home'],
      onSuccess: (result) => {
        notify({ title: 'Request submitted', message: t('{id} was sent to the maintenance staff.', { id: result?.id ?? t('Your request') }) })
        allowLeave()
        navigate('/student/requests')
      },
      onError: () => {},
    },
  )

  const onSubmit = () => {
    setTouched(true)
    if (!form.title.trim() || !form.description.trim() || !form.category || !form.location) return
    submit.run()
  }

  // A student who has not moved in yet cannot report a problem (the API refuses it): say so before the form (QA B29).
  if (a && !a.residentSince) {
    return (
      <StudentPage breadcrumb={[{ label: 'Requests', to: '/student/requests' }, { label: 'New maintenance request' }]} title="New maintenance request">
        <Card padding="lg">
          <EmptyBlock icon={KeyRound} title="You can report a problem once you have checked in to your Room." action={<Button to="/student/room">View My room</Button>}>
            Maintenance requests are for the room you live in.
          </EmptyBlock>
        </Card>
      </StudentPage>
    )
  }

  return (
    <StudentPage breadcrumb={[{ label: 'Requests', to: '/student/requests' }, { label: 'New maintenance request' }]} title="New maintenance request">
      <div className="flex flex-col gap-3 lg:min-h-0 lg:flex-1 lg:flex-row lg:items-stretch lg:gap-6">
        <Card padding="lg" className="flex min-h-0 min-w-0 flex-1 flex-col gap-4">
          <div className="flex flex-col gap-4">
            {submit.error && (
              <Alert type="error" title="Could not submit the request">
                {submit.error.message}
              </Alert>
            )}
            {!a && allocation.data && (
              <Alert type="warning" title="You have no room this term">
                Maintenance requests are for the room you live in.
              </Alert>
            )}
            <Field label="Location" helper="Filled in from your allocation.">
              <StaticField size="lg" className="text-fg-disabled">
                {a ? [t('{room} · Bed {bed}', { room: a.room, bed: a.bed }), a.blockLabel ? tr(a.blockLabel) : t('Block {code}', { code: a.block }), a.floor != null && t('Floor {n}', { n: a.floor })].filter(Boolean).join(' · ') : '—'}
              </StaticField>
            </Field>
            <div className="flex flex-col gap-3 lg:flex-row lg:items-start lg:gap-4">
              <Field label="Category" required className="flex-1" error={categoryError}>
                {(id) => (
                  <Select
                    id={id}
                    size="lg"
                    value={form.category}
                    onChange={chooseCategory}
                    invalid={Boolean(categoryError)}
                    options={[{ value: '', label: 'Choose…', disabled: true }, ...(options.data?.categories ?? [])]}
                  />
                )}
              </Field>
              <Field
                label="Where is the problem?"
                required
                className="flex-1"
                error={locationError}
                helper={item ? t('Filled in from the item: {place}.', { place: tr(itemLoc) }) : t('In your Room or outside it (corridor, common area).')}
              >
                {(id) => (
                  <Select id={id} size="lg" value={form.location} onChange={set('location')} invalid={Boolean(locationError)} disabled={Boolean(item)}>
                    <option value="" disabled>
                      {t('Choose…')}
                    </option>
                    {locationGroups.map((g) =>
                      g.name ? (
                        <optgroup key={g.name} label={t(g.name)}>
                          {g.locations.map((l) => (
                            <option key={l} value={l}>
                              {tr(l)}
                            </option>
                          ))}
                        </optgroup>
                      ) : (
                        g.locations.map((l) => (
                          <option key={l} value={l}>
                            {tr(l)}
                          </option>
                        ))
                      ),
                    )}
                  </Select>
                )}
              </Field>
            </div>
            <Field
              label="Furniture item"
              helper={
                !a
                  ? t('You need an active room allocation in this term to choose room furniture.')
                  : !form.category
                    ? t('Choose a category first to filter the matching items in your Room (e.g. Electrical → fan, fridge, water heater; Furniture → bed, wardrobe, desk).')
                    : NO_FURNITURE_CATEGORIES.has(form.category)
                      ? t('This category is not tied to a specific furniture item.')
                      : furniture.length === 0
                        ? t('Your Room has no registered item under {category}; submit as a general {category} issue.', { category: tr(form.category).toLowerCase() })
                        : t('Optional: the item of your Room this {category} problem is about.', { category: tr(form.category).toLowerCase() })
              }
            >
              {(id) =>
                furniture.length > 0 ? (
                  <Select
                    id={id}
                    size="lg"
                    value={form.furniture}
                    onChange={chooseItem}
                    options={[{ value: '', label: 'Not about a furniture item' }, ...furniture.map((f) => ({ value: f.id, label: `${typeName(f)} · ${f.assetCode}` }))]}
                  />
                ) : (
                  <Select
                    id={id}
                    size="lg"
                    value=""
                    disabled
                    options={[
                      {
                        value: '',
                        label: !a
                          ? t('No room in this term')
                          : !form.category
                            ? t('Choose a category first…')
                            : NO_FURNITURE_CATEGORIES.has(form.category)
                              ? t('Not applicable for this category')
                              : t('No item of this category in your Room'),
                      },
                    ]}
                  />
                )
              }
            </Field>
            <Field label="Title" required error={titleError}>
              {(id) => <Input id={id} size="lg" value={form.title} onChange={set('title')} invalid={Boolean(titleError)} maxLength={120} placeholder="e.g. Shower drain is blocked" />}
            </Field>
            <Field label="Description" required error={descriptionError} helper={t('{n} / {max} characters', { n: formatNumber(form.description.length), max: formatNumber(MAX_DESCRIPTION) })}>
              {(id) => <Textarea id={id} size="lg" rows={3} value={form.description} onChange={set('description')} invalid={Boolean(descriptionError)} maxLength={MAX_DESCRIPTION} />}
            </Field>

            <fieldset className="flex flex-col gap-2">
              <legend className="mb-2 text-base font-medium text-fg">{t('How urgent is it?')}</legend>
              <div className="flex flex-col gap-3 lg:flex-row lg:items-start lg:gap-6">
                <Radio name="urgency" label="Normal" checked={form.urgency === 'Normal'} onChange={() => setForm((f) => ({ ...f, urgency: 'Normal' }))} />
                <Radio name="urgency" label="Urgent: water leak, no power, safety risk" checked={form.urgency === 'Urgent'} onChange={() => setForm((f) => ({ ...f, urgency: 'Urgent' }))} />
              </div>
              <p className="text-sm text-fg-tertiary">{t('The priority follows the maintenance levels of the dormitory.')}</p>
            </fieldset>

            <div className="flex flex-col gap-2">
              <p className="text-base font-medium text-fg">{t('Photos (optional, up to {n})', { n: MAX_PHOTOS })}</p>
              <div className="flex items-start gap-3">
                {photos.map((p) => (
                  // The remove mark is always shown (a phone has no hover), in the corner so the photo stays visible.
                  <button
                    key={p.url}
                    type="button"
                    title={t('Remove {name}', { name: p.file.name })}
                    aria-label={t('Remove {name}', { name: p.file.name })}
                    onClick={() => {
                      URL.revokeObjectURL(p.url)
                      setPhotos((list) => list.filter((x) => x !== p))
                    }}
                    className="group relative size-20 overflow-hidden rounded-md border border-line bg-subtle"
                  >
                    <img src={p.url} alt="" className="size-full object-cover" />
                    <span className="absolute top-1 right-1 flex size-6 items-center justify-center rounded-full bg-fg/70 text-fg-on-brand transition-colors group-hover:bg-error">
                      <X size={14} aria-hidden="true" />
                    </span>
                  </button>
                ))}
                {photos.length < MAX_PHOTOS && (
                  <button
                    type="button"
                    onClick={() => fileInput.current?.click()}
                    className="flex size-20 flex-col items-center justify-center gap-1 rounded-md border border-dashed border-line-strong text-fg-secondary hover:border-primary hover:text-fg-brand"
                  >
                    <Upload size={20} aria-hidden="true" />
                    <span className="text-sm">{t('Add photo')}</span>
                  </button>
                )}
                <input ref={fileInput} type="file" accept={PHOTO_ACCEPT} multiple hidden onChange={addPhotos} />
              </div>
            </div>
          </div>

          <div className="flex shrink-0 justify-end gap-3">
            <Button size="lg" to="/student/requests">
              Cancel
            </Button>
            <Button variant="primary" size="lg" icon={Check} onClick={onSubmit} disabled={submit.pending || !a}>
              {submit.pending ? t('Submitting…') : t('Submit request')}
            </Button>
          </div>
        </Card>

        <div className="flex w-full shrink-0 flex-col gap-3 lg:w-90 lg:gap-4">
          <Alert type="error" title="Emergency?" className="shrink-0">
            {a?.block
              ? t('For fire, flooding or electrical danger, go to the {block} desk on Floor 1 right away. Do not wait for this form.', { block: a.blockLabel ? tr(a.blockLabel) : t('Block {code}', { code: a.block }) })
              : t('For fire, flooding or electrical danger, go to the desk on Floor 1 right away. Do not wait for this form.')}
          </Alert>
          <Card padding="lg" className="flex shrink-0 flex-col gap-3">
            <h2 className="text-h3 font-semibold text-fg">{t('What happens next')}</h2>
            <ol className="flex flex-col gap-3">
              {nextSteps.map((title, i) => (
                <li key={title} className="flex items-center gap-2">
                  <StepIndicator state={i === 0 ? 'current' : 'upcoming'} number={i + 1} />
                  <span className={i === 0 ? 'text-base font-medium text-fg' : 'text-base text-fg-tertiary'}>{t(title)}</span>
                </li>
              ))}
            </ol>
            <p className="text-sm text-fg-tertiary">{t('You get a notification at each step.')}</p>
          </Card>
        </div>
      </div>
    </StudentPage>
  )
}
