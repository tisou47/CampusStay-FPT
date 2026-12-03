import { Link } from 'react-router'
import { SemesterProgress } from '@/components/ui/SemesterProgress'
import { Tooltip } from '@/components/ui/Tooltip'
import { MANAGER_STAGES, STAFF_STAGES } from '@/app/managerFlow'
import { termJourney } from '@/lib/termJourney'
import { t } from '@/i18n'
import { cx } from '@/lib/cx'

const STAGES = { manager: MANAGER_STAGES, staff: STAFF_STAGES }

/**
 * A role's stages as SemesterProgress steps: the Term's dates and where each stage is in time, what it is for and
 * its first screen. stateOf(i) says how the stage is drawn (by default where it is in time).
 */
export function stageSteps(STAGES_OF_ROLE, term, stateOf, notes) {
  const journey = termJourney(term, notes)
  return STAGES_OF_ROLE.map((st, i) => {
    const j = journey[i] ?? {}
    const time = j.state
    return {
      ...j,
      key: st.key,
      label: st.label,
      why: st.why,
      state: stateOf ? stateOf(i) : (time ?? 'todo'),
      time,
      live: time === 'current',
      link: st.screens?.[0] ? { to: st.screens[0].to, label: st.screens[0].label } : null,
    }
  })
}

/** The stage the Term is in now, as an index of the role's stages (-1 when there is no Term). */
const liveIndex = (term) => termJourney(term).findIndex((s) => s.state === 'current')

const badgeTone = {
  error: 'bg-error-bg text-error-fg',
  warning: 'bg-warning-bg text-warning-fg',
  info: 'bg-info-bg text-info-fg',
  success: 'bg-success-bg text-success-fg',
  neutral: 'bg-subtle text-fg-secondary',
}

/**
 * The current stage's screens as a row of chips on a role's home (Staff Today), each with what is still open there
 * when the page knows it. counts: { [screen path]: { label, tone, title } }; a screen without a count shows its name.
 */
export function StageWork({ role, term, counts = {}, className }) {
  const stage = STAGES[role]?.[liveIndex(term)]
  if (!stage) return null
  return (
    <div className={cx('flex flex-wrap items-center gap-x-2 gap-y-1.5', className)}>
      <span className="text-sm font-medium text-fg-secondary">{t('Work of this stage:')}</span>
      <ul className="contents">
        {stage.screens.map((sc) => {
          const c = counts[sc.to]
          return (
            <li key={sc.to}>
              <Tooltip label={c?.title ? `${t(sc.why)} ${c.title}` : t(sc.why)} delay={150} side="bottom">
                <Link
                  to={sc.to}
                  className="flex h-7 items-center gap-1.5 rounded-full border border-line bg-canvas pr-1 pl-3 text-sm text-fg transition-colors hover:border-primary hover:text-fg-brand focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-focus"
                >
                  {t(sc.label)}
                  {c ? (
                    <span className={cx('rounded-full px-1.5 text-xs leading-5 font-semibold whitespace-nowrap tabular', badgeTone[c.tone ?? 'neutral'])}>{c.label}</span>
                  ) : (
                    <span aria-hidden="true" className="w-2" />
                  )}
                </Link>
              </Tooltip>
            </li>
          )
        })}
      </ul>
    </div>
  )
}
