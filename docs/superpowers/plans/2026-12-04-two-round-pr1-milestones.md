# Two-round assignment, PR 1: data and Term milestones — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Terms carry the Round-2 milestones in the enforced order, Applications carry their round and the `NOT_PLACED` status, and every place that edits or shows a Term's milestones knows the new ones. No behaviour of the assignment changes yet (PR 2–4).

**Architecture:** One Flyway migration adds the columns and the status. The Term timeline record (`TermPlan.Timeline`) gains two milestones; `TermTimelines.check` enforces the new order; the wizard/draft store persists them; `TermSummary` exposes them (and the two "published at" times) to other modules; the demo clock lists them; the web Term form edits them.

**Tech Stack:** Spring Boot 4 / Java 21, JdbcClient, Flyway, Testcontainers ITs; React + Vite web.

**Spec:** `docs/superpowers/specs/2026-12-04-two-round-assignment-design.md` (§4, §5, §10).

## Global Constraints

- Next migration: `V177__two_round_milestones.sql`. Never edit an applied migration.
- `results_published_at` keeps its column name; it now means **Round-1 publication deadline = Round-2 registration opens**. API field stays `resultsPublishedAt`; its English label becomes "Round 1 results by" (vi: "Hạn công bố kết quả đợt 1").
- New API fields: `round2ClosesAt` ("Round 2 registration closes", vi "Đóng đăng ký đợt 2"), `round2ResultsBy` ("Round 2 results by", vi "Hạn công bố kết quả đợt 2"); read-only `round1PublishedAt`, `round2PublishedAt`.
- New Application status `NOT_PLACED`, label "Not placed" (vi "Chưa được xếp"); column `round` 1 or 2, default 1.
- Order (spec §4): `feesDueAt <= resultsPublishedAt < round2ClosesAt < round2ResultsBy < balanceDueAt`, `round2ResultsBy` no later than the first Check-in day, `round2ResultsBy >= round2ClosesAt + depositHours`.
- Texts English in code, Vietnamese in `web/src/i18n`. Test ids continue from the highest used (`TC-SET-…` for Term setup: check with grep).
- Checks before push: `mvn -o verify` in `backend/`, `npm run build` in `web/`.

## Review Focus

1. A Term already published under the old rules (production, demo) has null Round-2 milestones: reading it, editing an unrelated field, or showing it must not fail. → Task 2 test `publishedTermWithoutRound2StillEditsOtherFields`.
2. A renewal Term whose M7 is after the Round-1 deadline (valid until now) is now refused with a clear field error on `feesDueAt`, not a 500. → Task 2 test.
3. Editing a published Term whose Round-2 dates have passed: they become fixed or extend-only like the other dates (`TermWizardStore.limits`). → Task 3 test.
4. Demo clock jumps over the new milestones in order (no jump lands between Round-2 close and an earlier milestone). → Task 4 test.
5. The web Term form with the new fields empty on an old Term still saves. → Task 5 manual check in the build preview.

---

### Task 1: Migration and the Application status

**Files:**
- Create: `backend/src/main/resources/db/migration/V177__two_round_milestones.sql`
- Modify: `backend/src/main/java/vn/fpt/campusstay/repository/application/ApplicationStore.java` (status labels, ~line 33)
- Test: `backend/src/test/java/vn/fpt/campusstay/MilestoneOrderIT.java`

**Interfaces:**
- Produces: columns `cfg_term.round2_closes_at`, `round2_results_by`, `round1_published_at`, `round2_published_at` (TIMESTAMPTZ, null); `app_application.round SMALLINT NOT NULL DEFAULT 1 CHECK (round IN (1, 2))`; `ck_app_status` with `NOT_PLACED`; `ApplicationStore.label("NOT_PLACED") = "Not placed"`.

- [ ] **Step 1: Failing test** `notPlacedIsAStatusWithARound` in `MilestoneOrderIT`: update an Application row to `status = 'NOT_PLACED', round = 2`, assert it saves and `ApplicationStore.label("NOT_PLACED")` is `"Not placed"`.
- [ ] **Step 2: Run** `mvn -o -q verify -Dit.test='MilestoneOrderIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false` → FAIL (check constraint / column missing).
- [ ] **Step 3: Write V177**: add the four `cfg_term` columns; add `app_application.round`; `ALTER TABLE app_application DROP CONSTRAINT ck_app_status` and re-add it with the V46 list plus `'NOT_PLACED'`; comment header citing the spec. Add the label entry.
- [ ] **Step 4: Run** the same command → PASS.
- [ ] **Step 5: Commit** `feat(app): Round-2 milestones and the Not placed status (V177)`.

