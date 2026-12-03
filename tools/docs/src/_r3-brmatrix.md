The 212 business rules below are every refusal a service makes with its own error code (the user sees the message in English or Vietnamese, section 5.3). For each rule: the feature, the class that checks it, and the test cases of Report 5 whose test asserts that code. 138 of the 212 rules (65 %) are asserted by name; the others are covered by the tests of their endpoint without naming the code.

Table: Business Rule Matrix
| BR | Feature | Rule | Error code | Checked in | Test cases |
|---|---|---|---|---|---|
| BR-001 | AUTH | This account is disabled. Contact the dormitory office. | `ACCOUNT_DISABLED` | PasswordService |  |
| BR-002 | AUTH | Too many failed attempts. Try again after… | `ACCOUNT_LOCKED` | SignInService | TC-AUTH-005, TC-AUTH-301 |
| BR-003 | AUTH | Your student account was not verified:… | `ACCOUNT_REJECTED` | SignInService | TC-AUTH-041 |
| BR-004 | AUTH | An active account cannot go back to Invited. | `ALREADY_ACTIVE` | AdminUserService | TC-AUTH-050 |
| BR-005 | AUTH | This account is already locked. | `ALREADY_LOCKED` | StudentAccountService | TC-AUTH-045 |
| BR-006 | AUTH | This item is already resolved. | `ALREADY_RESOLVED` | ReconciliationService | TC-AUTH-054 |
| BR-007 | AUTH | Your account is already verified. Ask a Manager to correct your details. | `ALREADY_VERIFIED` | StudentVerificationService | TC-AUTH-039 |
| BR-008 | AUTH | You already have the most emergency contacts allowed. Edit or remove one first. | `EMERGENCY_CONTACTS_FULL` | StudentContactService | TC-AUTH-060 |
| BR-009 | AUTH | Your erasure request is already waiting for a Manager. | `ERASURE_PENDING` | PrivacyService | TC-AUTH-403 |
| BR-010 | AUTH | The gender cannot change while the student holds a Bed or a live Application. | `GENDER_LOCKED` | StudentAccountService | TC-AUTH-094 |
| BR-011 | AUTH | This account is linked to a different Google account. Contact the dormitory office. | `GOOGLE_ACCOUNT_MISMATCH` | SignInService |  |
| BR-012 | AUTH | Sign in with your @… | `GOOGLE_DOMAIN_NOT_ALLOWED` | GoogleIdTokenVerifier | TC-AUTH-092 |
| BR-013 | AUTH | This demo account signs in with its password, not with Google. | `GOOGLE_NOT_FOR_DEMO` | SignInService | TC-AUTH-059 |
| BR-014 | AUTH | Google sign-in is not available right now. | `GOOGLE_SIGN_IN_DISABLED` | GoogleCodeExchanger | TC-AUTH-052, TC-AUTH-010, TC-AUTH-033 |
| BR-015 | AUTH | Google sign-in failed. Try again. | `GOOGLE_TOKEN_INVALID` | GoogleCodeExchanger | TC-AUTH-030, TC-AUTH-093 |
| BR-016 | AUTH | Google sign-in is not working right now. Try again in a few minutes or use your email and password. | `GOOGLE_UNAVAILABLE` | GoogleCodeExchanger | TC-AUTH-031, TC-AUTH-032 |
| BR-017 | AUTH | This file was already imported. | `IMPORT_APPLIED` | StudentImportService | TC-AUTH-047 |
| BR-018 | AUTH | This user has not accepted the invitation yet. The account becomes Active when they set a password. | `INVITE_PENDING` | AdminUserService |  |
| BR-019 | AUTH | Some of this work was closed or moved meanwhile. Reload the list and try again. | `ITEM_CLOSED` | BlockStaffService | TC-AUTH-070 |
| BR-020 | AUTH | At least one active Admin must remain. | `LAST_ADMIN` | AdminUserService |  |
| BR-021 | AUTH | This link is invalid or has expired. Request a new one. | `LINK_INVALID` | PasswordService | TC-AUTH-012, TC-AUTH-023, TC-AUTH-100 |
| BR-022 | AUTH | This student has not sent their details yet. | `NO_PROFILE` | StudentAccountService |  |
| BR-023 | AUTH | This account is not locked. | `NOT_LOCKED` | StudentAccountService | TC-AUTH-045 |
| BR-024 | AUTH | This account is not waiting for verification. | `NOT_PENDING` | StudentAccountService | TC-AUTH-045 |
| BR-025 | AUTH | You cannot remove your own Admin access or disable your own account. | `OWN_ACCOUNT` | AdminUserService | TC-AUTH-015 |
| BR-026 | AUTH | This account already has a password. Use Change password instead. | `PASSWORD_ALREADY_SET` | PasswordService | TC-AUTH-038 |
| BR-027 | AUTH | Too many attempts from this device. Wait a few minutes and try again. | `TOO_MANY_ATTEMPTS` | AuthRateLimiter |  |
| BR-028 | AUTH | The password must not contain your email name. | `WEAK_PASSWORD` | PasswordPolicy | TC-AUTH-012, TC-AUTH-024, TC-AUTH-027, TC-AUTH-038 |
| BR-029 | AUTH | The current password is incorrect. | `WRONG_PASSWORD` | PasswordService | TC-AUTH-012, TC-AUTH-025 |
| BR-030 | CFG | The demo accounts of the base data are missing. Load the base data (db/seed) first. | `DEMO_BASE_DATA_MISSING` | DemoResetService | TC-CFG-027 |
| BR-031 | CFG | A jump is running. Wait for it to end, then try again. | `DEMO_JUMP_RUNNING` | DemoClockService | TC-CFG-610 |
| BR-032 | CFG | A stage is being loaded. Wait for it to end, then try again. | `DEMO_RESET_RUNNING` | DemoClockService | TC-CFG-633, TC-CFG-642 |
| BR-033 | CFG | Load stage A, B or C first: this file lists the people of the next Term. | `DEMO_STAGE_NEEDED` | DemoResetService |  |
| BR-034 | CFG | The demo tools are off on this server. | `DEMO_TOOLS_OFF` | DemoAccountsService | TC-CFG-029, TC-CFG-639, TC-CFG-612, TC-CFG-600 |
| BR-035 | CFG | Only the Manager who sent this request can change it. | `NOT_REQUESTER` | TermRequestService |  |
| BR-036 | CFG | Invoices of this Term exist, so its prices, Deposit and Utility Deposit can no longer change. | `PRICES_LOCKED` | TermWizardService | TC-CFG-021 |
| BR-037 | CFG | Only a submitted request can be taken in progress. | `REQUEST_NOT_SUBMITTED` | TermRequestService |  |
| BR-038 | CFG | Rooms of this type have active Allocations, so the number of Beds cannot change. | `ROOM_TYPE_IN_USE` | AdminCatalogService | TC-INV-005 |
| BR-039 | CFG | The refund of a rejected Application cannot be switched off. Change its percent instead. | `RULE_REQUIRED` | AdminPolicyService | TC-CFG-035 |
| BR-040 | CFG | A published Term keeps the rules it opened with. | `RULES_FIXED` | TermWizardService | TC-CFG-022 |
| BR-041 | CFG | This Term is already published. | `TERM_ALREADY_PUBLISHED` | TermWizardService | TC-CFG-034 |
| BR-042 | CFG | This Term has ended and can no longer be changed. | `TERM_CLOSED` | TermWizardService |  |
| BR-043 | CFG | A Term named… | `TERM_EXISTS` | TermRequestService |  |
| BR-044 | CFG | The stay dates overlap… | `TERM_OVERLAP` | TermWizardService | TC-CFG-034 |
| BR-045 | INV | Students live in or are placed in Block… | `BLOCK_IN_USE` | AdminBuildingService | TC-INV-005, TC-INV-031 |
| BR-046 | INV | Your door code is not ready yet. | `DOOR_CODE_NOT_READY` | DoorCodeService | TC-INV-023 |
| BR-047 | INV | Door codes are not set up on this server yet. | `DOOR_CODES_DISABLED` | DoorCodeCipher |  |
| BR-048 | INV | The store of Block… | `FURNITURE_MISSING` | JdbcRoomClassChanges |  |
| BR-049 | INV | Item… | `ITEM_DISPOSED` | FurnitureMoves | TC-INV-018 |
| BR-050 | INV | This move is already… | `MOVE_CLOSED` | FurnitureMoves | TC-INV-017 |
| BR-051 | INV | Item… | `MOVE_PLANNED` | FurnitureMoves | TC-INV-017 |
| BR-052 | INV | Room… | `NO_PROPOSED_CODE` | DoorCodeService | TC-INV-020 |
| BR-053 | INV | Create an active Room Class first. | `NO_ROOM_CLASS` | AdminBuildingService |  |
| BR-054 | INV | Create an active Room Type first. | `NO_ROOM_TYPE` | AdminBuildingService |  |
| BR-055 | INV | Room… | `ROOM_ALREADY_OUT_OF_SERVICE` | InventoryService | TC-INV-006 |
| BR-056 | INV | Beds of Room… | `ROOM_CLASS_LOCKED` | RoomClassService | TC-INV-010 |
| BR-057 | INV | Room… | `ROOM_IN_SERVICE` | InventoryService | TC-INV-006 |
| BR-058 | INV | Move the… | `ROOM_OCCUPIED` | InventoryService | TC-INV-005 |
| BR-059 | INV | Beds of Room… | `ROOM_PROMISED` | InventoryService | TC-INV-032 |
| BR-060 | INV | Item… | `SAME_LOCATION` | FurnitureMoves | TC-INV-017 |
| BR-061 | INV | The stay of… | `TERM_STARTED` | RoomClassService | TC-INV-010 |
| BR-062 | INV | A Room Class requires… | `TYPE_REQUIRED` | AdminFurnitureService | TC-INV-013 |
| BR-063 | APP | Application… | `ALREADY_DECIDED` | ApplicationReviewService | TC-APP-010, TC-BIL-021, TC-ASG-030, TC-AUTH-403 (+3) |
| BR-064 | APP | An application changed a moment ago. Reload the page and try again. | `APPLICATION_CHANGED` | JdbcApplications |  |
| BR-065 | APP | Choose 24h or 7d. | `BAD_PARAMETER` | ApplicationReviewService | TC-AUTH-018, TC-NTF-001 |
| BR-066 | APP | This Application can no longer be cancelled here. | `CANNOT_CANCEL` | ApplicationService | TC-APP-007, TC-APP-025 |
| BR-067 | APP | A Manager is checking your transfer. Cancel once it is confirmed or rejected. | `CLAIM_WAITING` | ApplicationService | TC-BIL-034 |
| BR-068 | APP | This invitation is no longer open. | `INVITATION_CLOSED` | ApplicationService | TC-REQ-514 |
| BR-069 | APP | Your student record was not found. Contact the dormitory office. | `NO_STUDENT_RECORD` | EligibilityService |  |
| BR-070 | APP | You cannot apply for… | `NOT_ELIGIBLE` | ApplicationService | TC-APP-002, TC-APP-023, TC-ASG-033, TC-APP-022 (+2) |
| BR-071 | APP | Only a submitted application can be taken into review. | `NOT_SUBMITTED` | ApplicationReviewService | TC-ASG-010 |
| BR-072 | APP | Only an Application on the waitlist can be withdrawn. | `NOT_WAITLISTED` | Round2Service | TC-APP-025 |
| BR-073 | APP | This offer is no longer open. | `OFFER_CLOSED` | Round2Service | TC-APP-020, TC-APP-021 |
| BR-074 | APP | No Term is open for registration now. | `REGISTRATION_CLOSED` | ApplicationService |  |
| BR-075 | APP | You have used all roommate code checks for this Term. Choose Match me automatically. | `ROOMMATE_CHECKS_EXHAUSTED` | ApplicationService | TC-APP-004 |
| BR-076 | ASG | This student no longer holds the Bed. | `ALLOCATION_ENDED` | JdbcMoves |  |
| BR-077 | ASG | You have already agreed with these charges. | `ALREADY_AGREED` | MyCheckOut |  |
| BR-078 | ASG | You have already checked in. | `ALREADY_CHECKED_IN` | LateCheckInService | TC-ASG-020, TC-ASG-060 |
| BR-079 | ASG | This student has already checked out. | `ALREADY_CHECKED_OUT` | CheckOutFurnitureService | TC-ASG-022, TC-ASG-604 |
| BR-080 | ASG | This stay is already terminated. | `ALREADY_TERMINATED` | TerminationService | TC-ASG-035 |
| BR-081 | ASG | A Round-1 proposal of this Term is still in review. Commit or discard it before Round 2. | `ASSIGNMENT_IN_REVIEW` | AssignmentService |  |
| BR-082 | ASG | This Bed is not free any more. Choose another one. | `BED_NOT_AVAILABLE` | OperationalMoveService | TC-REQ-513 |
| BR-083 | ASG | This Bed was just taken. Choose another one. | `BED_TAKEN` | JdbcMoves |  |
| BR-084 | ASG | This Bed is no longer available. Ask Staff for another option. | `BED_UNAVAILABLE` | JdbcRound2Placements |  |
| BR-085 | ASG | This Block is with the Manager; it cannot change now. | `BLOCK_SUBMITTED` | AssignmentService |  |
| BR-086 | ASG | Check-in is blocked:… | `CHECK_IN_BLOCKED` | CheckInDesk | TC-ASG-020, TC-ASG-060, TC-REG-712 |
| BR-087 | ASG | You cannot receive the Room yet:… | `CHECK_IN_NOT_READY` | StudentHandoverService | TC-ASG-053 |
| BR-088 | ASG | Resolve the… | `CONFLICTS_LEFT` | AssignmentService | TC-ASG-010 |
| BR-089 | ASG | A move to another Block is decided by a Manager. | `CROSS_BLOCK` | OperationalMoveService |  |
| BR-090 | ASG | You have submitted your check-out declaration; it can no longer be changed. | `DECLARATION_SUBMITTED` | MyCheckOut |  |
| BR-091 | ASG | Staff are already checking your disagreement. | `DISPUTE_OPEN` | MyCheckOut | TC-ASG-077 |
| BR-092 | ASG | A dry run is a preview: it cannot be changed or submitted. | `DRY_RUN` | AssignmentService | TC-ASG-011 |
| BR-093 | ASG | A final inventory cannot be cancelled. | `INVENTORY_FINAL` | HandoverDeskService |  |
| BR-094 | ASG | Start the check-in inventory first. | `INVENTORY_NOT_STARTED` | StudentHandoverService |  |
| BR-095 | ASG | Your check-in inventory is already started. | `INVENTORY_STARTED` | StudentHandoverService |  |
| BR-096 | ASG | Your check-in inventory is already submitted. | `INVENTORY_SUBMITTED` | StudentHandoverService |  |
| BR-097 | ASG | You already sent a late report. | `LATE_ALREADY_SENT` | StudentHandoverService |  |
| BR-098 | ASG | Only an inventory closed by its deadline takes a late report. | `LATE_NOT_ALLOWED` | StudentHandoverService |  |
| BR-099 | ASG | The check-in period has ended. Ask the dormitory desk about a late check-in. | `LATE_REQUEST_CLOSED` | LateCheckInService |  |
| BR-100 | ASG | This student already has a late check-in for this Term: one request per Term. | `LATE_REQUEST_EXISTS` | LateCheckInService | TC-ASG-030, TC-ASG-031, TC-ASG-037, TC-ASG-404 |
| BR-101 | ASG | An inventory with a major difference is checked in the Room with the student: set a visit. | `MAJOR_NEEDS_VISIT` | HandoverDeskService | TC-ASG-056 |
| BR-102 | ASG | The next-Term fees are issued: only a Manager moves a student for the next Term now. | `MANAGER_DECIDES` | OperationalMoveService | TC-ASG-044, TC-REQ-012 |
| BR-103 | ASG | No free Bed of that kind is left. Choose another option or the waitlist. | `NO_BED_LEFT` | AssignmentService |  |
| BR-104 | ASG | You have no Room to receive with a check-in inventory. | `NO_INVENTORY_NEEDED` | StudentHandoverService |  |
| BR-105 | ASG | The student sent no late report. | `NO_LATE_REPORT` | HandoverDeskService |  |
| BR-106 | ASG | This student has no Bed for the next Term. | `NO_NEXT_TERM_BED` | JdbcStays | TC-REQ-001 |
| BR-107 | ASG | The student has no disagreement to answer. | `NO_OPEN_DISPUTE` | CheckOutFurnitureService |  |
| BR-108 | ASG | Room… | `NO_PRICE` | OperationalMoveService | TC-INV-033 |
| BR-109 | ASG | This student has not checked in yet and cannot check out. | `NOT_CHECKED_IN` | DeskService | TC-ASG-022, TC-MNT-001 |
| BR-110 | ASG | Only a submitted inventory can be confirmed. | `NOT_TO_REVIEW` | HandoverDeskService |  |
| BR-111 | ASG | Ask for a visit before recording what you find. | `NOT_VERIFYING` | HandoverDeskService |  |
| BR-112 | ASG | Staff have not recorded your check-out yet. | `NOTHING_TO_AGREE` | MyCheckOut |  |
| BR-113 | ASG | No approved application of… | `NOTHING_TO_ASSIGN` | AssignmentService |  |
| BR-114 | ASG | Staff have not recorded your check-out yet. | `NOTHING_TO_DISPUTE` | MyCheckOut |  |
| BR-115 | ASG | This item is not waiting for a Manager. | `NOTHING_TO_REVIEW` | CheckOutChargeReviews | TC-ASG-714 |
| BR-116 | ASG | The next-Term fee is paid: move this student only to a… | `PRICE_DIFFERS` | OperationalMoveService | TC-ASG-044 |
| BR-117 | ASG | Continuing residents can still file next-Term requests… | `RENEWAL_FILING` | AssignmentService | TC-ASG-038 |
| BR-118 | ASG | This run is… | `RUN_CLOSED` | AssignmentService |  |
| BR-119 | ASG | Blocks of… | `RUN_PARTLY_COMMITTED` | AssignmentService |  |
| BR-120 | ASG | A stay can be at most… | `STAY_TOO_LONG` | JdbcStays | TC-REQ-402 |
| BR-121 | ASG | The student has not agreed with the furniture charges yet. Ask them to agree on the app. | `STUDENT_NOT_AGREED` | DeskService | TC-ASG-058 |
| BR-122 | ASG | This termination is already closed. | `TERMINATION_CLOSED` | TerminationService | TC-ASG-035 |
| BR-123 | ASG | This stay is being terminated. Cancel the termination before moving the student. | `TERMINATION_OPEN` | JdbcMoves |  |
| BR-124 | ASG | This termination is overdue: the next-Term Bed was… | `TERMINATION_OVERDUE` | TerminationService |  |
| BR-125 | ASG | The requests window of… | `WINDOW_NOT_OPEN` | NextTermFeeService |  |
| BR-126 | BIL | The student already entered their bank account. | `ACCOUNT_ENTERED` | FinanceService | TC-BIL-040 |
| BR-127 | BIL | This Invoice is already paid. | `ALREADY_PAID` | PaymentClaimService | TC-BIL-034, TC-BIL-011 |
| BR-128 | BIL | The student was reminded less than a day ago. | `ALREADY_REMINDED` | FinanceService | TC-BIL-040 |
| BR-129 | BIL | The transfer is less than the Invoice. Return it, or wait for the rest. | `AMOUNT_SHORT` | PaymentClaimService | TC-REG-713 |
| BR-130 | BIL | Your transfer was not found too many times. Show the… | `CLAIMS_EXHAUSTED` | PaymentClaimService | TC-REG-705 |
| BR-131 | BIL | The deadline of this Invoice has passed. | `DEADLINE_PASSED` | PaymentClaimService | TC-BIL-034 |
| BR-132 | BIL | This Invoice cannot be paid: it is… | `INVOICE_NOT_PAYABLE` | PaymentClaimService | TC-BIL-034, TC-BIL-012, TC-BIL-603, TC-BIL-604 |
| BR-133 | BIL | This transfer pays the Invoice: confirm it instead. | `INVOICE_PAYABLE` | PaymentClaimService | TC-REG-713 |
| BR-134 | BIL | No bank account is configured for transfers yet. | `NO_BANK_ACCOUNT` | StudentInvoiceService |  |
| BR-135 | BIL | No payment claim is waiting for this Invoice. | `NO_CLAIM_WAITING` | PaymentClaimService |  |
| BR-136 | BIL | The student has not entered a bank account from the list yet. Remind them to enter it. | `NO_REFUND_ACCOUNT` | FinanceService | TC-BIL-408 |
| BR-137 | BIL | A receipt is available once the Invoice is paid. | `NOT_PAID` | StudentInvoiceService |  |
| BR-138 | BIL | This refund is decided by… | `NOT_REFUND_APPROVER` | FinanceService |  |
| BR-139 | BIL | This period is closed: its Invoices are issued. | `PERIOD_CLOSED` | MeterService | TC-BIL-026 |
| BR-140 | BIL | This month has not ended yet. Close it from the first day of next month. | `PERIOD_NOT_ENDED` | MeterService | TC-BIL-601, TC-BIL-045 |
| BR-141 | BIL | Enter the reading before you confirm it. | `READING_MISSING` | MeterService | TC-BIL-024 |
| BR-142 | BIL | Confirm the… | `READINGS_TO_CHECK` | MeterService | TC-BIL-024 |
| BR-143 | BIL | This refund no longer waits for a transfer. | `REFUND_CLOSED` | FinanceService | TC-BIL-622 |
| BR-144 | BIL | Only an approved refund can be marked paid. | `REFUND_NOT_APPROVED` | FinanceService | TC-BIL-047, TC-BIL-622 |
| BR-145 | BIL | A payment claim of this student waits for a decision. | `REFUND_ON_HOLD` | FinanceService | TC-REG-711 |
| BR-146 | BIL | The Manager who decided a refund may not pay it. Ask… | `REFUND_SAME_PERSON` | FinanceService | TC-BIL-622 |
| BR-147 | BIL | This transfer is already recorded. | `TRANSFER_RECORDED` | PaymentClaimService | TC-REG-713 |
| BR-148 | BIL | Pay your overdue Utility Invoice first, then the next-Term fee. | `UTILITY_OVERDUE` | PaymentClaimService | TC-REG-703, TC-ASG-040 |
| BR-149 | REQ | This escalation was already handled. | `ESCALATION_HANDLED` | EscalationService | TC-REQ-016 |
| BR-150 | REQ | This is the last Term of your stay: ask for an extension first. | `EXTEND_FIRST` | RoomChangeService | TC-REQ-001 |
| BR-151 | REQ | The next-Term fees are issued, so next-Term Beds are fixed. | `FEES_ISSUED` | NextTermContext | TC-REQ-012 |
| BR-152 | REQ | No Bed is free in another Room for this student. | `NO_FREE_BED` | EscalationService |  |
| BR-153 | REQ | This request is not part of a requests window. | `NO_WINDOW` | NextTermContext |  |
| BR-154 | REQ | Your Bed is not what this student is looking for. | `NOT_A_MATCH` | SwapService | TC-REQ-011 |
| BR-155 | REQ | Only an extension is decided here. | `NOT_AN_EXTENSION` | StayRequestService | TC-REQ-501 |
| BR-156 | REQ | The student does not live in a Room now: there is nothing to move. | `NOT_RESIDENT` | EscalationService | TC-CFG-025 |
| BR-157 | REQ | You already have an open Room-Change Request for this Term. | `OPEN_REQUEST` | RoomChangeService | TC-REQ-019, TC-REQ-001 |
| BR-158 | REQ | You already have a swap waiting. Wait for it or let it expire. | `OPEN_SWAP` | SwapService | TC-REQ-010 |
| BR-159 | REQ | Pay your overdue Invoice before you ask for a room change. | `OVERDUE_INVOICE` | RoomChangeService |  |
| BR-160 | REQ | Next-Term requests for… | `REQUESTS_CLOSED` | NextTermContext | TC-REQ-019 |
| BR-161 | REQ | The free Beds of this kind are kept for new students. | `RESERVED_FOR_NEW_STUDENTS` | RoomChangeService |  |
| BR-162 | REQ | This Bed is in the student's own Room. Choose a Bed in another Room. | `SAME_ROOM` | RoomChangeService | TC-REQ-401 |
| BR-163 | REQ | The swap does not pass the rule check any more. | `SWAP_CHECKS_FAILED` | SwapService |  |
| BR-164 | MNT | This request is assigned to… | `ASSIGNED_TO_SOMEONE_ELSE` | MaintenanceDeskService |  |
| BR-165 | MNT | This checklist is archived. | `CHECKLIST_ARCHIVED` | ChecklistService |  |
| BR-166 | MNT | This checklist has already been used in inspection schedules or runs and cannot be deleted. Archive it instead to preserve history. | `CHECKLIST_IN_USE` | ChecklistService |  |
| BR-167 | MNT | The checklist of this schedule is not published. | `CHECKLIST_NOT_PUBLISHED` | InspectionScheduleService | TC-MNT-006 |
| BR-168 | MNT | This request was created for this furniture item, which cannot change. | `FURNITURE_ITEM_FIXED` | MaintenanceDeskService |  |
| BR-169 | MNT | This inspection run is assigned to another staff member. | `INSPECTION_NOT_ASSIGNED` | InspectionRunStore | TC-MNT-005 |
| BR-170 | MNT | Only an archived checklist can be restored. | `NOT_ARCHIVED` | ChecklistService |  |
| BR-171 | MNT | Mark the request resolved before you close it. | `NOT_RESOLVED` | MaintenanceDeskService | TC-MNT-002, TC-MNT-017 |
| BR-172 | MNT | Assign the request before you mark it resolved. | `NOT_STARTED` | MaintenanceDeskService |  |
| BR-173 | MNT | Only the student who reported it can withdraw a request. | `NOT_YOUR_REQUEST` | MaintenanceService |  |
| BR-174 | MNT | This request is no longer open. | `REQUEST_CLOSED` | JdbcMaintenanceRequests | TC-MNT-002, TC-REQ-513, TC-CFG-018, TC-MNT-403 |
| BR-175 | MNT | Work on this request has started, so it can no longer be withdrawn. | `REQUEST_STARTED` | MaintenanceService | TC-OPS-704 |
| BR-176 | MNT | This Room is already… | `ROOM_DONE` | InspectionRunService | TC-MNT-005 |
| BR-177 | MNT | This Room is still open. | `ROOM_OPEN` | InspectionRunService |  |
| BR-178 | MNT | This inspection run is already submitted. | `RUN_SUBMITTED` | InspectionRunStore | TC-MNT-005 |
| BR-179 | MNT | Staff take a request for themselves only. A Manager assigns it to someone else. | `STAFF_ASSIGN_SELF_ONLY` | MaintenanceDeskService | TC-MNT-009 |
| BR-180 | MNT | Some Rooms are not finished. Confirm to send the results anyway. | `SUBMIT_NOT_CONFIRMED` | InspectionRunService | TC-MNT-005 |
| BR-181 | NTF | This device still receives another account's notifications. Sign out of that account first. | `DEVICE_IN_USE` | DeviceService | TC-CFG-615, TC-NTF-301 |
| BR-182 | VIS | You have already registered guests for this Family Day. | `FAMILY_DAY_ALREADY_REGISTERED` | StudentFamilyDayService | TC-VIS-002 |
| BR-183 | VIS | This Family Day was cancelled, so it has no statistics. | `FAMILY_DAY_CANCELLED_NO_STATS` | FamilyDayStatsService |  |
| BR-184 | VIS | This Family Day is already cancelled or completed. | `FAMILY_DAY_ENDED` | FamilyDayService |  |
| BR-185 | VIS | Registration must close and the first time slot must start in the future. Edit the dates first. | `FAMILY_DAY_IN_THE_PAST` | FamilyDayService |  |
| BR-186 | VIS | No guest is waiting for a reminder: nobody is inside after their time slot without a confirmation. | `FAMILY_DAY_NO_OVERDUE_GUESTS` | VisitorDeskService | TC-VIS-009 |
| BR-187 | VIS | Only a Draft can be edited. Cancel this Family Day and create a new one instead. | `FAMILY_DAY_NOT_DRAFT` | FamilyDayService | TC-VIS-001 |
| BR-188 | VIS | The last time slot ends at… | `FAMILY_DAY_NOT_OVER` | FamilyDayService | TC-VIS-006 |
| BR-189 | VIS | Only a published Family Day can be closed. | `FAMILY_DAY_NOT_PUBLISHED` | FamilyDayService |  |
| BR-190 | VIS | None of your guests is inside after their time slot, so there is nothing to confirm. | `FAMILY_DAY_NOTHING_TO_CONFIRM` | StudentFamilyDayService | TC-VIS-009 |
| BR-191 | VIS | This time slot has already started. Choose a later one. | `FAMILY_DAY_SLOT_STARTED` | StudentFamilyDayService |  |
| BR-192 | VIS | Guests have already come in. Close the Family Day instead of cancelling it. | `FAMILY_DAY_STARTED` | FamilyDayService | TC-VIS-006 |
| BR-193 | VIS | This registration is already cancelled. | `REGISTRATION_CANCELLED` | Registrations |  |
| BR-194 | VIS | A guest of this registration has already come in, so it cannot be cancelled. | `REGISTRATION_IN_USE` | Registrations |  |
| BR-195 | VIS | This guest is already checked in. | `VISITOR_ALREADY_IN` | VisitorDeskService | TC-VIS-004 |
| BR-196 | VIS | This guest is not checked in. | `VISITOR_NOT_INSIDE` | VisitorDeskService | TC-VIS-004 |
| BR-197 | VIS | The student has not confirmed yet that this guest is safe. Send a reminder and check the guest… | `VISITOR_SAFETY_NOT_CONFIRMED` | VisitorDeskService | TC-VIS-006, TC-VIS-009 |
| BR-198 | AST | The assistant is answering many students. Try again in a minute. | `ASSISTANT_BUSY` | AssistantService | TC-AST-506 |
| BR-199 | AST | The answer was cut off. Ask again in a moment. | `ASSISTANT_INTERRUPTED` | OllamaAssistantModel | TC-AST-505 |
| BR-200 | AST | You have asked many questions in the last hour. Try again later. | `ASSISTANT_LIMIT` | AssistantService | TC-AST-004, TC-AST-504, TC-AST-300 |
| BR-201 | AST | The assistant could not answer. Ask in other words. | `ASSISTANT_NO_ANSWER` | AssistantService | TC-AST-008, TC-AST-503 |
| BR-202 | AST | End the conversation with your question. | `ASSISTANT_NO_QUESTION` | AssistantService | TC-AST-002, TC-AST-504 |
| BR-203 | AST | The assistant is offline right now. Try again later. | `ASSISTANT_OFFLINE` | OllamaAssistantModel | TC-AST-005, TC-AST-500, TC-AST-505, TC-AST-007 |
| BR-204 | Platform | Page must be 1 or more and page size between 1 and… | `BAD_PAGE` | PageQuery |  |
| BR-205 | Platform | You do not have access to Block… | `BLOCK_OUT_OF_SCOPE` | BlockScope | TC-NTF-042, TC-INV-020, TC-INV-003, TC-MNT-002 (+3) |
| BR-206 | Platform | The workbook is too large once unpacked. Keep only the list in it and upload it again. | `FILE_TOO_LARGE` | SheetFile |  |
| BR-207 | Platform | You do not have permission to do this. | `FORBIDDEN` | BlockScope | TC-AUTH-016, TC-AUTH-004 |
| BR-208 | Platform | No Block is assigned to your account. Contact the administrator. | `NO_BLOCK` | BlockScope |  |
| BR-209 | Platform | Set a CampusStay password before you continue. | `PASSWORD_REQUIRED` | AccountSetupGate | TC-AUTH-038 |
| BR-210 | Platform | Send your student details before you continue. | `PROFILE_REQUIRED` | AccountSetupGate | TC-AUTH-038, TC-AUTH-501 |
| BR-211 | Platform | Your session has ended. Sign in again. | `UNAUTHENTICATED` | CurrentUser | TC-AUTH-003, TC-AUTH-022, TC-AUTH-026 |
| BR-212 | Platform | Google sign-in could not start. Try again. | `VALIDATION_FAILED` | AuthController | TC-AUTH-013, TC-APP-003, TC-APP-010, TC-AST-002 (+4) |
