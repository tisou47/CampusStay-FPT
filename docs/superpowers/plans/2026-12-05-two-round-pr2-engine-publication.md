# Two-round assignment, part 2 — engine and publication — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Round 1 places only full groups into empty Rooms, Round 2 fills free Beds first, and a committed Block stays
hidden until a Manager publishes the round, which issues Balances, marks the rest Not placed (Round 1) or cancels and
refunds them (Round 2).

**Architecture:** `AssignmentEngine` gets two pure modes (`runRound1`, `runRound2`). A run carries its round. A commit
writes Allocations with the new status `HELD` (every read filtering `status = 'ACTIVE'` ignores them; the Bed is held
by the unique indexes, which now cover `HELD`). A new `RoundPublication` service turns a round's HELD Allocations
ACTIVE and settles everyone else in one transaction. The old Round-2 offers are no longer created.

**Tech Stack:** Spring Boot 4 / Java 21, JdbcClient, Flyway (next: V178, V179), JUnit 5 + Testcontainers; React (web).

**Spec:** `docs/superpowers/specs/2026-12-04-two-round-assignment-design.md` (§6, §7; §2 D1–D4, D7–D10, D12, D13,
D15, D16). PR 1 (milestones and data, V177) is merged.

## Global Constraints

- Layer rules of `backend/CLAUDE.md`: ASG writes `asg_*` only; it asks APP through `Applications`, CFG through
  `TermCatalog`, BIL through `Billing`; side effects in NTF through events (`@TransactionalEventListener` after commit).
- Never edit an applied migration; new ones are `V178__asg_two_round_engine.sql`, `V179__ntf_two_round.sql`.
- Every new user-facing error message gets its line in `i18n/messages_vi.txt` (`MessagesTest`); every new web text
  its Vietnamese line in `web/src/i18n`.
- Test ids continue: TC-ASG from 719, TC-APP from 030. One id, one test.
- Statuses UPPER_SNAKE in the DB; `HELD` fits `asg_allocation.status VARCHAR(10)`.
- Refunds of a Deposit always go through `Billing.refundInFull(invoiceId, "APPLICATION_CANCEL", appId, reason)`, which
  refunds an Invoice once.
- Balance deadline at publication: `AssignmentService.balanceDueAt(term, now, fees.balanceDays(), fees.lateMinHours())`
  (exists; D13).

## Rulings taken in this plan (the user sees them at review)

- **R1 — `HELD` status instead of `published_at` null** (spec §7 named the column as a builder's call). 150 reads
  filter `status = 'ACTIVE'` across 32 files; a new status hides held Allocations from all of them at once, while a
  column would need every one changed. Cost if wrong: a read that lists Allocations of any status could show a held
  one — Task 3 audits those reads.
- **R2 — left-out outcomes do not block a commit.** `NO_GROUP`, `NO_ROOM` (Round 1) and `NO_BED` (Round 2) are stored as
  left out and resolved (`waitlisted = TRUE`, `resolved = TRUE`, `resolution_key = 'LEFT_OUT'`); the Manager may still
  place such a student by hand (resolve). `NOT_ELIGIBLE` and `PARTNER_NOT_READY` stay blocking, as today.
- **R3 — at publication, every Approved Application of the round that the committed run did not place** is left out
  (Not placed in Round 1, cancelled with a refund in Round 2), including ones approved after the run. Publication is
  refused while a run of the round is uncommitted, and refused when the round has Approved Applications but no
  committed run (so nobody is left out by mistake).
- **R4 — a Round-1 run, commit or publication needs the Term's Round-2 milestones** (spec §10: the Admin sets them
  before Round 1 is published), because Not-placed students are told the Round-2 deadline.
- **R5 — dry runs skip the timing checks** (they only preview).
- **R6 — a pair in a Room Type that is not 2-bed is split into two single students** (invitations are 2-bed only from
  PR 3 on; older pairs may exist).
