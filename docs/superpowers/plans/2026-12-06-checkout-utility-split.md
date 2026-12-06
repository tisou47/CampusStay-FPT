# Check-out Utility share by UtilitySplit (PR 1) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A leaver's Utility share at check-out is computed exactly like the monthly close (time-proportional over every Term's residents, segments at meter cuts) from the last **closed** monthly reading, fixing audit bugs B5 and B1.

**Architecture:** `CheckOutSettlements.compute` stops dividing the Room's usage by a resident count and calls `UtilitySplit.split` with points built from the last closed reading, the Room's cuts since, and the student's final reading, and residents from `RoomStays` (the port the close already uses). The resident count disappears from `Billing.SettlementRequest` and its two callers in ASG.

**Tech Stack:** Java 21, Spring Boot 4, JdbcClient, PostgreSQL 17, JUnit 5 + Testcontainers.

**Spec:** `docs/superpowers/specs/2026-12-06-self-service-check-out-design.md` (R3, delivery step 1). Handoff: `docs/superpowers/handoffs/2026-12-06-workflow-audit-batches-handoff.md` (B5, B1).

## Global Constraints
- Branch `fix/audit-w11-w10-checkout-utility` in worktree `D:\Projects\CampusStay\ship-pr4`; one PR; never push to `main`, merge only after asking the user.
- Test ids `TC-BIL-NNN`, one per test: 629 and 630 exist (uncommitted, red); next free 631, 632 (re-check with `grep -rn "TC-BIL-63" backend/src/test`).
- No migration in this PR. No hard-coded business values. Money is `long` VND.
- `mvn -o verify` in `backend/` must pass (Docker running); don't mask its exit code.
- Out of scope here (later PRs of the spec): the desk, reading validation changes (R1), the Term filter in `CheckOutCharges.roommates/roommatesAt` (damage is split per Term by spec R7: **keep it**).

