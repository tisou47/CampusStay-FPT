# Next-Term simplification — design

Date: 05/12/2026. Status: approved 05/12/2026 (§9: the owner chose every recommendation).
Origin: workflow 9 audit (spec `2026-12-04-workflow-bug-audit-design.md`). The owner chose to remove features instead of
fixing bugs L1–L3 (chat, 05/12/2026).

## 1. Goal

The Term transition is simpler for students and staff. After M2, a resident either pays the next-Term fee and stays, or
does not pay and leaves at M7. Students may ask for one room change or send one swap invitation between M2 and M3.
Back-office decide those requests between M3 and the fee issue (M6).

## 2. What is removed

| # | Feature | Where it lives today |
|---|---------|----------------------|
| R1 | Operational moves by Staff or Managers, during a Term and for the next Term | `OperationalMoveService`, `/operational-moves`, `asg_move`, `Permission.MOVE_RESIDENTS`, `ResidentMoved`, NTF `RESIDENT_MOVED`, web `staff/OperationalMoves.jsx` |
| R2 | The student ends the stay early ("End of stay") | `StayRequestService.endOfStay`, `POST /students/me/stay/end`, `Stays.endAfterThisTerm`, NTF `END_OF_STAY_NOTICE`, mobile and web My Room buttons |
| R3 | Extension, stay length and the Stay's committed Terms | `StayRequestService.extend` and `decide`, `/stay-requests`, `req_stay_request`, `renewal = AWAITING_EXTENSION`, `RenewalService.closeDue` cancellations (`NOT_EXTENDED`), `asg_stay.committed_terms`, `app_application.stay_terms`, `stay.max_terms` / `stay.program_semesters` / `stay.auto_extension`, `EligibilityService.maxStayTerms`, NTF `STAY_LAST_TERM`, web `transition/StayRequests.jsx`, `StayContractCard.jsx`, the stay-length step of the Application wizard (web and mobile) |
| R4 | The swap board | `SwapService.board`, `/swap-board*`, `req_swap_post`, `ux_swap_post_one_active`, web `student/SwapBoard.jsx`, mobile board in `requests.dart` |
| R5 | The Term's own list of Blocks, Rooms left out, Room Types and Room Classes offered | `TermCatalog.TermRooms`, `cfg_term_block`, `cfg_term_room_excluded`, `cfg_term_room_type`, `cfg_term_room_class`, the wizard step "Rooms" and the Manager's request fields (`TermPlan.Proposal.blocks/excludedRooms/roomTypes/roomClasses`), D01's sample file of Rooms left out |

Every Term uses every Room of every active Block and offers every active Room Type × Room Class. A price comes from the
Term's prices, else the standard price of the catalog (as today when a price is left blank).

## 3. What stays and how it behaves

### 3.1 The window (M2–M7)
- **M2:** every resident of Term N who is not leaving (no check-out started, no termination) keeps their Bed for N+1.
  The next-Term Allocation is created as `CONTINUING`. Nothing is awaiting an extension.
- **M3:** filing closes. No Allocation is cancelled at M3.
- **M3 → M6:** Staff and Managers decide room changes and swaps. The M4 alert to Managers stays.
- **M5:** the reconciliation stays. It is now the only check for students who graduate or leave the university: a
  student not enrolled loses the next-Term Bed (`NOT_ENROLLED`).
- **M6:** a Manager issues the fees. Issuing is blocked while a room change or an agreed swap is undecided (as today).
  The fee is the price of the Bed held at that moment, so an approved request is billed on the new Bed.
- **M7:** an unpaid fee is voided and the next-Term Allocation cancelled (`FEE_NOT_PAID`). The student gets the
  check-out notice (NTF `NEXT_TERM_CANCELLED`) and is on the leavers list of the turnover. This is the only way to
  leave at the end of a Term.

### 3.2 Room change
- **Filing:** only between M2 and M3, and only once per student per Term (any status counts). The student must hold a
  next-Term Bed. The overdue-Invoice rule stays.
- **Edit before M3:** while it is Submitted, the student may change the kind, the Room Type, the reason and the
  details. The SLA timer does not change.
- **Cancel before M3:** the student may cancel it. After that they cannot file another room change in that Term.
- **Decision:** only from M3 until the fees are issued, by the same people as today (Staff in their Block, a Manager
  across Blocks). The rules for the target Bed, the share kept for new students and the room change being a different
  Room all stay.
