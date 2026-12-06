# Mover check-out (PR 3) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A mover (next-Term Allocation in another Room) checks out of the old Room like a leaver, is charged damage only, keeps the Utility Deposit and the next-Term Bed; a mover who does not check out leaves the old Room at the check-out deadline (R2); the old Allocation no longer ends at the new Room's code release.

**Architecture:** ASG marks the old Allocation `moved_to` (the next-Term Allocation) when it ends by check-out or by the no-check-out job. `RoomStays` reports such stays as neither settled nor no-check-out, so the monthly close bills both Rooms by time as ordinary UTILITY Invoices. `Billing.SettlementRequest` gains `mover`: the estimate, the settlement and Staff's correction are damage only (a DAMAGE Invoice "Check-out damage"), with no refund and no Utility line.

**Tech Stack:** Spring Boot 4, JdbcClient, PostgreSQL, React (web), Flutter (mobile).

**Spec:** `docs/superpowers/specs/2026-12-06-self-service-check-out-design.md` G4, "Who is who", R2, R4 (mover rule), Delivery step 3.

## Global Constraints
- Worktree `D:\Projects\CampusStay\ship-movers`, branch `feat/mover-check-out` (on `feat/check-out-verification`). Next migration V191. Test ids: TC-ASG-771…, TC-BIL-643… (PR 2c fixes took 768–770) (re-check by grep).
- Mover = the student's other ACTIVE Allocation with `renewal IS NOT NULL` lies in another Room. Same Room (any Bed) = continuing: unchanged.
- Never edit issued Invoices; every new user-facing error has its line in `i18n/messages_vi.txt`.

## Review Focus
1. A mover's check-out never cancels the next-Term Allocation nor ends the stay (`stays.endIfLeft`).
2. A mover's Utility is billed once: by the close, for both Rooms, never in the check-out settlement; no deferral.
3. A mover's Utility Deposit is untouched: no refund, unpaid Invoices of the stay not voided.
4. A continuing resident (same Room) is still refused check-out and still ends TERM_END at the code release.
5. A mover's NO_CHECK_OUT stay is not settled by the close's no-check-out path.

---

### Task 1: Movers check out of the old Room (ASG + BIL)
**Files:** Create `V191__asg_mover.sql` (`asg_allocation.moved_to BIGINT REFERENCES asg_allocation(id)`). Modify `MyCheckOut` (refuse only continuing: next-Term Bed in the same Room), `DeskService.complete` (mover: keep the next-Term Allocation, no `endIfLeft`, set `moved_to`), `Billing.SettlementRequest` (+ `boolean mover`) and its callers, `JdbcBilling` (`estimateCheckOut`, `settleCheckOut`, `correctCheckOut`: damage only for movers), `JdbcRoomStays` (`checkedOut`/`noCheckOut` false when `moved_to` is set; `endedWithoutCheckOut` skips them), `DoorCodeRelease.endPreviousTerm` (only same-Room previous Allocations end TERM_END). Test: `MoverCheckOutIT` (new).
- [ ] Failing tests: TC-ASG-771 a mover submits their own check-out → 200, the old Allocation ENDED CHECK_OUT with `moved_to` = the next-Term Allocation, which stays ACTIVE; no CHECK_OUT refund; a damaged item → one DAMAGE Invoice "Check-out damage"; Utility Deposit Invoice untouched. TC-ASG-772 a continuing resident (next-Term Bed in the same Room) → 409 NEXT_TERM_BED_HELD. TC-BIL-643 a mover checked out mid-month: the close issues a UTILITY Invoice for the old Room's share (not skipped as settled). TC-ASG-042 (updated) the code release of a mover's next-Term Bed leaves an old Allocation alone (ends only same-Room ones).
- [ ] Implement; commit `feat(asg,bil): movers check out of the old Room, damage only`.

### Task 2: Movers who do not check out (R2)
**Files:** `NoCheckOutService` (movers at the previous Term's check-out deadline: NO_CHECK_OUT, `moved_to`, `ResidentLeftRoom("MOVE_OUT")`, no `endIfLeft`), `StudentAllocationService.NextTermView` (+ `boolean moving`). Test: `MoverCheckOutIT`.
- [ ] Failing tests: TC-ASG-773 `endDue(day after deadline)` ends a mover's old Allocation NO_CHECK_OUT with `moved_to`; the next-Term Allocation stays ACTIVE; a continuing resident is left alone. TC-BIL-644 the close after it issues the mover's share as a UTILITY Invoice and writes no `bil_deferred_utility` / `bil_no_check_out_settlement` row. TC-ASG-774 `GET /students/me/allocation` shows `nextTerm.moving = true` and `checkOutBy` for a mover.
- [ ] Implement; commit `feat(asg): a mover who did not check out leaves the old Room at the deadline`.

### Task 3: Screens and guides
**Files:** web `pages/student/CheckOut.jsx`, `StudentHome.jsx` (a mover is leaving the old Room), mobile `checkout.dart`, `home.dart` (same), assistant guides (movers check out of the old Room; damage only; deposit carries over), `tools/postman/api-contract.md` (`nextTerm.moving`).
- [ ] `npm run build`, `npm test`, `flutter test`; commit `feat(web,mobile): movers check out of their old Room`.

### Task 4: Verify, PR, CI, merge
- [ ] `mvn -o verify`; review; push; PR; CI green; merge after PR 2c.