### Task 2: Timeline record and order rules

**Files:**
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/setting/TermPlan.java` (record `Timeline`)
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/setting/TermTimelines.java` (`check`)
- Modify every `new TermPlan.Timeline(` (TermDrafts:287, TermWizardService:225, `Timeline.empty()`) to pass the two new values.
- Test: `backend/src/test/java/vn/fpt/campusstay/MilestoneOrderIT.java`

**Interfaces:**
- Produces: `TermPlan.Timeline(..., Instant registrationClosesAt, Instant resultsPublishedAt, Instant round2ClosesAt, Instant round2ResultsBy, Integer roommateHours, ...)` — the two new components directly after `resultsPublishedAt`.

- [ ] **Step 1: Failing tests** in `MilestoneOrderIT` (through the wizard timeline step the existing tests use), one assertion of the field error each:
  - `round2ClosesBeforeRound1Deadline` → `round2ClosesAt`: "Round 2 registration closes after Round 1 results are due (Round 2 opens then)."
  - `round2ResultsBeforeItsClose` → `round2ResultsBy`: "Round 2 results come out after Round 2 registration closes and the last Deposit can be paid."
  - `balanceBeforeRound2Results` → `balanceDueAt`: "The Balance is due after Round 2 results come out."
  - `round2ResultsAfterCheckIn` → `round2ResultsBy`: "Round 2 results come out by the first Check-in day."
  - `nextTermFeesAfterRound1Deadline` → `feesDueAt`: "Next-Term fees are due by the Round 1 results deadline, before Round 2 opens."
  - `round2MilestonesRequiredToPublish` → both fields "Enter …" when `complete`.
  - `publishedTermWithoutRound2StillEditsOtherFields` (Review Focus 1): a published Term with null Round-2 milestones accepts a change of `houseRules`.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement** the record change and the rules in `TermTimelines.check`; the "results by check-in" rule moves from `resultsPublishedAt` to `round2ResultsBy`; "Balance after results" compares with `round2ResultsBy`. Completeness for the two new fields applies only when `complete` **and** the Term is not yet published (old published Terms keep null: Review Focus 1).
- [ ] **Step 4: Run** `MilestoneOrderIT` and `TermWizardIT` → PASS (fix fixtures in Task 4 if they fail on the new order).
- [ ] **Step 5: Commit** `feat(set): Round-2 milestones in the Term timeline and their order`.

### Task 3: Store, wizard, Admin edit, Term summary

**Files:**
- Modify: `service/setting/TermDrafts.java` (`field(...)` labels, `COLUMNS`, `writeTimeline`, row mapping), `TermWizardStore.java` (timeline keys line 30, `limits` lists line 80, `deadlines` map line 91, `timelineValues` line 112), `AdminTermService.java` (record line 37, mapping line 87), `TermDifferences.java` if it lists timeline keys, `dto/setting/TermSummary.java`, `JdbcTermCatalog.java` (select + map), `controller/setting/TermController.java`, `service/application/TermView.java`, plus the other `new TermSummary(` callers (4 files: grep).
- Test: `backend/src/test/java/vn/fpt/campusstay/TermWizardIT.java`

**Interfaces:**
- Produces: `TermSummary` gains `Instant round2ClosesAt, Instant round2ResultsBy, Instant round1PublishedAt, Instant round2PublishedAt` (appended at the end; `withCurrent` copies them). `GET /terms` items carry the four fields. Draft labels: `round2ClosesAt` "Round 2 registration closes", `round2ResultsBy` "Round 2 results by", `resultsPublishedAt` "Round 1 results by".

