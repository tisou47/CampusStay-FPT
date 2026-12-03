// Positions on the Term timeline of Admin › Demo data (spec "demo page redesign" §5.3): milestones spread by their
// time, never closer than a minimum gap so their labels stay readable, labels alternating between two rows.

const time = (m) => new Date(m.at).getTime()

/**
 * The milestones sorted by time, each with `leftPct` (0–100) and `row` (0 or 1). Two milestones closer than
 * `minGapPct` are pushed apart; when they cannot all fit, the gap shrinks to what fits.
 */
export function placeMilestones(milestones, minGapPct = 6) {
  const sorted = [...milestones].sort((a, b) => time(a) - time(b))
  if (sorted.length === 0) return []
  const first = time(sorted[0])
  const span = time(sorted.at(-1)) - first
  const gap = sorted.length > 1 ? Math.min(minGapPct, 100 / (sorted.length - 1)) : 0
  const pos = sorted.map((m) => (span > 0 ? ((time(m) - first) / span) * 100 : 0))
  for (let i = 1; i < pos.length; i++) pos[i] = Math.max(pos[i], pos[i - 1] + gap)
  pos[pos.length - 1] = Math.min(pos.at(-1), 100)
  for (let i = pos.length - 2; i >= 0; i--) pos[i] = Math.min(pos[i], pos[i + 1] - gap)
  return sorted.map((m, i) => ({ ...m, leftPct: Math.max(0, pos[i]), row: i % 2 }))
}

/** Where "now" falls on the placed timeline: between its two neighbours by time, 0 before the first, 100 after. */
export function nowPct(milestones, now) {
  const placed = milestones.length > 0 && milestones[0].leftPct != null ? milestones : placeMilestones(milestones)
  if (placed.length === 0) return 0
  const t = now.getTime()
  if (t <= time(placed[0])) return placed[0].leftPct
  const last = placed.at(-1)
  if (t >= time(last)) return placed.length > 1 ? 100 : last.leftPct
  for (let i = 1; i < placed.length; i++) {
    const a = placed[i - 1]
    const b = placed[i]
    if (t <= time(b)) {
      const share = (t - time(a)) / Math.max(1, time(b) - time(a))
      return a.leftPct + share * (b.leftPct - a.leftPct)
    }
  }
  return 100
}
