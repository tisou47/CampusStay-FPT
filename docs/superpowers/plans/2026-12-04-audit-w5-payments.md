# Workflow 5 audit: payments and forfeits — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Prove or clear each suspected bug of the payment-claim and forfeit workflow with an integration test, report, then fix the proven ones.

**Architecture:** One new IT class holds every probe; a probe that passes stays as a regression test, a red one is a proven bug. Fixes stay inside billing/assignment services, no schema change unless a probe proves one is needed (next migration V174).

**Tech Stack:** Java 21, Spring Boot 4, JdbcClient, JUnit 5 + Testcontainers, test helpers `ApplyFlow`, `StayFlow`, `RenewalFlow`.

**Spec:** `docs/superpowers/specs/2026-12-04-workflow-bug-audit-design.md`

## Global Constraints
- Never edit an applied migration; next is V174.
- Test ids: `TC-BIL-623` onward (last used TC-BIL-622), one id per test, in the Javadoc.
- New user-facing error text needs its line in `i18n/messages_vi.txt`.
- No production writes; everything runs on Testcontainers.
- `mvn -o verify` in `backend/` green before any commit.

## Review Focus
1. A claim waiting for confirmation while a deadline passes: no forfeit, no fee cancellation, no reminder.
2. A Manager confirming after the place was released: money back once, no door code, no Stay.
3. Two Managers deciding the same claim at once: exactly one outcome.
4. Utility debt claimed late blocks the next-Term fee claim while the Manager has not decided.
5. Refund rows from overpayment point to the right source.

---

### Task 1: Probe class and local setup

**Files:**
- Create: `backend/src/test/java/vn/fpt/campusstay/service/billing/PaymentClaimAuditIT.java`

- [ ] Step 1: `docker compose -f infra/docker-compose.yml up -d db` and `mvn -o -q test-compile` in `backend/` succeed.
- [ ] Step 2: Create the class with the same annotations and helpers as an existing claim IT (find with `grep -rl "PaymentClaimService\|/claim" backend/src/test`), `@DirtiesContext(classMode = AFTER_CLASS)`, clock control as the existing ITs do it.

### Task 2: Deadlines while a claim waits

- [ ] TC-BIL-623 `balanceClaimJustBeforeDeadlineIsNotForfeited`: claim the Balance 1 s before `due_at`, move the clock 1 h past, run `ForfeitService.forfeitDue()` → returns 0, Allocation `ACTIVE`.
- [ ] TC-BIL-624 `rejectedLateClaimGetsMinimumTimeThenForfeits`: same, then reject once → `due_at` = now + `payment.rejected_claim_min_hours`; clock past it, `forfeitDue()` → 1, Allocation `CANCELLED`, end_reason `FORFEIT`.
- [ ] TC-BIL-625 `managerConfirmAfterDeadlineBeforeJobKeepsPlace`: Balance unpaid, clock past `due_at`, `confirmOne` with a receipt → Invoice `PAID`; `forfeitDue()` → 0.
- [ ] TC-BIL-626 `noReminderForInvoiceAwaitingConfirmation`: claim a Balance, run the reminder job → no reminder notification for that Invoice.
- [ ] Run: `mvn -o verify -Dit.test=PaymentClaimAuditIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`. Record each result (green = cleared, red = proven bug with its message).

### Task 3: Place released while a claim waits

- [ ] TC-BIL-627 `termFeeConfirmedAfterAllocationCancelledIsRefundedOnce`: `RenewalFlow` resident with a `TERM_FEE` claim waiting, cancel the next-Term Allocation (`StudentNotEnrolled` path), confirm → one `bil_refund` for the full amount, no `code_released_at`, confirming again → `NO_CLAIM_WAITING`.
- [ ] TC-BIL-628 `depositConfirmedAfterApplicationExpiredIsRefunded`: Deposit claim waiting, Application expires by its job, confirm → refund rule `APPLICATION_REJECTED`, Application stays `EXPIRED`.
- [ ] TC-BIL-629 `termFeeClaimWaitingSurvivesM7`: `TERM_FEE` claim waiting at M7 → fee not voided, Allocation kept.
- [ ] Run as in Task 2 and record.

### Task 4: Concurrency and the utility-debt gate

- [ ] TC-BIL-630 `confirmAndRejectSameClaimConcurrently`: two threads, `confirm([code])` and `reject([code], "x")` → exactly one succeeds, the other reports the claim skipped; one `bil_payment` at most.
- [ ] TC-BIL-631 `lateUtilityClaimBlocksTermFeeClaim`: Utility Invoice overdue, student claims it (time_left 0), then claims the `TERM_FEE` → today `UTILITY_OVERDUE`; decide with the user whether a waiting claim should count as debt (expected: it should not block, or M7 must wait for it).
- [ ] TC-BIL-632 `overpaymentRefundSourceIsThePayment`: `confirmOne(received = amount + 50_000)` → refund 50 000 whose `source_id` is the new `bil_payment.id` (today it is the Invoice id; compare with `returnTransfer`).
- [ ] Run as in Task 2 and record.

### Task 5: Report

- [ ] Send the user: actors and steps of the workflow, each probe green/red with its evidence, proposed fix per red probe, design points that are not bugs. Wait for approval.

### Task 6: Fix the approved bugs

- [ ] For each approved red probe: smallest fix in the owning service, probe turns green, `mvn -o verify` green.
- [ ] Commit `fix(bil): …` per bug on `audit/workflow-bugs`, open one PR, ask before merging.
