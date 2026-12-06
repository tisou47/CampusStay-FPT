# Self-service check-out, damage and debt — design

Date: 2026-12-06. Source: batch 1 of the workflow audit (workflows 11 Check-out, damage, refunds and 10 Utility,
`docs/superpowers/handoffs/2026-12-06-workflow-audit-batches-handoff.md`), then a design discussion with the user
(product owner). Every rule below marked "decided" was decided by the user; "my call" marks what the designer chose.

## Intent
Check-in and check-out are self-service on the students' mobile app. A student may skip the check-out and move out at
any time; the system must still settle them fairly. There is no desk: Staff only go to a Room when the reports cannot
be trusted. No student can refuse any payment. Debts block a student's future requests.

## Goals
- G1. A leaver is settled whether or not they do the check-out: Utility since the last closed reading, damage, unpaid
  Invoices, minus the Utility Deposit held.
- G2. Utility is charged exactly once per person and period, with one calculation (`UtilitySplit`, time-proportional,
  every Term, cut at `bil_meter_cut`). Fixes audit bugs B5 (TC-BIL-629) and B1 (TC-BIL-630).
- G3. Damage is charged only when an item got worse, from the most trustworthy report available.
- G4. A mover (room change or swap to another Room for the next Term) checks out of the old Room like a leaver, but
  keeps the Utility Deposit.
- G5. Debt blocks applying, room changes and swaps; Managers see debtors before issuing next-Term fees.

## Non-goals
- No change to the monthly meter close itself (Staff enter or import readings per Room, the close splits by time and
  issues UTILITY Invoices; it works). Only its interplay with check-out settlement changes.
- No OCR of meter photos. No new payment channel.
- Termination flow changes only as far as its check-out uses the same self-service path.

