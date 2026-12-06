# Self-service check-out submit (PR 2a) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A leaving student checks out alone on the app: submitting the declaration (item conditions and photos, meter photos and typed readings) settles the check-out at once; no Staff confirmation. Refunds of check-outs wait for their release day.

**Architecture:** PR #124's commit (cherry-picked, migrations renumbered V186/V187) gives the photo flow. `DeskService.checkOut`'s body becomes a package-private `complete(...)` that the Staff endpoint (now "check out on the student's behalf") and `MyCheckOut.submitMyDeclaration` both call; `CheckOutFurnitureService.record`'s body likewise becomes `recordAs(...)`, fed with the student's own item reports. BIL refuses to approve or pay a CHECK_OUT refund before its release day, asked through a new BIL port that ASG implements.

**Tech Stack:** Spring Boot 4, JdbcClient, PostgreSQL, Flutter (mobile), React (web).

**Spec:** `docs/superpowers/specs/2026-12-06-self-service-check-out-design.md` (on `main` once PR 1 merges): R1, R4 (refund hold). Not here: R2 no-check-out job (PR 2b), R5/R6 Staff record and flags (PR 2c), movers (PR 3).

## Global Constraints
- Worktree `D:\Projects\CampusStay\ship-checkout`, branch `feat/self-service-check-out` (from `main` after PR 1; rebase on it once merged). Next migration V188. Test ids: next free TC-ASG-750, TC-BIL-633 (re-check by grep).
- New user-facing errors get their line in `i18n/messages_vi.txt`; new parameters are `cfg_parameter` rows (migration), never constants.
- Student flow change: update `resources/assistant/guide_en.md` and `guide_vi.md` (check-out section).
- Checks: `mvn -o verify` (backend), `npm run build` (web), `flutter test` in `mobile/` if Flutter is installed (else note it in the PR).