- **R7 — the old Round 2 is retired here:** no offer at commit, `GET /round2` and `POST /round2/run` removed with their
  web card. Students' answers to offers already open (`Round2Service`) still work (spec §10).
- **R8 — a minimal web change ships with this PR** (round switch on Run, a "Publish round" card): without it, a commit
  in production would hide its Allocations with no way to show them until PR 4.

## Review Focus

1. A held Allocation shown by a read that does not filter by status (student history, Room hub, Manager's residents
   list) — Task 3, TC-ASG-733.
2. Two Managers publishing the same round at once — Task 4, TC-ASG-741 (the publication marker is set first by a
   conditional UPDATE; the second gets 409).
3. An Application cancelled or rejected between commit and publication — its HELD Allocation is cancelled, not made
   ACTIVE — Task 4, TC-ASG-742.
4. Round 1 with pairs and singles of one kind competing for the last empty Room — Task 1, TC-ASG-722.
5. A Balance issued hours before the "Balance due" milestone — at least 72 h — Task 4, TC-ASG-739.

---

### Task 1: Engine Round 1 — full groups in empty Rooms

**Files:**
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/assignment/AssignmentEngine.java`
- Modify: `backend/src/main/java/vn/fpt/campusstay/service/assignment/EngineMatchingPreviewer.java` (call `runRound1`)
- Test: `backend/src/test/java/vn/fpt/campusstay/service/assignment/AssignmentEngineTest.java`

**Interfaces:**
- Produces: `record Applicant(…, String ineligibleReason, boolean fromRound1)` (new last component);
  `record Placement(…, String reason, boolean leftOut)` (new last component);
  `List<Placement> runRound1(List<Applicant> applicants)`; the old `run(…)` is deleted.
  Left-out issues: `NO_GROUP` reason "Not enough students chose this kind of Room to fill one.", `NO_ROOM` reason
  "No empty Room of this kind is left.", both tone `WARNING`, `leftOut = true`.

Algorithm (spec §6 Round 1), per gender × Room Type × Room Class, C = Beds per Room of the Type, empty Rooms = Rooms
whose Beds are all free and that have no occupant, sorted by Room code:
1. `NOT_ELIGIBLE` and `PARTNER_NOT_READY` as today (blocking, not left out).
2. Units in order (`order()`): a single, or a pair when C = 2 (ranked by its later-ranked member; R6 otherwise).
3. Walk the units with a buffer of singles: a pair takes one Room; the buffer takes one Room when it holds C singles.
   When no empty Room is left, every remaining unit and the buffer are `NO_ROOM`. At the end, singles left in the
   buffer are `NO_GROUP`.
4. Rooms: pairs take the lowest codes in rank order, then single groups. Split the chosen singles: each Room starts with
   the best-ranked unplaced single and takes, one at a time, the single with the best `fit(a, members)` (ties by rank)
   until it has C. A placement's fit is its fit with the other members (LOW_FIT info as today).

- [ ] **Step 1: Write the failing tests** (2-bed Room Type unless said; helper builds Beds/Applicants as the file does)
  - TC-ASG-719 `round1PlacesOnlyFullGroups`: 5 M singles, 3 empty 2-bed Rooms → 4 placed in 2 Rooms, the last-ranked
    one `NO_GROUP`, `leftOut`.
  - TC-ASG-720 `round1SkipsRoomsSomeoneHolds`: 2 singles, the only Room has an occupant → both `NO_ROOM`.
  - TC-ASG-721 `round1LeavesTheLastRankedWhenRoomsRunOut`: 6 singles, 2 empty Rooms → ranks 1–4 placed, 5–6 `NO_ROOM`.
  - TC-ASG-722 `round1RanksAPairByItsLaterMember`: singles ranked 1, 2, a pair ranked 0 and 3, one empty Room → the
    two singles placed, both pair members `NO_ROOM`.
  - TC-ASG-723 `round1SplitsByFitNotByRank`: A(major X, rank 0), B(Y, 1), C(X, 2), D(Y, 3), 2 Rooms → {A, C}, {B, D}.
  - TC-ASG-724 `round1PriorityDecidesWhoGetsIn`: 3 singles, 1 Room, rank 2 has the best fit with rank 0 → ranks 0
    and 1 placed.
  - Existing tests of `run(…)` that state the old rule (started Rooms first, lone students placed) are rewritten to
    `runRound1` with the new expectations or deleted when Task 2 covers them; say which in the commit message.
- [ ] **Step 2: Run** `mvn -o -q test -Dtest=AssignmentEngineTest` — Expected: compile failure (`runRound1` missing).
- [ ] **Step 3: Implement** `runRound1` as above; keep `placeSingle` (conflict resolution) unchanged.
- [ ] **Step 4: Run** the same command — Expected: PASS.
- [ ] **Step 5: Commit** `feat(asg): Round 1 places full groups in empty Rooms only`.

### Task 2: Engine Round 2 — free Beds first, then empty Rooms

**Files:** `AssignmentEngine.java`, `AssignmentEngineTest.java`

**Interfaces:**
- Consumes: Task 1's `Applicant.fromRound1`, `Placement.leftOut`.
- Produces: `List<Placement> runRound2(List<Applicant> applicants)`; left-out issue `NO_BED`, reason "No free Bed of
  the chosen kind was left.", tone `WARNING`, `leftOut = true`.

Order: `fromRound1` first, then `order()`. Pairs: an empty 2-bed Room only (Phase B). Singles: Phase A = the free Bed
with the best fit in Rooms of their kind that had an occupant when the engine was built; Phase B = empty Rooms of
their kind, Rooms opened in this run first (best fit), then the lowest Room code. The engine keeps the set of Rooms
occupied at construction to tell A from B.

- [ ] **Step 1: Write the failing tests**
  - TC-ASG-725 `round2FillsHeldRoomsBeforeEmptyOnes`: a 4-bed Room with 3 occupants and an empty 4-bed Room, 1 student
    → the held Room.
  - TC-ASG-726 `round2OpensAnEmptyRoomPartly`: only an empty 4-bed Room, 1 student → placed.
  - TC-ASG-727 `round2PlacesMoversBeforeNewStudents`: one free Bed; a new student ranked 0 with the earlier Deposit and
    a mover ranked 5 → the mover placed, the new student `NO_BED`.
  - TC-ASG-728 `round2KeepsOpenedRoomsTogether`: 2 students, 2 empty 4-bed Rooms → same Room, the lowest code.
  - TC-ASG-729 `round2PairNeedsAnEmptyTwoBedRoom`: a pair, only a held 2-bed Room with one free Bed → both `NO_BED`.
- [ ] **Step 2: Run** `mvn -o -q test -Dtest=AssignmentEngineTest` — Expected: compile failure.
- [ ] **Step 3: Implement** `runRound2`.
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit** `feat(asg): Round 2 fills free Beds first, then empty Rooms`.

### Task 3: Runs by round, commit holds the Beds

**Files:**
- Create: `backend/src/main/resources/db/migration/V178__asg_two_round_engine.sql`
- Modify: `service/application/Applications.java`, `service/application/JdbcApplications.java`
- Modify: `service/assignment/AssignmentService.java`, `EngineFactory.java`, `JdbcBedOccupancy.java`,
  `repository/assignment/RunStore.java`, `controller/assignment/AssignmentController.java`, `i18n/messages_vi.txt`,
  `src/test/resources/db/test-seed/R__test_seed.sql` (SP27: `round2_closes_at` `2026-11-29 16:59:00+00`,
  `round2_results_by` `2026-12-03 01:00:00+00`; FA26 stays without Round 2)
- Test: `backend/src/test/java/vn/fpt/campusstay/TwoRoundRunIT.java` (create)

V178:
```sql
ALTER TABLE asg_run ADD COLUMN round SMALLINT NOT NULL DEFAULT 1 CHECK (round IN (1, 2));
-- HELD: committed, waiting for the round's publication (spec §7); holds its Bed, invisible to every ACTIVE read.
ALTER TABLE asg_allocation DROP CONSTRAINT asg_allocation_status_check;   -- name checked against V5 first
ALTER TABLE asg_allocation ADD CONSTRAINT ck_alloc_status CHECK (status IN ('HELD', 'ACTIVE', 'ENDED', 'CANCELLED'));
ALTER TABLE asg_allocation DROP CONSTRAINT ck_alloc_ended;
ALTER TABLE asg_allocation ADD CONSTRAINT ck_alloc_ended CHECK ((status IN ('HELD', 'ACTIVE')) = (ended_at IS NULL));
DROP INDEX ux_alloc_bed_term;      CREATE UNIQUE INDEX ux_alloc_bed_term ON asg_allocation (bed_id, term_id) WHERE status IN ('HELD', 'ACTIVE');
DROP INDEX ux_alloc_student_term;  CREATE UNIQUE INDEX ux_alloc_student_term ON asg_allocation (student_id, term_id) WHERE status IN ('HELD', 'ACTIVE');
```

**Interfaces:**
- Produces: `Applications.Candidate` gains `int round, boolean fromRound1` (last components; `fromRound1` = round 2
  and an `app_application_event` with status `NOT_PLACED` exists); `List<Candidate> approved(long termId, int round)`
  replaces `approved(long termId)`; `RunStore.Run` gains `int round`;
  `AssignmentService.start(Long termId, boolean dryRun, Integer round)` (null = 1 until Round 1 is published, else 2);
  `AssignmentService.submit(String runCode, String blockCode)` and `approve(String runCode, String blockCode)` (no
  `reason`; the request body may still carry it and it is ignored); runs list and proposal responses carry `round`.

Start (real runs only, R5): round 1 — `ROUND2_MILESTONES_MISSING` (409, "Set the Round 2 milestones of {term} before
the assignment.") when the Term has none (R4), `ROUND_NOT_CLOSED` (409, "Round {n} registration of {term} is open
until {date}. Run the assignment after it closes.") before `registrationClosesAt`, `ROUND_PUBLISHED` (409, "Round
{n} of {term} is already published.") once published, plus today's renewal checks; round 2 — `NO_ROUND2` (409, "{term}
has no Round 2.") without milestones, `ROUND1_NOT_PUBLISHED` (409, "Publish Round 1 of {term} before running Round
2.") before Round 1 is published (D16), `ROUND_NOT_CLOSED` before `round2ClosesAt`, `ROUND_PUBLISHED`. The engine mode
follows the round; left-out placements are stored as R2 says.

Commit (`approve`): inserts `asg_allocation` rows with `status = 'HELD'`; no `applications.allocated`, no Balance, no
`AllocationCreated`, no `round2.offer`; `early(…)` and `ASSIGNMENT_EARLY` are removed. `Approved(allocated,
waitlisted)` keeps its JSON names (placed, left out) until PR 4.

Held Beds count as taken everywhere a Bed's availability is decided: `EngineFactory` (`status IN ('HELD','ACTIVE')`),
the "Bed taken since the run" check in `submit`, `JdbcBedOccupancy.bedsPromised`, and every move or placement target
check — find them with `grep -rn "asg_allocation" src/main/java | grep -v "status = 'ACTIVE'"` plus the `NOT EXISTS`
availability queries, and list in the commit message each read that does not filter by status and what it now does
with HELD rows (it must not show them to students, Staff or reports).

- [ ] **Step 1: Write the failing tests** in `TwoRoundRunIT` (`@DirtiesContext(AFTER_CLASS)`; a Term built for the
  class by SQL with dates relative to now, Block A, applications through `ApplyFlow`, as `AssignmentAuditIT` does)
  - TC-ASG-730 `roundOneRunWaitsForRegistrationToClose`: registration closes tomorrow → 409 `ROUND_NOT_CLOSED`; a dry
    run → 200.
  - TC-ASG-731 `roundTwoRunWaitsForRoundOnePublication`: `{"round":2}` → 409 `ROUND1_NOT_PUBLISHED`; for a Term
    without Round-2 milestones → 409 `NO_ROUND2`.
  - TC-ASG-732 `commitHoldsTheBedsUntilPublication`: 2 students of a 2-bed kind, run, commit Block A → their
    Allocations are `HELD`, Applications stay `Approved`, no Balance Invoice, `/students/me/allocation` has no
    allocation.
  - TC-ASG-733 `heldAllocationsStayOutOfEveryList`: after that commit, the Manager's Room hub residents, the
    Staff residents list and the student's Application page show no Room; a Room Class change of that Room is refused
    (Beds promised).
  - TC-ASG-734 `roundOneLeavesALoneStudentOut`: one student of a kind → the run's item is left out (`NO_GROUP`), the
    Block commits without resolving it.
  - TC-ASG-735 `roundOneNeedsRoundTwoMilestones`: Term without them → run 409 `ROUND2_MILESTONES_MISSING`.
- [ ] **Step 2: Run** `mvn -o -q verify -Dit.test=TwoRoundRunIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
  — Expected: failures (no `round`, commit allocates ACTIVE).