- **SLA:** the due time is M3 + the Block's room-change timer, capped at M4. Before M3 nothing is overdue.
- **Approval:** the next-Term Allocation moves to the approved Bed, as today. The notification adds: "The next-Term
  fee is issued at M6 for this Bed."
- **No payment by M7:** the Allocation is cancelled, and the student checks out of the current Room at the end of the
  Term.

### 3.3 Swap
- **Invitation:** only between M2 and M3, by the other student's code. Each student may send one invitation per Term,
  whatever happens to it (declined, cancelled by the sender, expired, rejected by Staff). The sender cannot change it.
  Its reason is optional, as today.
- **Expiry:** an invitation stays open until M3. The per-invitation timer `swap.invitation_hours` is no longer used.
- **Receiving:** there is no limit on how many invitations a student may receive. Accepting one closes the other
  invitations to that student and cancels the invitation they sent, if any (§9 E).
- **One kind at a time:** a student holds a live room change or a live swap, never both (§9 D). With a room change
  filed they cannot send or accept a swap; with a swap sent or accepted they cannot file a room change. Receiving
  stays open.
- **Cancel:** the sender may cancel an invitation that is not decided yet: while Invited, and also after it was
  accepted, until M3. It then counts as their one invitation.
- **Decision:** only from M3 until the fees are issued. Staff decide inside their Block; a swap across Blocks then goes
  to a Manager, as today.
- **Fees:** the two Allocations exchange Beds at approval, as today. Each student is billed at M6 for the Bed they now
  hold.
- **One student does not pay by M7:**
  - That student's Allocation is cancelled and they check out at the end of the Term.
  - The student who paid moves as approved. They get the door code of the new Room once the leaver has checked out
    (`DoorCodeRelease` BED_OCCUPIED, unchanged).

### 3.4 Other flows (unchanged)
- **Termination by a Manager:** unchanged. A termination cancelled after M3 still leaves the student without a
  next-Term Bed (design point D1 of the audit; stays as is).
- **Turnover:** unchanged. Movers come only from approved room changes and swaps.
- **Out-of-service Beds at M2:** the Bed is kept as usual. There is no tool to move such a student anymore (see §9 C).

## 4. Data and migrations (no applied migration is edited)

One new migration per PR:
- **R1:**
  - Drop `asg_move`.
  - Delete the `MOVE_RESIDENTS` grants from the permission matrix tables.
  - Delete the NTF template `RESIDENT_MOVED`.
- **R2 and R3:**
  - Set every `ACTIVE` `AWAITING_EXTENSION` Allocation to `CONTINUING`, and narrow the `renewal` check to
    `CONTINUING`.
  - Drop `req_stay_request`, `asg_stay.committed_terms`, `asg_renewal.awaiting` and `app_application.stay_terms`.
  - Delete the parameters `stay.max_terms`, `stay.program_semesters` and `stay.auto_extension`.
  - Delete the NTF templates `STAY_LAST_TERM` and `END_OF_STAY_NOTICE`.
  - Old `end_reason` values `NOT_EXTENDED` and `END_OF_STAY` stay readable as labels.
- **R4:**
  - Drop `req_swap_post` and `req_swap.post_id`.
  - Narrow `req_swap.kind` to DIRECT.
  - Delete the parameter `swap.invitation_hours`.
- **R5:** drop the four `cfg_term_*` tables listed in §2.
- **Requests:**
  - Unique "one room change per student and Term" (any status).
  - Unique "one swap sent per sender Allocation's student and Term" (any status). This needs a `student_id` or
    `term_id` + `a_student_id` column, filled from the Allocation.

Dropping is final. The production data is demo data that the demo reset rebuilds (see §9 G).

## 5. Demo (stages 0, A–E)

- **D01:** the Manager's request has no Rooms left out, and the sample file has none.
- **D04 (stage A, before M3):**
  - The room change and the agreed swap are Pending, not approved.
  - The extension, the last-Term-waiting and the end-of-stay scenarios are removed.
  - One student shows an edited room change and one a cancelled room change, which blocks filing again.
- **Stage B (fees issued) and C (turnover):**
  - Room changes and swaps are approved after M3.
  - se210004 (end of stay) becomes a student who did not pay (`FEE_NOT_PAID`).
  - The floor-9 "not extended" rows of #116/#117 become residents who did not pay, or are removed.
