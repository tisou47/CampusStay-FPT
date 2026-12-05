# Two-round assignment, PR 4: student screens (web and mobile), Manager wording, demo stages — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** close the two-round assignment.
- Students see and act on a Not-placed outcome on the web and on mobile.
- Manager screens stop speaking of a waitlist.
- The demo stages follow the new milestone order, so a reset shows both rounds.

**Architecture:**
- The backend from PRs 1–3 stays as it is, apart from one fix to the student timeline.
- The web gets a Not-placed card on the Application page and a one-page Round-2 form. The form reuses the wizard's `useCatalog`, `catalogHelpers` and `OptionCard`.
- Mobile mirrors the web in `screens/applications.dart`.
- The demo timeline (`db/demo/plan.sql`) is re-dated to the order of spec §4. Stage B is redefined (see Task 4).

**Tech Stack:** React/Vite (web), Flutter (mobile), PostgreSQL demo scripts, Spring Boot ITs.

**Spec:** `docs/superpowers/specs/2026-12-04-two-round-assignment-design.md` (§9 Screens, §10 demo data).

## Global Constraints

- Every new web text gets its Vietnamese line in `web/src/i18n`, using "đợt" for Round. Mobile uses `t('English', 'Tiếng Việt')`.
- The refund action asks for the refund bank account, the way the waitlist withdraw does (`RefundAccountFields`).
- The old Round-2 offer screen and `GET /round2/offers` stay. Offers made before the two rounds still run out (spec §10).
- Demo: after the script change, reset each stage locally with the dev profile and check the scenario accounts (`CLAUDE.md`). Production demo data is reset only with the user's approval.

## Review Focus

1. **A Not-placed student after Round-2 registration closed.** The card shows that the choice is over, the actions are hidden, and the server would answer `ROUND2_CLOSED` anyway.
2. **A Round-2 form that picks a dearer Room.** The page shows the new price and the Deposit that carries over before the student confirms.
3. **A Not-placed student with nothing paid.** In practice the Deposit is always paid. If `depositPaid` is 0, the refund dialog asks for no bank account, as the waitlist dialog does today.
4. **Stage B and C of the demo.** The jobs must change nothing right after a reset: no forfeit, expiry or warning lands at once (`CLAUDE.md`).
5. **Mobile on a small screen.** The Not-placed card and the form fit at 360 dp wide.

---

### Task 1: Student web

**Files:**
- Modify:
  - `web/src/pages/student/ApplicationDetail.jsx`: the Not-placed card and the refund dialog.
  - `web/src/components/ui/StatusBadge.jsx`: "Not placed".
  - `web/src/pages/student/apply/wizard.jsx`: add `'Not placed'` to `LIVE_APPLICATION`.
  - `web/src/api/endpoints.js`: `toRound2(id, body)`.
  - The route registry: `web/src/app/screens.js`.
  - `web/src/i18n/*`
- Create: `web/src/pages/student/Round2Choice.jsx`, at `/student/applications/:id/round2`.
- Backend (the PR 3 deferred minor): `StudentApplicationQueries.events`. An APPROVED Application of round 2 shows "Round 2 results" at `round2ResultsBy`.
  - Test: TC-APP-044 in `TwoRoundStudentIT`.

**Steps:**
- [ ] **TC-APP-044** `round2TimelineShowsRound2Results`: write it, watch it fail, fix `events`, watch it pass.
- [ ] **Not-placed card:**
  - The reason, then "Choose by {chooseBy}".
  - Two actions: "Go to Round 2", which links to the form, and "Refund my Deposit", which opens a confirm dialog with the amount and `RefundAccountFields` and calls `withdraw`.
  - After `chooseBy` the card says the choice is closed and shows no actions.
- [ ] **Round-2 form:**
  - Room Type, then Room Class, both through `OptionCard`, and the preferences for 2-bed Types. Everything starts prefilled from the Application.
  - A summary shows the new price, "Deposit carried over" and the Balance left to pay.
  - Submit calls `POST /applications/{id}/round2`, then returns to the Application page.
- [ ] Run `npm test`, `npm run i18n:check` and `npm run build`. Expected: all pass.
- [ ] Commit `feat(web): Not-placed students choose Round 2 or a refund`.