- [ ] **Step 3: Implement** V178, the port changes, start/commit, the held-Bed checks, `messages_vi.txt` lines.
- [ ] **Step 4: Run** the same command — Expected: PASS.
- [ ] **Step 5: Commit** `feat(asg): runs by round; a commit holds its Beds until publication`.

### Task 4: Publish a round

**Files:**
- Create: `service/assignment/RoundPublication.java`, `event/ApplicationNotPlaced.java`, `event/NoBedLeft.java`,
  `service/application/NoBedRefunds.java`, `db/migration/V179__ntf_two_round.sql`
- Modify: `service/setting/TermCatalog.java` + `JdbcTermCatalog.java`, `Applications.java` + `JdbcApplications.java`,
  `service/application/Round2Service.java` (uses `NoBedRefunds`), `service/notification/StudentNotificationListener.java`,
  `controller/assignment/AssignmentController.java`, `i18n/messages_vi.txt`, `tools/postman/api-contract.md`
- Test: `backend/src/test/java/vn/fpt/campusstay/RoundPublicationIT.java` (create)

**Interfaces:**
- Produces:
  - `TermCatalog.markRoundPublished(long termId, int round, Instant at) → boolean` (CFG: `UPDATE cfg_term SET
    round{n}_published_at = :at WHERE id = :id AND round{n}_published_at IS NULL`; false when already set).
  - `Applications.notPlaced(long applicationId, String reason)` (Approved → `NOT_PLACED`, event row with status
    `NOT_PLACED`, visible to the student).
  - `Applications.cancelNoBed(long applicationId, String text) → long` (Approved → Cancelled, 100 % of the paid Deposit
    through `refundInFull`; -1 when not Approved) — the body of `Round2Service.cancelWithoutBed` moved to
    `NoBedRefunds.cancel(long applicationId, Set<String> from, String text)`, used by both.
  - `record ApplicationNotPlaced(long applicationId, String applicationCode, long studentId, String termName,
    String reason, Instant chooseBy)`; `record NoBedLeft(long applicationId, String applicationCode, long studentId,
    String termName, long refund)`.
  - `RoundPublication.publish(long termId, int round) → Published(int placed, int notPlaced, int cancelled, boolean late)`;
    `RoundPublication.status(long termId) → List<RoundStatus(int round, Instant closesAt, Instant deadline,
    Instant publishedAt, String runStatus)>`.
  - `POST /assignment-rounds/{termId}/{round}/publish` (Manager, `APPROVE_ASSIGNMENT`) → `Published`;
    `GET /assignment-rounds?termId=` (`RUN_ASSIGNMENT`) → `{ items: [RoundStatus] }`.