## Review Focus
1. A continuing resident or a mover (holds an ACTIVE next-Term Allocation) must not be able to self check-out: their next-Term Bed would be cancelled (audit D3). Refuse `NEXT_TERM_BED_HELD` until PR 3.
2. Submitting twice (double tap): the second gets `ALREADY_CHECKED_OUT`, one settlement only (row lock on the Allocation).
3. Submitting before the window opens (before the next Term's `feesDueAt`) is refused `CHECK_OUT_NOT_OPEN`; a student with an approved termination may submit any time before the move-out date.
4. A typed reading lower than the last closed monthly reading is refused; lower than a roommate's check-out reading is accepted.
5. A Manager approving or paying a CHECK_OUT refund before the release day gets `REFUND_ON_HOLD`; other refunds are unchanged.

---

### Task 1: Rebase on PR 1 and make the cherry-pick build

- [ ] **Step 1:** After PR 1 merges: `git fetch origin && git rebase origin/main` in the worktree. Resolve conflicts in `DeskService`/`CheckOutChargeStore` (PR 1 removed the resident count; keep that removal).
- [ ] **Step 2:** `mvn -o verify` in `backend/`; expected BUILD SUCCESS (PR #124's own tests included). Fix only what the rebase broke.
- [ ] **Step 3:** Commit any fix as `fix(asg): build PR #124's check-out on main` (no commit if nothing changed).

### Task 2: The student's submit settles the check-out

**Files:**
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/assignment/DeskService.java` (`checkOut` → `complete`)
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/assignment/CheckOutFurnitureService.java` (`record` → `recordAs`)
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/assignment/MyCheckOut.java` (`submitMyDeclaration(BigDecimal electricity, BigDecimal water)`)
- Modify: `backend/src/main/java/vn/fpt/campusstay/controller/assignment/CheckOutFurnitureController.java` (submit body `{electricity, water}`)
- Test: `backend/src/test/java/vn/fpt/campusstay/SelfCheckOutIT.java` (new; copy MeterIT's setup: `ApplyFlow`, `StayFlow`, `residentsWithLastMonth`)

**Interfaces:**
- Produces: `DeskService.CheckedOut complete(Placed p, CheckOutCommand cmd, long actorId)` (package-private, no permission check; the Staff `checkOut` keeps `currentUser.require(Permission.DESK)` then calls it). `CheckOutFurnitureService.Charges recordAs(Target t, Map<Long, String> conditions, Map<Long, String> notes, BigDecimal electricity, BigDecimal water, long actorId)` (package-private).
- `POST /students/me/check-out/submit` body `{ "electricity": number, "water": number }` → 200 `Charges` (as today) with the check-out completed.

- [ ] **Step 1: Failing tests** in `SelfCheckOutIT`:
  - `TC-ASG-750 submitChecksOutAndSettles`: student 1 in A-101 with last month closed (900→1000/30→40), both meter photos added (`POST /students/me/check-out/meters/photos`, `meter` ELECTRICITY and WATER, any small PNG bytes), window open (the Term's renewal `fees_due_at` in the past, or no renewal Term); submit `{"electricity":1100,"water":45}` → 200; assert `asg_allocation.status = 'ENDED'`, `end_reason = 'CHECK_OUT'`, an `asg_check_out` row `COMPLETED` with `utility_share > 0`, and a `bil_refund` of source CHECK_OUT or a DAMAGE Invoice "Check-out balance".
  - `TC-ASG-751 secondSubmitIsRefused`: submit again → 409 `ALREADY_CHECKED_OUT` (or 404 `You do not hold a Bed`, whichever `myOpenAllocation` gives: assert 4xx and exactly one `asg_check_out` COMPLETED).
  - `TC-ASG-752 nextTermBedHolderCannotSelfCheckOut`: give the student an ACTIVE Allocation of another Term with `renewal = 'CONTINUING'` → 409 `NEXT_TERM_BED_HELD`.
  - `TC-ASG-753 notBeforeTheWindow`: the next Term's renewal `fees_due_at` in the future and no termination → 409 `CHECK_OUT_NOT_OPEN`; with an `asg_termination` APPROVED for the student → 200.
  - `TC-ASG-754 readingBelowLastClosedIsRefused`: `{"electricity":950,...}` → 400 field `electricity`.
  - `TC-ASG-755 conditionsComeFromTheStudentsReport`: the student reported a personal item DAMAGED (`asg_furniture_report`) → `asg_check_out.damage_charge > 0` after submit.
- [ ] **Step 2:** Run `mvn -o -q verify -Dit.test=SelfCheckOutIT -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false`; expected FAIL (submit ignores readings, nothing completes).
- [ ] **Step 3: Implement.** `submitMyDeclaration(electricity, water)`: keep PR #124's checks (photos, both meter photos); then, in order: lock the Allocation (`SELECT … FOR UPDATE`); refuse `NEXT_TERM_BED_HELD` if the student has another ACTIVE Allocation with `renewal IS NOT NULL`; refuse `CHECK_OUT_NOT_OPEN` unless an APPROVED/OVERDUE `asg_termination` exists for the Allocation or today ≥ the `feesDueAt` of the Renewal whose `previousTermId` is the Allocation's Term (no such Renewal: open); refuse a reading below the last closed monthly reading (`Billing.lastClosedReading(roomId)`, new `Optional<MeterValue>` on the port, implemented by `CheckOutSettlements`' query); insert the declaration row; `recordAs` with the student's `asg_furniture_report` conditions and notes (items not reported = GOOD); `desk.complete(p, new CheckOutCommand(electricity, water, allGood, null, null), studentId)`.
  - Reading rule (spec R1): `CheckOutSettlements.compute`'s "lower than the last reading" check compares against the last **closed** reading instead of the latest cut, so a roommate's check-out reading no longer blocks (`// spec R1: a wrong roommate reading is Staff's to verify (R6), not a reason to refuse`). `checkFar` stays against the latest reading.
  - Error messages (with Vietnamese lines): "You still hold a Bed for the next Term: you move or stay, you do not check out." / "Check-out opens on {0}." (date dd/MM/yyyy).
- [ ] **Step 4:** Run SelfCheckOutIT + `MeterIT` + `DeskIT`; expected PASS.
- [ ] **Step 5:** Commit `feat(asg): the student's check-out declaration checks them out`.

### Task 3: Refund hold until the release day

**Files:**
- Create: `backend/src/main/java/vn/fpt/campusstay/service/billing/RefundHolds.java` (port: `Optional<LocalDate> releaseDay(long allocationId)`)
- Create: `backend/src/main/java/vn/fpt/campusstay/service/assignment/JdbcRefundHolds.java` (implements it)
- Create: `backend/src/main/resources/db/migration/V188__cfg_check_out_flag_days.sql` (parameter `checkout.flag_days`, INT, default 7, group "Check-out", label "Staff may flag a termination's check-out for (days)")
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/billing/FinanceService.java` (`decideRefund`, `markRefundPaid`)
- Test: `SelfCheckOutIT` (TC-BIL-633, 634)

**Interfaces:**
- `RefundHolds.releaseDay(allocationId)`: for an Allocation with an `asg_termination`: the check-out day + `checkout.flag_days`; else the `checkInEnd` of the next Term (the Renewal whose previous Term is the Allocation's Term), extended to the latest approved late check-in deadline of a student whose next-Term Allocation is in the same Room; no next Term: empty (no hold).
- FinanceService: approving or marking paid a refund whose `source = 'CHECK_OUT'` while `today < releaseDay` → 409 `REFUND_ON_HOLD` "This refund is paid from {0}: damage found until then is taken from it."

- [ ] **Step 1: Failing tests:** `TC-BIL-633 checkOutRefundWaitsForTheCheckInEnd` (next Term `check_in_end` in the future → Manager approve → 409 `REFUND_ON_HOLD`; set it to yesterday → 200); `TC-BIL-634 otherRefundsAreNotHeld` (a refund of another source approves as before).
- [ ] **Step 2:** Run, expect FAIL.
- [ ] **Step 3:** Implement the port, the parameter migration and the two checks (Vietnamese line for the message).
- [ ] **Step 4:** Run SelfCheckOutIT and `FinanceIT`/refund ITs (`grep -l "decideRefund\|/refunds" src/test`); expected PASS.
- [ ] **Step 5:** Commit `feat(bil): a check-out refund is paid from its release day`.

### Task 4: Apps say what now happens

**Files:** `mobile/lib/screens/checkout.dart`, `mobile/test/screens_test.dart`, `web/src/pages/student/CheckOut.jsx`, `web/src/i18n/vi-student.js`, `web/src/pages/staff/check-out/*` (texts only), `backend/src/main/resources/assistant/guide_{en,vi}.md`.

- [ ] **Step 1:** Mobile: two number fields (electricity kWh, water m³) in the meter-photo card, sent in the submit body; the "Staff check your Room" step and texts become "Submitting checks you out: you get the settlement right away; a refund is paid after {release}". Screen test: the submit sends both readings.
- [ ] **Step 2:** Web student page: same fields and texts. Staff page: a submitted declaration shows as "Checked out"; the confirm button stays only as "Check out on the student's behalf" for students who did not submit.
- [ ] **Step 3:** Assistant guides: the check-out paragraph says the student does it alone in the window and the refund waits until check-in ends.
- [ ] **Step 4:** `npm run build` in `web/`; `flutter test` in `mobile/` (if available). Expected success.
- [ ] **Step 5:** Commit `feat(web,mobile): check-out by the student alone`.

### Task 5: Whole build, PR, CI, merge
- [ ] `mvn -o verify`; push; PR `feat(asg): self-service check-out (PR #124 + spec R1, R4)`, body credits PR #124 and names the renumbered migrations; wait for CI green; merge (user authorised merging on green CI, 06/12/2026); comment on #124 linking the new PR and close it (user chose approach A).
