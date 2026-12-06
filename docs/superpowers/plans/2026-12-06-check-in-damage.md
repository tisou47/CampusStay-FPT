# Check-in damage, visit date and Maintenance charges Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** PR 4 of the self-service check-out spec: R7 (shared split, check-in reports charge earlier occupants), R8 (automatic visit date) and Maintenance charges.

**Architecture:** ASG owns the occupancy question "who lived with this item since its last record", in one class `ItemDamageCharges`. A Staff-verified check-in report calls it from `HandoverCore.finalize`; MNT calls it through a new ASG port `FurnitureCharges` when Staff resolve a furniture Maintenance Request as student damage. Charges are DAMAGE Invoices through `Billing.issueCharge`; each charge is recorded in `asg_item_charge` so one damage is charged once.

**Tech Stack:** Spring Boot 4 / Java 21, JdbcClient, PostgreSQL 17 + Flyway, React (web), Testcontainers ITs.

**Spec:** `docs/superpowers/specs/2026-12-06-self-service-check-out-design.md` (R7, R8, "Maintenance charges").

## Global Constraints

- New migration `V192__asg_item_charge.sql`; time columns `DEFAULT app_now()`.
- `asg_item_charge` is cleared in `AssignmentDemoData.clear()`.
- Every new user-facing error message gets its line in `i18n/messages_vi.txt`.
- Price = furniture type price (`Inventory.furniturePrices`) × (loss % now − loss % at the record) / 100 (`Inventory.conditionLoss`); never below 0.
- Test ids start at TC-ASG-780 and TC-MNT-next free (grep before use).

## Review Focus

1. Two check-in reports of the same Room that both opened before either was final: the same damage must be charged once.
2. A personal item whose Bed was empty since the record: charged as shared (spec, my call).
3. A check-in report finalized by the job (AUTO) or by the student alone: no charge (only after Staff's verification).
4. A Maintenance Request resolved as wear: no Invoice, whoever lived there.
5. No occupant since the record (empty Room): nobody is charged, the dorm bears it.

---

### Task 1: Shared damage is split among everyone who held a Bed in the Room that Term (R7)

**Files:** Modify `service/assignment/CheckOutCharges.java`, `CheckOutFurnitureService.java`, `CheckOutChargeStore.java`; Test `SelfCheckOutIT` or a new `CheckInDamageIT`.

- `CheckOutCharges.termOccupants(allocationId, termId, roomId, at)`: Allocations of the Term on the Room's Beds, status ACTIVE or ENDED, resident by `at`, any end (early leavers, terminated), one per student, not the leaver. Replaces `roommates` for the split count and `roommatesAt` in `chargeRoommates`.
- [ ] TC-ASG-780: a roommate who checked out earlier in the Term pays a share of shared damage found at a later check-out (shared_with counts them; a DAMAGE Invoice `SHARED-…` for them).
- [ ] Run RED, implement, GREEN, commit `feat(asg): shared damage is split among everyone who held a Bed in the Room that Term`.

### Task 2: A verified check-in report charges the earlier occupants (R7)

**Files:** Create `service/assignment/ItemDamageCharges.java`, `V192__asg_item_charge.sql`; Modify `HandoverCore.java` (open stores the baseline time; finalize charges), `AssignmentDemoData.java`.

- V192: `asg_handover_item.baseline_at TIMESTAMPTZ`; table `asg_item_charge (id, furniture_item_id, baseline_at, condition, source VARCHAR(20) CHECK IN ('CHECK_IN','MAINTENANCE'), source_id BIGINT, amount BIGINT, created_at DEFAULT app_now())`, unique `(furniture_item_id, baseline_at, condition)`.
- `ItemDamageCharges.charge(long roomId, long itemId, String from, Instant since, String to, Instant until, long exceptStudent, String source, long sourceId, String label) → long charged`: occupants = Allocations on the Room's Beds (the item's Bed when personal and someone held it, else the Room), resident before `until`, not ended before `since`, one per student, except `exceptStudent`; amount split evenly (first gets the remainder); one DAMAGE Invoice each, reference `ITEM-<source>-<sourceId>-<item>-<alloc>`; skipped when `asg_item_charge` already holds the item at a baseline ≥ `since` with the same or a worse condition.
- `HandoverCore.finalize`: when `source` is VERIFIED, or STUDENT with a Staff `by` (not the student), every item whose final condition costs more than its baseline is charged with `since` = the stored baseline time (null: no charge), `until` = the reporter's `resident_at` (else the report's open time).
- [ ] TC-ASG-781: A resident since the record, B's report verified with a shared item Damaged → A gets a DAMAGE Invoice of price × 50 %; B nothing.
- [ ] TC-ASG-782: the same report finalized by the job (AUTO) → no Invoice.
- [ ] TC-ASG-783: a second verified report of the same item Damaged from the same record → no second Invoice.
- [ ] TC-ASG-784: a personal item of A's Bed → only A; of an empty Bed → shared among the Room.
- [ ] RED, implement, GREEN, commit `feat(asg,bil): a verified check-in report charges the earlier occupants`.

### Task 3: Automatic visit date for a major difference (R8)

**Files:** Modify `StudentHandoverService.java` (submit), `HandoverDeskService.java` (requestVisit may move it).

- On submit with comparison MAJOR: status VERIFYING, `verify_requested_at` = now, `visit_at` = the submit day + `handover.visit_within_days` at `handover.visit_from_hour` (campus time); `CheckInVisit` published.
- `requestVisit` accepts SUBMITTED or VERIFYING (not yet recorded) and refuses a date after `verify_requested_at` + `checkout.verify_limit_days` (message "Choose a time from H:00 to H:00, from now until dd/MM/yyyy.").
- [ ] TC-ASG-785: a MAJOR submit gets `visit_at` at the from-hour N days later and status Verifying.
- [ ] TC-ASG-786: Staff move it within the limit (200) and past it (400 visitAt).
- [ ] RED, implement, GREEN, commit `feat(asg): a major difference gets its visit date automatically`.

### Task 4: Maintenance charges by cause (Maintenance spec paragraph)

**Files:** Create port `service/assignment/FurnitureCharges.java` (implemented by `ItemDamageCharges`); Modify `MaintenanceDeskService.update` (body `cause`: `STUDENT_DAMAGE` or `WEAR`, required when resolving a request with a furniture item), web maintenance resolve form, `messages_vi.txt`, vi texts.

- `FurnitureCharges.chargeRepair(long itemId, String condition, String requestCode, long requestId) → long`: the item's last record (`HandoverCore.baselines`-style: inspection, final check-in report, check-out) before now; charge from it to `condition` (the request's reported condition, default DAMAGED) with `until` = now. WEAR: no charge (Maintenance replaces the item free).
- [ ] TC-MNT-next: resolving with cause STUDENT_DAMAGE charges the Room's residents since the record; WEAR charges nobody; a missing cause → 400 "Choose the cause of the damage.".
- [ ] Web: a cause select (Damaged by the student / Wear by age) on the resolve step when the request names an item; show the record beside it (condition and date from the detail).
- [ ] RED, implement, GREEN, build web, commit `feat(mnt,asg): a repair is charged only when the student damaged the item`.