- NTF templates (V179, both languages, push): `NOT_PLACED` "No Room for you in Round 1 yet" — "No roommates or
  suitable Room were found for you in {{term}}: {{reason}} Choose Round 2 or a full Deposit refund by {{until}}. With
  no answer by then, the Application is cancelled and the Deposit refunded in full."; `NO_BED_LEFT` "Your Application
  is cancelled" — "No Bed was left for you in {{term}} Round 2. Your Deposit of {{amount}} is refunded in full after a
  Manager approves." Vietnamese written alongside.

`publish` in one transaction, in this order:
1. `currentUser.require(APPROVE_ASSIGNMENT)`; Term published; round 2 needs Round 1 published (`ROUND1_NOT_PUBLISHED`)
   and milestones (`NO_ROUND2`); round 1 needs milestones (R4).
2. `now < round close` → 409 `ROUND_NOT_CLOSED`. A live (uncommitted) run of the round → 409 `ROUND_NOT_COMMITTED`
   ("Commit every Block of {run} before publishing."). Approved Applications of the round and no committed run → 409
   `ROUND_NOT_RUN` ("Run and commit the assignment of Round {n} first.").
3. `markRoundPublished` false → 409 `ROUND_PUBLISHED` (this row lock serialises two Managers).
4. HELD Allocations of the round's committed runs: Application still Approved → `ACTIVE`, `applications.allocated`,
   `billing.issueBalance` (price as `approve` computes it today; due = `balanceDueAt(…)`), `AllocationCreated`;
   otherwise → `CANCELLED` (`ended_at = now`, end reason as the V120 check allows for a cancellation).