## Anti-goals
- A desk step that blocks the settlement (Staff "Confirm check-out"). PR #124 has one; it goes.
- Any button for a student to agree, dispute or decline a charge (already removed by PR #124; keep removed).
- Charging Utility twice, or never, for any period of any resident.

## Terms and milestones (decided)
- **Check-out deadline** (`checkOutBy`, the previous Term's date in the next Term's renewal, `TermCatalog.Renewal`):
  the last day by which leavers and movers must have checked out.
- **Check-out window**: from the next-Term fee deadline (`feesDueAt`) to the check-out deadline. Only then is it
  known who leaves, moves or continues.
- **Check-in**: from `checkInStart` to `checkInEnd` of the new Term; a late check-in extends one student's deadline.
  `checkInStart` may equal the check-out deadline (already enforced by `TermTimelines`: check-in starts on or after
  the previous Term's check-out deadline).
- New Term validation (my call): the next-Term fee deadline must be before the previous Term's check-out deadline,
  else the window is empty.

## Who is who at the turnover
- **Continuing resident**: next-Term Allocation on the same Bed. Nothing changes (Allocation ends TERM_END at the code
  release, as today).
- **Mover**: next-Term Allocation in another Room (from a room change or swap). Checks out of the old Room.
- **Leaver**: no next-Term Allocation. Checks out and leaves the dormitory.
- **Terminated** (mid-Term termination): uses the same self-service check-out any time before the move-out date; if
  they do not, their Allocation ends on the move-out date (decided). Settled at check-out; Staff may flag the report
  for N days (new parameter, Admin, default 7) instead of until `checkInEnd`; the refund is released when those days
  pass unflagged; damage found later stays with the roommates who continue, as in R7 (decided).

## Rules

### R1. Self-service check-out (decided)
On the app, in the check-out window (termination: before the move-out date), the student submits one report: a photo
and a typed reading of the electricity and water meters, and the condition of each furniture item (with photos as
`checkout.photos_required` says). No Staff step. On submit:
- Meter readings are refused only when lower than the last **closed** reading or a Staff reading of the Room, or far
  above it (my call). A reading lower than a roommate's check-out reading is accepted and both reports are flagged for
  Staff (R5/R6): one wrong report must not stop the roommates from checking out. (Today every check-out reading becomes
  a `bil_meter_cut` and the next one is checked against it.)
- The Allocation ends (`end_reason = CHECK_OUT`), `ResidentLeftRoom` is published (door code rotation), and the
  settlement runs (R4).
- Typed readings (my call): the student types the numbers and adds the photos; Staff read the photos only when they
  flag the report (R6). PR #124 has the student send photos only and Staff type the numbers: that needs a desk.

### R2. No check-out (decided)
A leaver, mover or terminated student who has not checked out by the deadline (check-out deadline; termination:
move-out date) has their Allocation ended by a job at the end of that day (my call: 23:59 campus time, `ended_at` =
that instant), `end_reason` new value `NO_CHECK_OUT` (my call), `ResidentLeftRoom` published.
- Utility: no reading is needed. The monthly close splits the Room by time lived, so their share runs to the deadline.
- Damage: from, in order of trust, (1) the next Term's check-in report of the Room, (2) Staff's record when the whole
  Room left (R5), (3) the check-out reports of their roommates. If none exists, no damage is charged (decided:
  accepted loss).
- Their Utility shares after the stay ended this way are not issued as UTILITY Invoices by the close (my call): they
  wait for the settlement and are taken from the Utility Deposit there, so they never fall OVERDUE or start
  `UtilityDebtService` warnings while the deposit is still held.
- They are settled once, when both the Utility (the close of the deadline's month) and the damage source are known
  (or `checkInEnd` passed with none).

### R3. Utility at check-out (decided)
- The share is computed from the **last closed reading** of the Room (not "the first of the month") to the student's
  check-out reading, with `UtilitySplit` over `RoomStays` (every Term, time-proportional, segments at
  `bil_meter_cut`), exactly as the monthly close. The free allowance applies per person, prorated by time lived
  (already so).
- Exactly once: a period share settled at check-out is skipped by the close (`settled`, already there); a share the
  close billed before the settlement is not charged again by the settlement.
- Example of why "last closed reading": check-out on 2 January before December is closed; December and the first
  days of January are both in the settlement.

### R4. Settlement and refund (decided)
- Amount = Utility (R3) + damage (R7) + unpaid UTILITY/DAMAGE Invoices of the stay − Utility Deposit held (as
  `CheckOutSettlements.compute` today).
- Deficit: a DAMAGE Invoice "Check-out balance" is issued at once (as today).
- Surplus: a CHECK_OUT refund is created with a statement of every line and its source (which report, which reading),
  and is **payable only after a release day** (my call for the mechanism: a `hold_until` on the refund): the latest of
  `checkInEnd`, the extended deadline of any approved late check-in into that Room, and the end of an open
  verification of this student's report (R6). Damage found before the release day is netted against the refund;
  after it, it becomes a DAMAGE Invoice.
- Mover (decided): the settlement is damage only, as a DAMAGE Invoice; no Utility line (the close bills both Rooms by
  time) and the Utility Deposit carries over to the new Room. No refund.
- A settled student can still receive a later DAMAGE Invoice from a next-Term check-in report (R7). Settlements are
  never final for damage.

### R5. Staff work at the turnover (decided)
Staff go to a Room only when:
- every resident of the Room leaves or moves (nobody continues): Staff record furniture and meters; or
- the check-out reports of the same Room disagree a lot (meters not consistent with time order, or furniture
  conditions differ): the system shows them side by side, Staff decide whether to verify (R6).
Staff's record of a Room counts as the verification (R6) of every check-out report of that Room it contradicts:
those students are recomputed (my call). Staff have from the check-out deadline to `checkInEnd`. Past `checkInEnd` without Staff's record, the students'
reports are used as they are (decided: the dormitory's loss).

### R6. "Needs verification" (decided)
- Staff may flag any check-out report until `checkInEnd`. The student sees the flag on their report.
- A flagged report is replaced by Staff's own record of the Room (like a report on the student's behalf), and the
  settlement is recomputed from it.
- Not flagged by `checkInEnd`: the student's report is final.
- Correction is by difference (my call): the student's own lines are recomputed and the difference becomes a DAMAGE
  Invoice or a smaller refund (or a refund of what they overpaid). Issued Invoices are never edited
  (`tr_invoice_fixed`); roommates' Utility already closed is not reopened. The monthly close does not wait.
- A verification must be done within a limit from the flag (new parameter, default 1 month, Admin), so the Utility of
  the month is not held up.

### R7. Damage (decided)
- Only an item that got worse is charged: from the condition at the student's check-in (their check-in report, else
  the previous leaver's check-out report or Staff's preparation record) to the condition at check-out. Already so in
  `CheckOutCharges` ("only what got worse").
- Worse by more than one step (Worn → Damaged) charges only the difference of the loss percentages (my call, from the
  `conditionLoss` table).
- An item repaired by Maintenance during the stay resets its baseline to Good (`FurnitureRepairLogged`).
- An item that was already damaged at check-in and is unchanged at check-out is not charged.
- Personal item (tied to a Bed): charged to that Bed's occupant only.
- Shared item: split evenly among **everyone who held a Bed in that Room in that Term**, including those who checked
  out early or were terminated (decided).
- Check-in reports (decided, one rule): damage a check-in report finds, worse than the Room's last record (a
  check-out report, Staff's preparation record or an earlier check-in report), is charged to **everyone who lived in
  the Room from that last record until the reporter moved in**: the previous Term's leavers and movers, residents who
  continue, and students of the new Term who checked in earlier, whether or not they made their own check-in report.
  Example: A checks in and reports all Good (Staff's preparation also Good); B checks in later in the check-in period
  and reports a damaged item: A pays (split among all the A's). Personal item: the occupants of that Bed in that time;
  a personal item of a Bed that was empty then counts as shared (my call).
- Charged only after Staff's verification of the check-in report (my call): the earlier residents cannot refuse a
  charge, and a large difference already sends Staff to the Room (R8).
- When nobody checks into a Room where residents continue, a leaver's "Good" stands and the continuing residents carry
  the item; it is charged at their own check-out (decided).
- Each damage is charged once against its baseline: a second check-out report of the same item in the same state does
  not charge it again (my call: the latest charged condition becomes the baseline).

### R8. Check-in verification (decided)
- Each check-in report is compared with the previous report of the Room (as today: Matched / Minor / Major).
- A large meter or furniture difference: Staff set a visit. The visit date is set automatically to the flag + N days
  (`handover.visit_within_days`, default 3; time of day: my call, the start of visit hours), may be moved, and must be
  done within the 1-month limit of R6.
- Maintenance charges (decided; none exist today): a Maintenance Request on a furniture item is charged only when the
  student damaged the item. Damage the dormitory already had at the student's check-in is free. Whether it was there
  is read from the student's own check-in report; a student who made none is held to Staff's preparation record or the
  previous leaver's check-out report, whatever the Room really looked like. Shared item: split among the Room's
  residents since that record; personal item: its Bed's occupant. Price (my call): the furniture price × loss table of
  check-out damage. Staff confirm the cause when resolving the request, with the record shown beside it. Wear by age is
  the dormitory's: Maintenance replaces the item free of charge (decided).

### R9. Late check-in (decided)
- One request per student per Term (already so).
- Approved = the deadline becomes `checkInEnd` + N days, N = `late_check_in.max_days` (Admin, default 7). Neither
  Staff nor the student choose the date any more.

### R10. Debt (decided)
- Debt = any Invoice of the student in OVERDUE (all types, including check-out balances and later DAMAGE Invoices). An
  Invoice awaiting a claim's confirmation is not debt (my call).
- Hard block, always on (decided "chặn cứng"; my call: the per-Term eligibility key and the
  `blockChangesWhenOverdue` switch no longer turn it off): submitting an Application, a room change, a swap. The
  assignment engine keeps skipping debtors (`EngineFactory`).
- Before next-Term fees (decided): the pay-by date of debts is one date for everyone, the next-Term fee deadline
  minus one month (new parameter, default 1 month; fees due 03/12 → debts paid by 03/11). My call: from N days before
  that date (new parameter, default 14) continuing residents with debt are marked for Managers, who may send them a
  reminder. At the fee issue the Manager's preview (`NextTermFeeService.preview`) shows who still owes past the pay-by
  date, and the Manager, per student, issues the fee or ends the next-Term stay (`Stays.cancel`, reason `DEBT`, my call). The system only marks;
  the Manager decides. The bulk issue still includes a marked debtor unless a Manager ended their stay first (my call:
  a mark, not a new state in the fee flow).

## Approaches (decided: A)
- **A, chosen:** a new branch from `main`; cherry-pick PR #124's single commit (keeps DuyQuang1210 as its author),
  resolve conflicts with #121–#126, renumber its migrations (V185 is taken on `main`), then build the rules above on
  top. Close #124 with a link to the new PR (outward action: ask the user first).
- B, rejected: rebase #124 itself onto `main`. Mixes its desk confirmation (to be removed) with all the new work in one
  hard-to-review PR and rewrites the teammate's branch.
- C, rejected: ignore #124. Throws away the working mobile/web photo screens.

## Delivery (my call: one PR per step, in order)
1. B5/B1: check-out Utility with `UtilitySplit` from the last closed reading; drop the Term filter of
   `DeskService.residents` (TC-BIL-629/630 go green). Branch `fix/audit-w11-w10-checkout-utility`.
2. Self-service check-out: PR #124's commit, then R1, R2, R4 (refund hold), R5, R6. Remove the desk confirmation.
3. Movers: R4 mover rule; the old Room's Allocation ends at check-out or by R2 instead of at the code release.
4. Damage: R7 (next-Term check-in report charges the previous occupants, once-only baseline, step difference), R8
   (automatic visit date, limit), Maintenance charge for a skipped check-in report.
5. Debt: R10.
6. Late check-in: R9.
Each: TDD (red test first, ids `TC-<CODE>-NNN`, next free from the handoff, re-checked by grep), `mvn -o verify`,
`npm run build` when web changes, mobile tests when mobile changes, assistant guide updated when a student flow
changes, demo stages reset locally after a migration that touches demo tables. Merge only with the user's approval.

## Constraints
Repo rules (`CLAUDE.md`, `backend/CLAUDE.md`): next Flyway number is V186 (but PR #124 brings two migrations: renumber
them first), no edits to applied migrations, no hard-coded business values (new values are `cfg_parameter`s), every
new user-facing error has its Vietnamese line, no secrets, no real people's data, production read-only.

## Left to the builder
Table and column names, endpoint shapes (record them in `tools/postman/api-contract.md`), screen layout, job
schedule, notification texts, how the side-by-side comparison of R5 is shown.

## Open
Nothing. The calls marked "my call" are the designer's; the user checks them when reading.