## Review Focus
1. Check-out on the 1st–5th before last month is closed: the share must cover last month too, and that month's close must not bill the leaver again (TC-BIL-632, Task 2).
2. A roommate checked out earlier this month (their cut and settled stay): they still count for the segment before their cut, so the leaver does not pay their part (covered by the split; asserted in TC-BIL-629's room with a cut).
3. Residents on another Term's Allocation in the same Room count (TC-BIL-630).
4. A settlement spanning more than one month gets the free allowance for the days lived, not one month's worth (TC-BIL-631, Task 1).
5. A Room with no closed reading at all keeps today's behaviour (fallback to the latest reading); existing `DeskIT`/check-out tests must stay green.

---

### Task 1: Free allowance prorated by the month's length

**Files:**
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/billing/UtilitySplit.java` (`prorate`, ~line 151)
- Test: `backend/src/test/java/vn/fpt/campusstay/service/billing/UtilitySplitTest.java`

**Interfaces:**
- Produces: `UtilitySplit.split(points, residents, prices, periodFrom, periodTo)` unchanged signature; the free allowance becomes `free × lived ÷ seconds of the calendar month of periodFrom` (campus zone). Identical for the monthly close (period = that month).

- [ ] **Step 1: Write the failing test** `TC-BIL-631 allowanceFollowsDaysLivedOverMoreThanAMonth` in `UtilitySplitTest`: one resident living from 1 October to 3 November (use the class's `at(month, day)` helper), points 1 Oct and 3 Nov, `periodFrom = at(10,1)`, `periodTo = at(11,3)`; assert the share's `freeKwh()` equals `freeKwh × 33 ÷ 31` (scale 4, HALF_UP), i.e. greater than one month's allowance.
- [ ] **Step 2: Run it, expect FAIL** (today it gives exactly one month's allowance): `mvn -o -q test -Dtest=UtilitySplitTest` from `backend/`.
- [ ] **Step 3: Change `prorate`** to divide by the seconds of `YearMonth.from(periodFrom at CAMPUS_ZONE)` instead of `periodTo − periodFrom`. Add `// shortcut: uses the first month's length for a span over two months; exact per-month split if months differ a lot.`
- [ ] **Step 4: Run `mvn -o -q test -Dtest=UtilitySplitTest,MeterBreakdownTest`, expect PASS** (all old cases unchanged).
- [ ] **Step 5: Commit** `fix(bil): free utility allowance follows the days lived over more than a month`.

### Task 2: Check-out share computed by UtilitySplit

**Files:**
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/billing/CheckOutSettlements.java` (constructor ~58, `compute` ~83–145, add a `lastClosedReading(roomId)` and a `cutsSince(roomId, day)` query)
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/billing/Billing.java` (~62–65: drop `residents` from `SettlementRequest` and its Javadoc line)
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/assignment/DeskService.java` (`request` ~600, delete `residents(roomId, termId)` ~607)
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/assignment/CheckOutChargeStore.java` (~225–237: drop the count)
- Test: `backend/src/test/java/vn/fpt/campusstay/MeterIT.java` (TC-BIL-629, 630 already there; add 632)

**Interfaces:**
- Consumes: `UtilitySplit.split` (Task 1); `RoomStays.stays(Collection<Long> roomIds, Instant from, Instant to)`; `UtilitySplit.Point(LocalDate day, Instant at, BigDecimal electricity, BigDecimal water)`; `UtilitySplit.Resident(studentId, allocationId, termId, from, to, settled)`.
- Produces: `Billing.SettlementRequest(long termId, long studentId, long allocationId, List<Long> stayAllocationIds, long roomId, String room, long buildingId, BigDecimal electricity, BigDecimal water, long damageCharge)` (no `residents`). `Billing.Settlement` unchanged: `periodLabel` = "since dd/MM/yyyy" of the start point; `freeKwh/freeM3` = the student's share's allowance.

- [ ] **Step 1: Write the failing test** `TC-BIL-632 checkOutBeforeLastMonthIsClosedCoversItOnce` in `MeterIT`. Setup (local helper `monthsBack(block, room, lastMonthClosed)`): the period two months back closed with reading 900→1000 / 30→40; last month's period with reading 1000→1100 / 40→45, closed only when `lastMonthClosed`; residents living since the start of two months back. Room A-110 (students 17, 18) with last month **open**, Room A-111 (students 19, 20) with last month **closed**. Check 17 and 19 out with `"electricity":1150,"water":47`. Assert: share(17) > share(19) (A-110 also pays last month); then close A's last-month period (`POST /meter-periods/{id}/close` as `STAFF_A2`, with `utility.close_before_month_end` as the test profile has it) and assert no `bil_invoice` of type `UTILITY` exists for student 17 (`SELECT count(*) … WHERE type = 'UTILITY' AND student_id = …` = 0). If other Rooms of Block A in the shared test database block the close (`READINGS_MISSING`), assert instead on the Room's detail for that period (the endpoint behind `MeterService.room`): student 17's share line ends with "(settled at check-out)".
- [ ] **Step 2: Run the three red tests, expect FAIL:** `mvn -o -q verify -Dit.test=MeterIT -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false` (629: 110000 vs 213000; 630: 425000 vs 213000; 632 fails).
- [ ] **Step 3: Rewrite the Utility part of `compute(SettlementRequest r)`:**
  - start = `lastClosedReading(roomId)`: the reading of the latest `bil_meter_period` with `closed_at IS NOT NULL` for that Room (`period_end`, `electricity_curr`, `water_curr`), start instant = `period_end + 1 day` at start of day, `TimeConfig.CAMPUS_ZONE`. Fallback when none: today's `lastReading(roomId)` (keeps Review Focus 5; `// shortcut: no closed month yet, the latest reading starts the period`).
  - points = start, then every `bil_meter_cut` of the Room with `cut_date > start day` ordered by `cut_date, created_at` (point at = `created_at`), then the student's reading at `Instant.now(clock)`.
  - residents = `roomStays.stays(List.of(roomId), startInstant, now)` mapped as `MeterService.residentsOf` does (copy the 3-line mapper; don't widen `MeterService`).
  - share = the `UtilitySplit.Share` with `studentId == r.studentId()`; amount 0 if absent. Keep the existing reading validations (lower than the last reading, `checkFar`) as they are.
  - Inject `RoomStays` into the constructor. Delete `prorate` and the old per-resident arithmetic.
- [ ] **Step 4: Drop `residents`** from `SettlementRequest` and fix its callers (`DeskService.request`, delete `DeskService.residents`; `CheckOutChargeStore` count query and both constructor calls).
- [ ] **Step 5: Run MeterIT, expect PASS** (same command as Step 2).
- [ ] **Step 6: Commit** `fix(bil): check-out utility share split by time like the monthly close` (MeterIT tests + main code).

### Task 3: Whole build and PR

- [ ] **Step 1:** `mvn -o verify` in `backend/`; expect BUILD SUCCESS (last green run: 602 tests, now +3). If a check-out test encoded the old equal split (expected share = usage ÷ count), fix its expectation only when its residents' times make the time split the right answer; otherwise stop and report.
- [ ] **Step 2:** Push the branch, open the PR (title `fix(bil): check-out utility share follows the monthly split (audit B5, B1)`, body lists TC-BIL-629…632 and that damage splitting is unchanged by design). Ask the user before merging.
