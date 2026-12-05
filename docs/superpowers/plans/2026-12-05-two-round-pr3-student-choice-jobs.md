# Two-round assignment, PR 3: student choice, Round-2 registration and jobs — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** a Not-placed student can move to Round 2 or take the Deposit back, new students can apply during Round-2 registration, and the jobs cancel and refund students who never answered, remind them, and warn Managers before a publication deadline.

**Architecture:** this is backend only. The web, mobile and demo work is PR 4.
- APP owns the choice. The move to Round 2 goes in `ApplicationService`, and the refund goes through the existing `Round2Service.withdraw`, widened to accept `NOT_PLACED`.
- The Round-2 registration window is `[results_published_at, round2_closes_at)`. `TermSummary.registrationOpen` now covers both windows.
- The jobs extend `ApplicationExpiryJob`, plus one ASG step in a new `RoundDeadlineJob`.

**Tech Stack:** Spring Boot 4 / Java 21, JdbcClient, Flyway, Testcontainers ITs.

**Spec:** `docs/superpowers/specs/2026-12-04-two-round-assignment-design.md` (§2 D4–D7, D10, D16; §5; §8; §11).

## Global Constraints

- Every number that is a business rule comes from `cfg_parameter`: the reminder days and the warning hours.
- Every new user-facing message needs its line in `i18n/messages_vi.txt`. Every notification template needs an English and a Vietnamese version, with push on.
- A student who leaves without a Bed gets **100 %** of the Deposit back through `NoBedRefunds.cancel`, linked to the Deposit Invoice so it is refunded once only.
- Test ids continue from the highest used: TC-APP-031…, TC-ASG-743…, TC-NTF-503….
- Applied migrations are never edited. This PR adds **V180**.

## Review Focus

1. **The choice after Round-2 registration closed.** Moving to Round 2 or asking a refund at or after `round2_closes_at` must answer 409. The job may already have cancelled the Application.
2. **An invited pair after Round 1.** Moving one member to Round 2 breaks the pair for both, and both are then matched automatically. The other member stays Not placed with their own choice.
3. **A Round-2 form with a dearer Room.** `term_price` changes and `deposit_amount` does not. The Balance at publication is the new price minus the Deposit, which PR 2's `placeHeld` already does.
4. **Running the job twice.** It must not refund or notify twice. This relies on the status transition and the reminder counter.
5. **A late Round-1 publication.** Round-2 registration still opens on its date (D16), and the Not-placed choice stays open until Round-2 registration closes.

---

### Task 1: Round-2 registration and Applications

**Files:**
- Modify:
  - `service/setting/JdbcTermCatalog.java`: `open` becomes true inside Round-1 **or** Round-2 registration.
  - `service/application/ApplicationService.java`: `create` and `insert` take the round.
  - `service/application/ApplicationGenderLock.java`: add `'NOT_PLACED'` to the status list.
  - `service/application/ApplicationReviewService.java`: add `NOT_PLACED` to `COUNTED` and to the "not enrolled" status list.
- Test: `src/test/java/vn/fpt/campusstay/Round2RegistrationIT.java`

**Interfaces:**
- Produces: `app_application.round` is 2 for an Application created when now ≥ `results_published_at`, and 1 otherwise.

- [ ] **Step 1: Write the failing tests**
  - **TC-APP-031** `newStudentAppliesInRound2`: a Term in Round-2 registration (Round 1 published, now in `[results_published_at, round2_closes_at)`). `POST /applications` answers 201. The row has `round = 2`, and after a Manager approves it, it is APPROVED with round 2.
  - **TC-APP-032** `noApplicationBetweenTheRounds`: now between Round-1 close and `results_published_at`. `POST /applications` answers 409 `REGISTRATION_CLOSED`.
  - **TC-APP-033** `notPlacedStudentCannotApplyAgain`: a student whose Application is NOT_PLACED. `POST /applications` answers 409 `NOT_ELIGIBLE`, because they already have a live Application.
  - **TC-APP-034** `notEnrolledRejectsNotPlaced`: publishing `StudentNotEnrolled` for a NOT_PLACED student rejects the Application.
- [ ] **Step 2:** Run with `mvn -o -q verify -Dit.test=Round2RegistrationIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`. Expected: TC-APP-031 and TC-APP-034 fail.
- [ ] **Step 3: Implement.**
  - `JdbcTermCatalog`: `open = inRound1 || (round2ClosesAt != null && !now.isBefore(resultsPublishedAt) && now.isBefore(round2ClosesAt))`.
  - `ApplicationService.create`: `int round = term.round2ClosesAt() != null && !now.isBefore(term.resultsPublishedAt()) ? 2 : 1`, written by `insert`.