### Task 2: Manager web wording

**Files:** `web/src/pages/staff/ProposalReview.jsx`, `web/src/pages/staff/ApplicationQueue.jsx`, `web/src/pages/manager/OccupancyReport.jsx`, `web/src/i18n/*`.

- [ ] Conflict tips and actions say "Leave out". The tip explains that Round 1 leaves the student "Not placed", and Round 2 cancels them with a full refund. "Move to waitlist" goes away.
- [ ] The Application queue's status filter lists "Not placed". "Waitlisted" stays only for old rows.
- [ ] Run `npm test`, `npm run i18n:check` and `npm run build`, then commit `fix(web): Manager screens speak of Not placed, not the waitlist`.

### Task 3: Mobile

**Files:** `mobile/lib/screens/applications.dart`, `mobile/lib/labels_vi.g.dart` (if the label list is generated, regenerate it), `mobile/lib/links.dart`.

- [ ] Add the Not-placed card with the same two actions. The refund reuses the waitlist's confirm dialog and refund-account step (`screens/refund.dart`).
- [ ] Add a `Round2ChoiceScreen`: Room Type, Class and preferences, the price summary, and the submit.
- [ ] Run `flutter analyze` and `flutter test`. Expected: no issues and all tests pass.
- [ ] Commit `feat(mobile): Not-placed students choose Round 2 or a refund`.

### Task 4: Demo stages for two rounds

**Files:** `backend/src/main/resources/db/demo/plan.sql`, `cfg.sql`, `app.sql`, `asg.sql`, `scenarios.csv`, and `DemoResetService` stage descriptions.

**New N+1 timeline** (cycle day = days after stage A, as `k` today; every value satisfies spec §4):

| Milestone | Day | | Milestone | Day |
|---|---|---|---|---|
| M2 requests open | −5 | | M6 fees issued | 19 |
| R1 registration opens | −4 | | M7 fees due | 27 |
| M3 requests close | 6 | | R1 results by (R2 opens) | 28 |
| R1 registration closes | 9 | | R2 registration closes | 35 |
| M4 decided | 13 | | R2 results by | 38 |
| M5 reconciliation | 17 | | Balance due | 40 |
| | | | Check-in (x_start) | 48 |

**Stages:**
- **A (k 0), unchanged:** requests window and Round-1 registration open.
- **B (k 25 → 30), redefined.** M7 is past: unpaid next-Term fees are cancelled and their Beds are in Round 2, while claims still waiting stay CLAIMED. Round 1 was published on day 28. Most new students are Allocated with a Balance due, and a few are **Not placed** and choosing. Round-2 registration is open. The old B ("next-Term fees issued, before M7") cannot coexist with "Round 1 published", because M7 now comes before the Round-1 results deadline (D14).
- **C (k 42), unchanged in meaning:** turnover week, after the Balance deadline. Round 2 is published. Not-placed students who never chose have been cancelled and refunded.
- **D (k 51), unchanged.**

**Data changes:**
- `cfg_term` of N+1 gets `round2_closes_at`, `round2_results_by` and, from B on, `round1_published_at` (and `round2_published_at` in C and D).
- `demo_app` uses `NOT_PLACED` (with round 1) in place of `WAITLISTED`. Scenario S34 becomes "Not placed, choosing" in B.
- In B and C, new students who applied in Round 2 have `round = 2`.
- **Checks:**
  - Reset stages 0, A, B, C and D locally (dev profile, `docker compose … up -d db mail`).
  - Sign in as S34 and one Allocated student in each stage.
  - The jobs change nothing right after a reset: the job log shows 0 for `app.expiry`, `asg.forfeit` and `asg.round-deadline`.
- [ ] Commit `feat(demo): demo stages follow the two rounds`.

### Task 5: Verify and PR 4

- [ ] Run `mvn -o verify` (background), `npm run build`, `flutter analyze`, then self-review.
- [ ] Push `feat/two-round-pr4`, open PR 4, report CI and ask before merging.

## Left out on purpose

- Deleting the Round-2 offer screens and `Round2Service.expire` and `endWaitlists`. That happens once no old offer is left (spec §10), in a later PR.
- Resetting the demo data on production. That waits for the user's approval.
