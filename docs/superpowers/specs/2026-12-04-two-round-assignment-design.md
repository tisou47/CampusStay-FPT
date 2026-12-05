# Two-round assignment (workflow 4 redesign)

Date: 04/12/2026. Status: approved by the user in conversation (04/12/2026); this document writes it down.
Replaces: Round 1 as one best-fit pass that fills started Rooms first, the Waitlisted status, Round-2 offers (held
options, `round2.offer_hours`, `round2.max_options`), the Manager's "Run Round 2" and the end of the waitlist at
check-in.

## 1. Intent

New students should move into **new Rooms together**: Round 1 fills only Rooms nobody keeps for the Term, and only
with **full groups** of students who match. Beds that continuing residents leave free inside their Rooms are filled
on purpose in **Round 2**, which also takes whatever empty Rooms are left. A student Round 1 cannot place is told so
at once and chooses: go to Round 2 (with a form they may change) or get the whole Deposit back. Nobody waits on a
waitlist without knowing what happens next.

Success: no new student is put alone into a Room of strangers in Round 1; every Round-1 student who is not placed
gets a clear choice with a deadline; every student who ends without a Bed gets 100 % of the Deposit back.

Non-goals: changing the review (approve/reject), the Deposit rules, the next-Term request flow (M2–M7) or the
check-in. Anti-goals: two rounds running at once; a student losing money because the dormitory had no Bed; a
Balance deadline that leaves hours to pay.

## 2. Decisions (all the user's unless marked *[builder's call, approved]*)