- [ ] **Step 4:** Run the same test. Expected: PASS.
- [ ] **Step 5:** Commit `feat(app): Round-2 registration for new students`.

### Task 2: The Not-placed choice

**Files:**
- Modify:
  - `service/application/ApplicationService.java`: new method `toRound2(String idOrCode, Round2Choice choice)`.
  - `controller/application/ApplicationController.java`: new route `POST /applications/{id}/round2`.
  - `service/application/Round2Service.java`: `withdraw` accepts `NOT_PLACED` as well as `WAITLISTED`, still answering `NOT_WAITLISTED` for any other status, and refunds the paid Deposit in full.
  - `service/application/StudentApplicationQueries.java`: the detail gets `notPlaced` and a timeline case `NOT_PLACED`.
  - `tools/postman/api-contract.md` (A-85)
  - `i18n/messages_vi.txt`
- Test: `src/test/java/vn/fpt/campusstay/NotPlacedChoiceIT.java`

**Interfaces:**
- Produces:
  - `record Round2Choice(Long roomTypeId, Long roomClassId, Preferences preferences)`
  - `record MovedToRound2(String applicationId, long termPrice, long depositPaid)`
  - Detail field `notPlaced: { reason, chooseBy (Instant), depositPaid (long) }`, null unless NOT_PLACED.

- [ ] **Step 1: Write the failing tests**
  - **TC-APP-035** `notPlacedMovesToRound2`: the same Room Type gives 200. The Application becomes APPROVED with round 2, and `ApplicationStore.find(..).fromRound1()` is true. The Deposit Invoice is unchanged and still Paid. The event "Moved to Round 2" is written.
  - **TC-APP-036** `round2ChoiceChangesThePrice`: another Room Class changes `term_price` to that Class's price, and `deposit_amount` stays the same.
  - **TC-APP-037** `notPlacedTakesTheRefund`: `POST /applications/{id}/withdraw` answers 200 with `refund` = the Deposit paid. The Application is CANCELLED, and one refund request is linked to the Deposit Invoice. A second call answers 409.
  - **TC-APP-038** `choiceClosedAfterRound2Registration`: with now ≥ `round2_closes_at`, both actions answer 409 `ROUND2_CLOSED`.
  - **TC-APP-039** `movingBreaksThePair`: one member of an invited pair moves. Both Applications become `roommate_mode = 'AUTO'` with no partner, and the other stays NOT_PLACED.
  - **TC-APP-040** `otherStudentsApplicationIs404`: another student's Application answers 404.
  - **TC-APP-041** `detailShowsTheChoice`: `GET /students/me/applications/{id}` for a NOT_PLACED Application returns a `notPlaced` block with the reason, `chooseBy = round2_closes_at` and `depositPaid`.
- [ ] **Step 2:** Run `NotPlacedChoiceIT`. Expected: FAIL (404 route, wrong status).
- [ ] **Step 3: Implement `toRound2`.**
  - Check the student and that the status is NOT_PLACED (else 409 `NOT_NOT_PLACED`, "Only a Not-placed Application can move to Round 2.").
  - Check that now < `round2_closes_at` (else 409 `ROUND2_CLOSED`, "Round 2 registration of {term} closed on {when}.").
  - Validate the Type and Class as `create` does. Preferences apply to 2-bed Types only. Invitations are not offered.
  - Run one UPDATE of `room_type_id`, `room_class_id`, `term_price`, `surcharge_rate`, `roommate_preferences`, `status = 'APPROVED'`, `round = 2`.
  - Write the event "Moved to Round 2".
  - If the Application had a partner, break the pair on both rows. Use `dropRoommate` for the partner, after setting its `partner_application_id` to null.
  - `withdraw` refuses with `ROUND2_CLOSED` past `round2_closes_at` for a NOT_PLACED Application.
- [ ] **Step 4:** Run `NotPlacedChoiceIT`. Expected: PASS.
- [ ] **Step 5:** Commit `feat(app): Not-placed students choose Round 2 or a refund`.

### Task 3: Jobs and the Manager warning

**Files:**
- Create:
  - `db/migration/V180__two_round_jobs.sql`
  - `event/NotPlacedReminder.java`
  - `event/NotPlacedExpired.java`
  - `event/RoundResultsDue.java`
  - `service/assignment/RoundDeadlineJob.java`
- Modify:
  - `service/application/ApplicationExpiryJob.java`
  - `service/application/ApplicationService.java`: `expireNotPlaced()` and `remindNotPlaced()`.
  - `service/setting/TermCatalog.java` and `JdbcTermCatalog.java`: `markRoundWarned`.
  - `service/notification/StudentNotificationListener.java`
  - `service/notification/RenewalNotificationListener.java`: Managers, via `users.activeUserIds("MANAGER")`.
  - `service/report/DashboardService.java`: the Manager's `waiting` gets a "round-results" attention.
