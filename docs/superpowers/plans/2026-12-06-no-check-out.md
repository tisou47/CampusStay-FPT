# No check-out (PR 2b) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A leaver or terminated student who has not checked out by their deadline has their Allocation ended by a job (`NO_CHECK_OUT`), and is settled once by the monthly close: their Utility shares wait for the settlement instead of becoming Utility Invoices.

**Architecture:** ASG's `NoCheckOutService` (a step of `ResidenceJobs`) ends due Allocations at 23:59 campus time of the deadline and publishes `ResidentLeftRoom`. BIL's `RoomStays.Stay` says when a stay ended without a check-out; `MeterService.close` keeps such a student's share in `bil_deferred_utility` and, when the closed month covers the end of their stay, settles it through `JdbcBilling.settleNoCheckOut` (deferred Utility + unpaid UTILITY/DAMAGE − Utility Deposit held → CHECK_OUT refund or DAMAGE Invoice "Check-out balance", as the check-out does).

**Tech Stack:** Spring Boot 4, JdbcClient, PostgreSQL.

**Spec:** `docs/superpowers/specs/2026-12-06-self-service-check-out-design.md` R2 (and R4 for the settlement). Not here: movers (PR 3: their deposit carries over, so they are not ended by this job yet), damage from the next check-in report or Staff's record (PR 4, PR 2c; until then a no-check-out student is charged no damage of their own at the settlement, shared damage still reaches them through their roommates' check-outs).

## Global Constraints
- Worktree `D:\Projects\CampusStay\ship-nocheckout`, branch `feat/no-check-out` (on `feat/self-service-check-out`). Next migration V189. Test ids: TC-ASG-756…, TC-BIL-639… (re-check by grep).
- Deadline instant: 23:59 campus time of the deadline day (spec R2, my call).

## Review Focus
1. A continuing resident or a mover (another ACTIVE Allocation) is never ended by the job.
2. A deadline today is not passed: the job ends only Allocations whose deadline day is before today.
3. A no-check-out student's share is never invoiced and never lost: deferred in every close until the month covering the end, then settled once.
4. A terminated student's door code is not rotated twice (`markOverdue` already published `ResidentLeftRoom`).
5. A refund of a terminated no-check-out stay is released `checkout.flag_days` after the stay ended.

---

### Task 1: The job ends due Allocations (ASG)
**Files:** Create `V189__asg_no_check_out.sql` (end reason `NO_CHECK_OUT` in `ck_alloc_end_reason`; table `bil_deferred_utility`), `service/assignment/NoCheckOutService.java`; modify `ResidenceJobs` (step after terminations), `JdbcRefundHolds` (terminated: the day the stay ended when there is no check-out). Test: `NoCheckOutIT` (new).
- [ ] Failing tests: TC-ASG-756 a leaver past the Term's `check_out_by` is ENDED `NO_CHECK_OUT` at that day 23:59; TC-ASG-757 a continuing resident is not; TC-ASG-758 a termination past `move_out_by` is ended at that day 23:59; TC-ASG-759 a deadline of today ends nothing.
- [ ] Implement `int endDue()`; run; commit `feat(asg): a student who did not check out leaves at the deadline`.

### Task 2: The close defers and settles (BIL)
**Files:** modify `RoomStays.Stay` (+ `noCheckOut`), `JdbcRoomStays`, `MeterService.close`, `JdbcBilling` (`settleNoCheckOut`, shared tail with `settleCheckOut`), `CheckOutSettlements` (held/unpaid without readings). Test: `NoCheckOutIT`.
- [ ] Failing test TC-BIL-639: a student ended `NO_CHECK_OUT` within the current month, the month closed → no UTILITY Invoice for them, a `bil_deferred_utility` row settled, and a CHECK_OUT refund (deposit paid) of deposit − share.
- [ ] Implement; run NoCheckOutIT, MeterIT, SelfCheckOutIT; commit `feat(bil): the close settles a student who did not check out`.

### Task 3: Verify, PR, CI, merge
- [ ] `mvn -o verify`; push; PR; CI green; merge after PR 2a.