| # | Decision |
|---|---|
| D1 | Round 1 uses only **empty Rooms**: no ACTIVE Allocation of the Term in the Room at run time (residents who ended, checked out or did not renew are gone). |
| D2 | Round 1 places only **full Rooms**: per gender × Room Type × Room Class, groups of exactly the Room Type's Bed count. |
| D3 | Who gets in: **priority group, then Deposit time**. Fit only splits the chosen students into Rooms. |
| D4 | Students left over (not a full group, or no empty Room of their kind) become **Not placed** and are told "No roommates / no suitable Room found" with two choices: **Go to Round 2** or **Refund**. |
| D5 | The choice is open until **Round-2 registration closes**. No answer by then → Application cancelled, **100 % Deposit refund**. No separate "3 days" parameter. |
| D6 | Going to Round 2 = submitting the Round-2 form, prefilled from Round 1, every field changeable (Room Type, Class, preferences). The paid Deposit carries over. *[builder's call, approved]* No second review: the Application was already approved. |
| D7 | Round 2 is also open to **new students**, who pay a Deposit as in Round 1 and are reviewed as usual, and are placed **after** the students moved from Round 1. |
| D8 | Round 2 places into **free Beds of Rooms someone keeps for the Term first**, then into **empty Rooms, partly filled if need be**. Any free Bed is used. |
| D9 | Students Round 2 cannot place: Application cancelled, **100 % Deposit refund**. |
| D10 | Roommate invitations exist **only for 2-bed Rooms**. A pair takes a whole 2-bed Room in either round; it ranks by the later-ranked of the two. *[builder's call for the rank, approved]* |
| D11 | The rounds never overlap: Round-1 publication deadline **is** the day Round-2 registration opens. |
| D12 | **Publication is a window**, not a date: a Manager publishes a round any time from its registration close to its publication deadline. |
| D13 | **One Balance deadline** for both rounds (the Term's "Balance due"), but never less than the minimum time to pay after publication: parameter `renewal.fee_min_hours` (72 h by default, label already says "Balance or next-Term fee", V176). |
| D14 | Next-Term fees are due (M7) **before Round 2 opens**, so Beds lost at M7 are in Round 2. |
| D15 | A round is run and committed only after its registration closed; "commit early with a reason" is removed. *[builder's call, approved]* |
| D16 | If Round 1 is published late (Managers warned from 48 h before the deadline): Round 2 still opens to new students on its date, Round 2 cannot be **run** until Round 1 is published, and Not-placed students may answer until Round-2 registration closes. *[builder's call, approved]* |
| D17 | **Registration close ends everything new of the round** (user, 05/12/2026): no Application, roommate invitation or payment claim after it. A Deposit and an invitation are due by the round's close at the latest (Deposit window or invitation hours, whichever ends first), so at close every unpaid Application expires and its Deposit Invoice (and QR) is voided. A claim made before close still waits for a Manager. |
| D18 | **A round runs only when every Application of the round is settled** (user, 05/12/2026): none left Awaiting Deposit, Awaiting Roommate, Submitted or Under review. Dry runs may preview before. |
| D19 | **A student cancels only while registration of the Application's round is open, and a paid Deposit is not refunded** (user, 05/12/2026; rule `CANCEL_BY_STUDENT`, 0 % by default, Admin may change it). This also holds for a Not-placed student who moved to Round 2. Refunds when the dormitory has no Bed stay 100 %. |

## 3. Actors

- **Student**: applies and pays the Deposit (Round 1 or 2); if Not placed, chooses Round 2 or Refund; pays the Balance.
- **Manager**: reviews, runs a round, resolves conflicts, commits each Block, **publishes the round**, decides refunds.
- **Admin**: sets the Term's milestones (order checked) and the minimum time to pay.
- **System jobs**: expire unpaid Applications (Deposit window), cancel Not-placed students who did not answer when
  Round-2 registration closes, remind (3 days and 1 day before that), forfeit unpaid Balances, warn Managers before a
  publication deadline.

## 4. Term milestones

Order enforced by the Term setup (wizard and Admin edit, `TermWizardService`, `AdminTermService`, `TermPlan`,
`TermTimelines`) and shown by the demo clock (`DemoClockService` columns):

```
M2 requests open < Round-1 registration opens < M3 requests close < Round-1 registration closes
  <= M4 requests decided < M5 reconciliation < M6 fees issued < M7 fees due
  <= Round-1 publication deadline (= Round-2 registration opens)
  < Round-2 registration closes < Round-2 publication deadline
  < Balance due < check-in opens
```

- Existing `registration_opens_at` / `registration_closes_at` are Round 1. Existing `results_published_at` becomes the
  **Round-1 publication deadline** (label "Round 1 results by"). New columns: `round2_closes_at`,
  `round2_results_by`. Round-2 opening has no column: it is `results_published_at`.
- The Term also records when each round was actually published: `round1_published_at`, `round2_published_at`
  (null until published). Student-facing "Assignment results" dates show the actual time once published, the
  deadline before.
- Cancelling follows D19: the deadline is the close of the Application's round; `CANCEL_AFTER_RESULTS` and the
  `application.cancel_until` setting are gone (V181). `CANCEL_BEFORE_RESULTS` remains only for next-Term fees of a
  resident who ends the stay.

## 5. Application lifecycle

```
Draft → Awaiting deposit → Submitted → Under review → Approved (round 1)
  Approved ─ publish R1, placed ─────→ Allocated ─ Balance unpaid ─→ Forfeited
  Approved ─ publish R1, not placed ─→ NOT_PLACED ("Choose: Round 2 or refund")
      ├ Round-2 form submitted → Approved (round 2)
      ├ Refund chosen          → Cancelled + 100 % refund
      └ Round-2 registration closes without an answer → Cancelled + 100 % refund
  New Round-2 Application: Submitted → Under review → Approved (round 2)
  Approved (round 2) ─ publish R2 ─→ Allocated | Cancelled + 100 % refund ("No Bed left")
```

- New status `NOT_PLACED` (label "Not placed"); `app_application.round` (1 or 2, default 1).
- `WAITLISTED` stays in the status list for old rows only; nothing new enters it.
- A Round-2 form with another Room Type or Class changes the Application's price; the Balance is the new price
  minus the Deposit paid. The Deposit is not topped up. *[builder's call]*
- Rejection (manual or "not enrolled") of a `NOT_PLACED` or round-2 Application: as today (refund rule of the
  rejection).

## 6. Engine

Pure and deterministic as today (`AssignmentEngine`, no database), with two modes. Input: approved Applications of
the round, the Term's assignable Beds, the Beds held by ACTIVE Allocations of the Term.

### Round 1 — full empty Rooms

For each gender × Room Type × Room Class, with C = Beds per Room of the Type and E = empty Rooms of that kind
(sorted by Room code):

1. Eligibility as today (not enrolled, overdue Invoice → `NOT_ELIGIBLE`).
2. Order units by priority group, then Deposit time, then id. A unit is a student, or an invited pair (2-bed only,
   ranked by its later member).
3. Take whole Rooms in order: a pair fills one 2-bed Room; single students are counted until C of them fill a Room.
   k = min(⌊students / C⌋, E) Rooms are filled; the first k×C students (pairs included) are placed.
4. Split the placed singles into the k Rooms by fit: each Room starts with the best-ranked student not yet placed,
   then takes, one at a time, the student with the best fit with those already in it (existing fit formula; ties
   by rank).
5. Everyone else: `NOT_PLACED`, reason `NO_GROUP` ("Not enough students chose this kind of Room to fill one") or
   `NO_ROOM` ("No empty Room of this kind is left").

### Round 2 — free Beds first, then empty Rooms

1. Order: students moved from Round 1 first, then new students; inside each, priority group, then Deposit time.
2. **Phase A**: each student takes the free Bed with the best fit among Rooms of their gender, Type and Class that
   someone holds an ACTIVE Allocation in for the Term.
3. **Phase B**: then empty Rooms of their kind, partly filled allowed; Rooms opened in this round fill first, then
   the lowest Room code. A pair needs an empty 2-bed Room.
4. Nobody placed: issue `NO_BED`; at publication the Application is cancelled with a 100 % refund.

Conflicts the Manager may resolve stay as today (keep, other Class/Type, or — new — "not placed" in Round 1 /
"no Bed" in Round 2 instead of the waitlist).

## 7. Run, commit, publish

- `POST /assignment-runs` takes the round: refused before that round's registration closes, refused for Round 2
  until Round 1 is published (D16), refused while next-Term requests are open (as today).
- Committing a Block (as today, with the run lock and the "Bed taken since the run" check) **freezes** its result:
  Allocations are written but stay invisible to students, no Invoice, no notification. *[builder's call]* An
  unpublished Allocation has `published_at` null; it already holds its Bed (unique index, moves, other runs), but
  every student-facing and operational read (student pages, check-in desk, door codes, reports, residents lists)
  ignores it, and the Application stays Approved until publication.
- **Publish round N** (`POST /terms/{id}/rounds/{n}/publish`, Manager): enabled when every Block of the round's run
  is committed and now is inside the window [registration close, publication deadline] — after the deadline it is
  still allowed (late), and audited as late. In one transaction:
  - placed students: Allocation visible, Balance Invoice issued (due = Balance due, at least `renewal.fee_min_hours`
    after now), notification "Your Room is ready";
  - Round 1 not placed: `NOT_PLACED`, notification "No roommates / suitable Room found yet" with the two actions and
    the deadline (Round-2 registration close);
  - Round 2 not placed: Cancelled, 100 % refund request (rule `APPLICATION_CANCEL`, linked to the Deposit Invoice so
    it is never refunded twice), notification "No Bed was left";
  - the Term records the publication time.
- Refunds wait for a Manager's decision as today.

## 8. Jobs

- `ApplicationExpiryJob`: keeps Deposit expiry and roommate-invitation expiry; drops Round-2 offer expiry and the
  end of waitlists; adds: when Round-2 registration closes, every `NOT_PLACED` Application → Cancelled + 100 %
  refund + notification.
- Reminders to `NOT_PLACED` students 3 days and 1 day before Round-2 registration closes.
- Manager warning ("Round N results due") from 48 h before each publication deadline while the round is not
  published (dashboard attention + notification).

## 9. Screens

- **Student web and mobile** (`mobile/lib/screens/…`): Application page shows the round; a Not-placed card with
  "Go to Round 2" (opens the form, prefilled) and "Refund my Deposit" (confirm dialog, amount shown); the Round-2
  form is the existing wizard with the paid Deposit shown as carried over. The Round-2 offer screen is removed.
- **Manager**: Assignment page gets a Round 1 / Round 2 switch, the "Publish round" button with its window and
  status; "Run Round 2" and Round-2 offer lists are removed.
- **Admin**: Term setup shows the new milestones with the order checks.
- Texts in English with Vietnamese translations (`web/src/i18n`, mobile strings).

## 10. Data and transition

- Migration (next free `V…`): `app_application.round`, status `NOT_PLACED` added to the check, `cfg_term`
  `round2_closes_at`, `round2_results_by`, `round1_published_at`, `round2_published_at`; parameters
  `round2.offer_hours` and `round2.max_options` removed (only if unused by history views); refund trigger unchanged.
- Existing Terms: a Term whose Round-1 results are already past (or published) keeps its data; its new Round-2
  columns stay null and it simply has no Round 2. Open Round-2 offers of such Terms run to their answer or expiry
  under the old code path until none is left, then that code is deleted. *[builder's call]* A Term still before
  Round-1 publication needs the Admin to set the two new milestones before Round 1 can be published.
- Demo data stages (Admin › System › Demo data, `DemoResetService`, `*DemoData`) and the demo clock are rebuilt for
  the two rounds; production demo data is reset only with the user's approval.

## 11. Tests (TC ids continue from the highest used)

Engine unit tests: full groups only, leftover counts, no empty Room, pair as a unit, rank by later member, fit split,
Round-2 phase A before B, partial empty Rooms, movers before new students. Integration tests: milestone order
validation; run refused before close / Round 2 before Round-1 publication; commit invisible until publish;
publication window (early refused, late allowed and audited); Not-placed choice both ways and the automatic refund at
Round-2 close; 100 % refund once only; Balance minimum window; demo stages.

## 12. Every case (05/12/2026)

| Situation | Outcome |
|---|---|
| Applies while a round's registration is open | Application of that round (Round 2 from the Round-1 results deadline on); Deposit due by the round's close at the latest |
| Applies between Round-1 close and the Round-1 results deadline, or after Round-2 close | Refused (registration closed) |
| Deposit unpaid at the round's close | Expired, Deposit Invoice voided; a claim after the due time is refused |
| Claim made before close, still waiting | A Manager confirms (Application goes on) or rejects (it expires) |
| Roommate invitation not answered by close | Expires; the inviter goes on alone |
| Student cancels while the round is open | Cancelled; unpaid Deposit voided, paid Deposit kept (`CANCEL_BY_STUDENT`) |
| Student cancels after the round closed | Refused: they wait for the results (an unpaid Balance later forfeits the Bed and the Deposit) |
| Run of a round with Applications still open | Refused (`APPLICATIONS_OPEN`) until each is decided, paid or expired |
| Run before the round's close; Round 2 before Round 1 is published | Refused |
| Round 1 places the student | Allocated at publication, Balance due at the Term's date but at least 72 h later |
| Round 1 leaves the student out (no group, no Room, or approved too late for the run) | Not placed, with the reason; chooses until Round-2 close |
| Not placed chooses Round 2 | Approved in Round 2 with the new choice; the Deposit carries over; an invited pair is broken for both |
| Not placed chooses the refund | Cancelled, 100 % refund |
| Not placed does not answer by Round-2 close | Cancelled by the job, 100 % refund (reminded 3 days and 1 day before) |
| Moved to Round 2, then cancels while Round 2 is open | Cancelled, Deposit kept (D19) |
| Round 2 places the student | Allocated at publication, as in Round 1 |
| Round 2 has no Bed for the student | Cancelled at publication, 100 % refund, once |
| Not enrolled / rejected at any time before a Bed | Rejected, refund by the rejection rule |
| Application closed between commit and publication | Its held Bed is released at publication |
| Round 1 published after Round-2 registration closed | Not-placed students have no time to choose: the job cancels them at once with a 100 % refund |
| Balance unpaid by its deadline (either round) | Forfeited: Bed released, Deposit kept |

## 13. Left to the builder

Endpoint and field names, the exact fit tie-break, notification wording, the order of delivery (expected: 1 data and
milestones, 2 engine and publication, 3 student choice and jobs, 4 web, mobile and demo — one PR each).