- [ ] **Step 1: Failing tests** in `TermWizardIT`: `round2MilestonesSaveAndShow` (timeline step saves both, `GET /terms` returns them, `round1PublishedAt` null); `passedRound2CloseIsFixed` (Review Focus 3: on a published Term whose `round2_closes_at` passed, changing it → "This date has passed, so it cannot change."); `openRound2CloseExtendsOnly` (before it passes, shortening → "can be extended but never shortened").
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement**: `round2ClosesAt` and `round2ResultsBy` go in the same `limits` lists as `registrationClosesAt` / `resultsPublishedAt`; `deadlines` maps `round2ResultsBy` like `resultsPublishedAt`.
- [ ] **Step 4: Run** `TermWizardIT`, `MilestoneOrderIT` → PASS.
- [ ] **Step 5: Commit** `feat(set): Round-2 milestones in the wizard, Admin edit and Term summary`.

### Task 4: Fixtures, demo data and demo clock

**Files:**
- Modify: `backend/src/test/java/vn/fpt/campusstay/ApplyFlow.java` (`openTerm`), `RenewalFlow.java` (`openNextTerm`), `regression/RegressionSupport.java`, and any IT that inserts a Term (grep `results_published_at` in tests: MoneyAndBedIT, ReportIT, TermRequestIT, Wave3QaLoadIT, PlatformRegressionIT, RequestsRegressionIT).
- Modify: `backend/src/main/resources/db/demo/cfg.sql` (demo Terms), `service/setting/DemoClockService.java` (`COLUMNS`).
- Test: existing `DemoClockStopsTest` (unit) + demo-clock IT if present (grep `DemoClockService` in tests).

**Interfaces:**
- Consumes: column names from Task 1.
- Produces: fixture Terms with `round2_closes_at = results_published_at + 3 days`, `round2_results_by = round2_closes_at + 3 days`, `balance_due_at` after it, `fees_due_at <= results_published_at` — every IT keeps passing.

- [ ] **Step 1: Failing test** `round2MilestonesAreClockStops` in `DemoClockStopsTest` (Review Focus 4): the stops list contains "Round 2 registration closes" and "Round 2 results by" between "Round 1 results by" and "Balance due", and M7 before "Round 1 results by".
- [ ] **Step 2: Run** `mvn -o -q test -Dtest=DemoClockStopsTest` → FAIL.
- [ ] **Step 3: Implement**: `COLUMNS` order: … `decisions_due_at`, `reconciliation_due_at`, `fees_issue_at`, `fees_due_at`, `results_published_at` ("Round 1 results by" / "Hạn công bố kết quả đợt 1"), `round2_closes_at`, `round2_results_by`, `balance_due_at`, …; demo `cfg.sql` dates moved to satisfy the order; fixtures as in Interfaces.
- [ ] **Step 4: Run** full `mvn -o verify` (background, exit code checked, failures read from `target/*-reports`) → all green.
- [ ] **Step 5: Commit** `test: Term fixtures and demo data follow the two-round order`.

### Task 5: Web Term form and journey

**Files:**
- Modify: `web/src/pages/registration/shared.jsx` (`REGISTRATION` list), `web/src/lib/termJourney.js`, `web/src/i18n/vi-pages.js`.

**Interfaces:**
- Consumes: API fields from Task 3.

- [ ] **Step 1: Implement**: `REGISTRATION` gets, after `resultsPublishedAt` (label "Round 1 results by"), `{ key: 'round2ClosesAt', label: 'Round 2 registration closes', type: 'datetime' }` and `{ key: 'round2ResultsBy', label: 'Round 2 results by', type: 'datetime' }`. `termJourney`: phases "Review and assignment (Round 1)" to `resultsPublishedAt`, "Round 2" from `resultsPublishedAt` to `round2ResultsBy`, "Balance payment" from `round2ResultsBy ?? resultsPublishedAt` to `balanceDueAt`. Vietnamese strings for each new label.
- [ ] **Step 2: Run** `npm run build` in `web/` → succeeds; grep that every new English label has a `vi-pages.js` entry.
- [ ] **Step 3: Check** in the dev preview: an old Term (null Round-2 dates) opens and saves in the Admin Term form (Review Focus 5).
- [ ] **Step 4: Commit** `feat(web): Round-2 milestones in the Term form and journey`.

### Task 6: Ship PR 1

- [ ] Push branch `feat/two-round-pr1`, open the PR against `main` (title `feat: two-round assignment, part 1 — milestones and data`), report CI, ask before merging (main is protected: owner bypass).