- Test: `src/test/java/vn/fpt/campusstay/TwoRoundJobsIT.java`

**Interfaces:**
- V180 adds:
  - `app_application.not_placed_reminders SMALLINT NOT NULL DEFAULT 0`
  - `cfg_term.round1_warned_at TIMESTAMPTZ` and `cfg_term.round2_warned_at TIMESTAMPTZ`
  - The parameters `round2.reminder_first_days` (INT, 3), `round2.reminder_second_days` (INT, 1) and `assignment.publish_warn_hours` (INT, 48), group 'Assignment', with the columns of V42's `stay.escalate_before_hours`.
  - The templates `NOT_PLACED_REMINDER`, `NOT_PLACED_EXPIRED` and `ROUND_RESULTS_DUE`, in English and Vietnamese, with push on.
- `boolean TermCatalog.markRoundWarned(long termId, int round, Instant at)`: a conditional UPDATE `… IS NULL`.
- `record NotPlacedReminder(long applicationId, String applicationCode, long studentId, String termName, Instant chooseBy)`
- `record NotPlacedExpired(long applicationId, String applicationCode, long studentId, String termName, long refund)`
- `record RoundResultsDue(long termId, String termName, int round, Instant deadline)`

- [ ] **Step 1: Write the failing tests** (they call the job methods directly, as `RenewalIT` does)
  - **TC-APP-042** `notPlacedCancelledWhenRound2Closes`: with now ≥ `round2_closes_at`, `expireNotPlaced()` cancels the Application with a 100 % refund request and one `NOT_PLACED_EXPIRED` notification. A second run changes nothing.
  - **TC-APP-043** `notPlacedRemindedTwice`: 3 days before the close, `remindNotPlaced()` sends one notification. Running it again sends nothing. At 1 day before, it sends the second. The counter ends at 2.
  - **TC-ASG-743** `managersWarnedBeforePublicationDeadline`: Round 1 is unpublished and its deadline is within 48 h. `RoundDeadlineJob.warn()` sends one `ROUND_RESULTS_DUE` per active Manager, and a second run sends none.
  - **TC-ASG-744** `noWarningOncePublished`: once the round is published, no warning is sent.
  - **TC-ASG-745** `dashboardShowsRoundResultsDue`: inside the window, the Manager dashboard's `waiting` lists "Round 1 results due".
- [ ] **Step 2:** Run `TwoRoundJobsIT`. Expected: FAIL to compile, because the methods do not exist yet.
- [ ] **Step 3: Implement.**
  - **`expireNotPlaced`:** take the NOT_PLACED Applications of Terms whose `round2_closes_at <= now`, `FOR UPDATE SKIP LOCKED`. Call `NoBedRefunds.cancel(id, Set.of("NOT_PLACED"), "No choice made before Round 2 registration closed")` and publish `NotPlacedExpired` when it returns ≥ 0.
  - **`remindNotPlaced`:** stage = 2 if ≤ second days are left, 1 if ≤ first days, else 0. Send when stage > `not_placed_reminders`, then store the stage. This is the `PaymentReminders.sendDue` pattern.
  - **`RoundDeadlineJob.warn`:** for each published Term and round that is unpublished, with a deadline that is non-null and with `deadline - warn_hours <= now`, call `markRoundWarned`. When it returns true, publish `RoundResultsDue`.
  - **Scheduling:** `@Scheduled(fixedDelayString = "${campusstay.asg.round-deadline-interval:15m}")` through `ScheduledJobs.runCounting`, with a `CatchUpJob` (Vietnamese "Hạn công bố kết quả đợt", English "Round results deadlines").
  - **`ApplicationExpiryJob`:** also calls the two APP methods.
- [ ] **Step 4:** Run `TwoRoundJobsIT`. Expected: PASS.
- [ ] **Step 5:** Commit `feat: two-round jobs — Not-placed deadline, reminders, Managers' warning`.

### Task 4: Full verify and PR 3

- [ ] Run the contract entries A-85 (the routes, the `notPlaced` detail field and `withdraw` for Not placed) and the messages_vi lines. `MessagesTest` must pass.
- [ ] Run the full suite `mvn -o verify` in the background. Expected: BUILD SUCCESS.
- [ ] Self-review the whole branch, push `feat/two-round-pr3`, open PR 3, report CI and ask before merging.

## Left out on purpose

- Roommate invitations in the Round-2 choice. The pair is broken, and both students are matched automatically.
- Removing `Round2Service.expire` and `endWaitlists`. Old offers and waitlists of earlier Terms still run out through them, and they are deleted once none are left (spec §10).
- Student web, mobile and demo stages: these are PR 4.
