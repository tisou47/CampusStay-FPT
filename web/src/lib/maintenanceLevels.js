import { api } from '@/api/endpoints'
import { useQuery } from '@/api/hooks'
import { addTexts } from '@/i18n'

/*
 * Maintenance levels Admin configures (Admin › Maintenance levels): priority levels of a Maintenance Request and
 * severity levels of a checklist item. The API shows a level by its English name; this registers each level's
 * Vietnamese name as its translation, so t()/tx()/tr() and every Select or StatusTag show it, and gives its colour.
 * GET /maintenance-requests/levels → { priorities: [{ code, name, nameVi, tone, urgent, active }], severities: [same] }
 */

// Level tone (API) → StatusBadge variant.
const VARIANT = { Danger: 'overdue', Warning: 'pending', Info: 'assigned', Success: 'done', Neutral: 'neutral' }

let priorities = new Map()
let severities = new Map()

/** Remembers the levels and their Vietnamese names; safe to call on every render. */
export function rememberLevels(data) {
  if (!data) return
  const texts = {}
  for (const l of [...(data.priorities ?? []), ...(data.severities ?? [])]) texts[l.name] = l.nameVi
  addTexts(texts)
  priorities = new Map((data.priorities ?? []).map((l) => [l.name, l]))
  severities = new Map((data.severities ?? []).map((l) => [l.name, l]))
}

/** Loads the levels once per screen and registers them; returns the data (or undefined while loading). */
export function useMaintenanceLevels() {
  const query = useQuery(['maintenance-levels'], ({ signal }) => api.maintenance.levels(undefined, { signal }))
  rememberLevels(query.data)
  return query.data
}

/** The StatusBadge variant of a priority (its English name), or undefined for the default colour. */
export const priorityVariant = (name) => VARIANT[priorities.get(name)?.tone]

/** Whether a priority (its English name) counts as urgent; "High" while the levels are not loaded. */
export const isUrgentPriority = (name) => (priorities.size ? !!priorities.get(name)?.urgent : name === 'High')

/** The StatusBadge variant of a severity (its English name): the colour of the priority it gives. */
export const severityVariant = (name) => VARIANT[severities.get(name)?.tone]
