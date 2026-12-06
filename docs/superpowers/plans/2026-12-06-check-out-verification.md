# Check-out verification (PR 2c) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Staff may flag a student's check-out report until the release day, verify it with their own record within a limit, and record a Room the whole of which left; the student's settlement is corrected by difference.

**Architecture:** ASG's `CheckOutVerificationService` (flag, verify, Room record, the turnover list) rewrites the student's own furniture lines through `CheckOutFurnitureService` and asks BIL (`Billing.correctCheckOut`) to recompute the Utility share with Staff's reading at the check-out instant and settle the difference: a pending CHECK_OUT refund is reduced or raised, else a DAMAGE Invoice "Check-out correction" or an OTHER refund. `RefundHolds` holds a flagged report's refund until it is verified or the limit passes.

**Tech Stack:** Spring Boot 4, JdbcClient, PostgreSQL, React (web), Flutter (mobile).

**Spec:** `docs/superpowers/specs/2026-12-06-self-service-check-out-design.md` R4 (release day), R5, R6.

## Global Constraints
- Worktree `D:\Projects\CampusStay\ship-verify`, branch `feat/check-out-verification` (on `feat/no-check-out`). Next migration V190. Test ids: TC-ASG-763…, TC-BIL-641… (re-check by grep).
- New parameter `checkout.verify_limit_days` INT 30 (section 'Room handover'): a flag must be verified within it, else the report stands (R6).
- Corrections never edit an issued Invoice (`tr_invoice_fixed`); roommates' Invoices are not reopened (R6).
- Every new user-facing error: a line in `i18n/messages_vi.txt`.

## Review Focus
1. A flagged, unverified report's refund is not payable; verified or past the limit, the normal release day applies.
2. A correction is charged once: verifying twice, or a Room record after a verification, does not charge the difference again.
3. The share difference compares the same inputs (same instant, same roommates' cuts) with only the student's reading changed.
4. Staff of another Block cannot flag, verify or record (404/403 as the desk does).
5. A Room record recomputes only the reports it contradicts (furniture conditions); a matching report is left alone.

---

### Task 1: Flag a report (ASG)
**Files:** Create `V190__asg_check_out_verification.sql` (`asg_check_out`: `flagged_at`, `flagged_by`, `flag_note`, `verified_at`, `verified_by`; parameter), `service/assignment/CheckOutVerificationService.java`, `controller/assignment/CheckOutVerificationController.java`; modify `JdbcRefundHolds` (flagged and unverified: no earlier than `flagged_at` day + limit + 1), `CheckOutFurnitureService.Charges` (+ `flaggedAt`, `flagNote`, `verifiedAt`). Test: `CheckOutVerificationIT` (new).
- [ ] Failing tests: TC-ASG-763 Staff flag a completed self check-out (`POST /check-outs/{allocationId}/flag` {note}) → 204, the student sees `flaggedAt` and `flagNote` in `GET /students/me/check-out`; a second flag → 409 ALREADY_FLAGGED; not checked out → 409 NOT_CHECKED_OUT; Staff of Block B → 404. TC-BIL-641 the refund of a flagged report → 409 REFUND_ON_HOLD at approval even after the normal release day.
- [ ] Implement; flag refused (409 FLAG_WINDOW_CLOSED) from the release day on (`RefundHolds.releaseDay` without the flag); audit `CHECK_OUT_FLAGGED`. Commit `feat(asg): Staff flag a check-out report`.

### Task 2: Verify a flagged report (ASG + BIL)
**Files:** modify `CheckOutFurnitureService` (rewrite the student's lines of a completed check-out: `rewriteAs`), `Billing` + `JdbcBilling` (`Correction correctCheckOut(long allocationId, BigDecimal electricity, BigDecimal water, long damageDelta, long recordedBy)`), `CheckOutSettlements` (share at a given instant, the student's own cut left out); `CheckOutVerificationService.verify`. Test: `CheckOutVerificationIT`.
- [ ] Failing tests: TC-ASG-764 `POST /check-outs/{allocationId}/verification` {electricity, water, items} on a flagged report with a higher reading and a damaged item → the pending refund is reduced by the share difference + the damage, `verifiedAt` set; a second verification → 409 ALREADY_VERIFIED; unflagged → 409 NOT_FLAGGED; past the limit → 409 VERIFY_LIMIT_PASSED. TC-BIL-642 the refund already paid → the difference is a DAMAGE Invoice "Check-out correction"; a lower total → an OTHER refund of the difference.
- [ ] Implement; the check-out's cut takes Staff's reading; commit `feat(asg,bil): Staff's verification corrects the settlement by difference`.

### Task 3: The turnover list and the Room record (R5)
**Files:** `CheckOutVerificationService` (`turnover(block)`, `recordRoom(roomCode, items)`), controller. Test: `CheckOutVerificationIT`.
- [ ] Failing tests: TC-ASG-766 `GET /check-outs/turnover?block=A` lists a Room whose residents all checked out (reason "Everyone left") and a Room whose two reports differ on a shared item (reason "Reports differ"), each with its reports side by side; a Room with a continuing resident and agreeing reports is not listed. TC-ASG-767 `PUT /check-outs/turnover/{room}?block=` {items} → the report that differs from it is corrected (as Task 2, furniture only), the agreeing one is untouched.
- [ ] Implement; commit `feat(asg): turnover list and Staff's record of a Room`.

### Task 4: Screens
**Files:** web Staff check-out pages (flag, verification form, turnover list), `endpoints.js`, vi texts; mobile check-out screen (the flag banner); assistant guides.
- [ ] `npm run build`, `npm test`, `flutter test`; commit `feat(web,mobile): flagged check-out reports and Staff's verification`.

### Task 5: Verify, PR, CI, merge
- [ ] `mvn -o verify`; review; push; PR; CI green; merge after PR 2b.