- **`plan.sql` and `asg.sql`:** drop `committed_terms` and the AWAITING_EXTENSION branch.
- **`req.sql`:** drop the board posts and the stay requests.
- **Checks:** after each PR, reset every stage locally and check the scenario accounts (backend/CLAUDE.md). The jobs
  must still change nothing right after a reset.

## 6. Other places

- **Assistant guide** (`assistant/guide_vi.md`, `guide_en.md`): rewrite the "Requests" line and the "Term transition"
  paragraph.
- **API contract** (`tools/postman/api-contract.md`) and the Postman collection:
  - Remove the endpoints.
  - Add `PUT /room-changes/{id}` (edit), `POST /room-changes/{id}/cancel` and `POST /swaps/{id}/cancel`.
- **Staff activity paths:** remove `/operational-moves` and `/swap-board`.
- **Error codes:** `EXTEND_FIRST` is gone. New error codes need their Vietnamese lines in `messages_vi.txt`:
  - `ALREADY_FILED` (one request per Term);
  - `DECISIONS_NOT_OPEN` (before M3);
  - `NOT_EDITABLE`.
- **Workload and escalation** (`RequestWork`, `EscalationService`): the due time is the new SLA.
- **Decision Log:** add one entry to `docs/CHANGELOG.md`. The SEP490 documents are on Google Drive (the owner
  updates them; the repo mirror is synced).
- **Mobile:**
  - `room.dart`: remove the extension and end-of-stay actions and the stay contract.
  - `requests.dart`: remove the board; add edit and cancel for room changes and cancel for swaps.
  - `apply.dart`: remove the stay-length step.
  - `applications.dart`: remove the stay length.
  - Labels.

## 7. Tests

Removed:
- **Test classes:** `OperationalMoveIT`.
- **Tests:**
  - the extension and end-of-stay tests of `NextTermRequestIT`;
  - the board tests of `SwapIT`;
  - `TermWizardIT` and `TermRequestIT` tests on Blocks and Rooms left out;
  - the AWAITING tests of `RenewalIT`;
  - the three red audit tests (TC-REQ-516, TC-ASG-747, TC-ASG-748).

Changed:
- **Deciding during filing:** every test that decides a room change or a swap during filing must move the clock past
  M3 first. This affects `RoomChangeIT`, `SwapIT`, `EscalationIT`, `RoutingIT`, `StaffWorkloadIT`, `RequestRulesIT`,
  `Wave3*IT` and `RequestsRegressionIT`.
- **`EndpointRoleSweepIT`:** the removed endpoints are dropped from the sweep.

New, each with its own TC id:
- **Room change:**
  - one per Term;
  - edit before M3;
  - cancel blocks a new one;
  - no decision before M3;
  - the SLA starts at M3.
- **Swap:**
  - one invitation per Term;
  - cancel before and after acceptance;
  - expiry at M3;
  - no decision before M3;
  - one student unpaid at M7 while the other moves at turnover.
- **Window:**
  - M2 creates only CONTINUING Allocations;
  - M3 cancels nothing.
- **Term setup:** a Term uses every Room.

## 8. Delivery (one PR each, `mvn -o verify` + `npm run build` + `flutter analyze`, ask before each merge)

1. **PR-1, R5:** Term Rooms setup removed. Independent.
2. **PR-2, R1:** operational moves removed. Independent.
3. **PR-3, R2 + R3:** extension, end of stay and stay length removed (backend, web, mobile, demo).
4. **PR-4:** room change and swap rules (§3.2–3.3) and R4, the board.

PR-3 and PR-4 both touch `NextTermRequestIT` and the demo `req.sql`, so they go in that order. After the last PR,
reset demo production stage B (ask first).

## 9. Decisions (owner, 05/12/2026)

| Id | Question | Decision |
|----|----------|----------------|
| A | Stay length on the Application | Remove it fully; staying depends only on paying each Term and being enrolled |
| C | No way to move a student during a Term (broken Room, conflict) | Accept, as asked |
| D | A room change and a swap live at the same time | Not allowed: one of the two per Term at a time |
| E | Accepting several invitations | Accept one; the others to that student close; accepting also cancels the student's own open invitation |
| F | Leavers' Beds are free only at M7, so Round 1 has fewer Beds | Accept; they go to Round 2 |
| G | Dropping the old tables and columns | Drop (production holds demo data only) |
| H | Swap cancel after acceptance (before M3) | Allowed for the sender; the invitee can only decline before accepting |