5. Approved Applications of the round left: round 1 → `notPlaced(reason)` (the run item's reason, else "No Bed was
   proposed in Round 1.") + `ApplicationNotPlaced(chooseBy = round2ClosesAt)`; round 2 → `cancelNoBed` + `NoBedLeft`.
6. Audit `ROUND_PUBLISHED` (tone SUCCESS, or WARNING with `late: true` when now is after the round's deadline:
   `resultsPublishedAt` for 1, `round2ResultsBy` for 2), details placed / notPlaced / cancelled.

- [ ] **Step 1: Write the failing tests** in `RoundPublicationIT` (same fixture style as Task 3)
  - TC-ASG-736 `publishWaitsForEveryBlock`: run uncommitted → 409 `ROUND_NOT_COMMITTED`.
  - TC-ASG-737 `publishingRoundOneShowsRoomsAndTellsTheRest`: 3 students of a 2-bed kind, run, commit, publish → 2
    Allocations `ACTIVE`, Applications Allocated with a Balance Invoice, the third `Not placed` with a `NOT_PLACED`
    notification; `GET /assignment-rounds` shows round 1 published.
  - TC-ASG-738 `latePublicationIsAudited`: deadline yesterday → 200 and an audit entry with `late`.
  - TC-ASG-739 `balanceGetsTheMinimumTimeToPay`: "Balance due" in 2 hours → Balance due = now + 72 h (±1 min).
  - TC-ASG-740 `roundTwoCancelsAndRefundsWhoIsLeft`: after Round 1, a Round-2 Application (round 2 set by SQL, as PR 3
    will) with no free Bed → Cancelled, one refund of 100 % of the Deposit linked to the Deposit Invoice; publishing
    again → 409 `ROUND_PUBLISHED`.
  - TC-ASG-741 `roundIsPublishedOnce`: two publishes of round 1 → the second 409 `ROUND_PUBLISHED`, Balances issued once.
  - TC-ASG-742 `cancelledBeforePublicationLosesTheHeldBed`: commit, the student cancels the Application, publish → that
    Allocation `CANCELLED`, no Balance.
  - TC-APP-030 `notPlacedStudentSeesTheChoiceDeadline`: the student's Application page after TC-ASG-737 shows status
    `Not placed` and the event text.
- [ ] **Step 2: Run** `mvn -o -q verify -Dit.test=RoundPublicationIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
  — Expected: 404s / compile failure.
- [ ] **Step 3: Implement** the port methods, `NoBedRefunds`, events and listener, V179, `RoundPublication`, endpoints,
  contract entries (A-section next free number), `messages_vi.txt`.
- [ ] **Step 4: Run** the same command plus `-Dit.test=Round2IT` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(asg): publish a round — Balances, Not placed, Round-2 refunds`.

### Task 5: Retire the old Round 2 and move the existing tests to the two rounds

**Files:**
- Modify: `AssignmentService.java` (remove `round2(…)`, `runRound2(…)`, `Round2Status`, `Round2Run`, the
  `Round2Offers` dependency if unused), `AssignmentController.java` (remove `/round2`, `/round2/run`)
- Create: `backend/src/test/java/vn/fpt/campusstay/Rounds.java` — test helper: `publish(mvc, manager, termId, round)`
  through the endpoint, then `reopen(jdbc, termId)` sets both `round{1,2}_published_at` back to null so the next test
  of a shared context can run Round 1 again (test seed only).
- Modify the tests that run and commit: `AssignmentIT`, `AssignmentRulesIT`, `AssignmentAuditIT`, `Round2IT`, `DeskIT`,
  `MilestoneOrderIT`, `RenewalIT`, `StayFlow.runRound1`, `regression/AssignmentRegressionIT`,
  `regression/DecisionRulesIT`, `regression/RegressionSupport`, `regression/Wave3AssignmentRegressionIT`,
  `Wave3QaLoadIT`, `Wave3QaRegressionIT`.

Rules for the move: a test that expects a Room after a commit publishes the round (`Rounds.publish`); a test that places
a lone student uses a full group of its kind, or Round 2 when the test is about filling a free Bed; tests of
`ASSIGNMENT_EARLY`, of offers made at commit and of `/round2/run` are deleted (spec D15, R7) and listed in the commit
message; `Round2IT` keeps the student's answer to an offer, with the offer written through `Applications.offerRound2`.

- [ ] **Step 1:** Remove the old Round-2 code; run `mvn -o -q test-compile` — Expected: compile errors only in the
  listed tests.
- [ ] **Step 2:** Move each listed test by the rules; for each, run it alone (`-Dit.test=<Class>`) — Expected: PASS.
- [ ] **Step 3: Run** the whole suite in the background: `mvn -o verify` — Expected: `BUILD SUCCESS`, 0 failures.
- [ ] **Step 4: Commit** `refactor(asg): retire Round-2 offers at commit; tests use the two rounds`.

### Task 6: Web — run by round and publish

**Files:**
- Modify: `web/src/api/endpoints.js` (remove `round2`, `runRound2`; add `assignmentRounds(termId)`,
  `publishRound(termId, round)`), `web/src/pages/staff/AssignmentRuns.jsx` (the Round 2 card becomes a "Results" card:
  one row per round with its close, deadline, status and a "Publish round N" button enabled when the round's run is
  committed and registration closed; the Run button sends the round shown by a Round 1 / Round 2 switch),
  `web/src/pages/staff/ProposalReview.jsx` (commit no longer sends `reason`; the "commit early" field is removed),
  `web/src/i18n/vi-pages.js`.

- [ ] **Step 1:** Make the changes; every new English text gets its Vietnamese line.
- [ ] **Step 2: Run** `npm run build` in `web/` — Expected: built, no error.
- [ ] **Step 3: Run** the e2e suite where it covers assignment (`web/e2e`, CI runs it) — Expected: the specs that commit
  a run are updated to publish (`apply-pay-confirm.spec.js` only if it commits).
- [ ] **Step 4: Commit** `feat(web): run and publish assignment rounds`.

---

Out of this PR (PR 3): the student's choice (Round-2 form, Refund), Round-2 registration for new students (sets
`round = 2`), roommate invitations limited to 2-bed Rooms, approving a Round-1 Application after publication, the jobs
(cancel Not-placed at Round-2 close, reminders, publication warnings). PR 4: mobile, the rest of the web, demo stages.
