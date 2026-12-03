**Public pages** (11 pages)

| # | Screen | Route | Page title | Feature | Fields | Transactions |
|---|---|---|---|---|---|---|
| 1 | Checkin Overview | `/check-in/inventories` |  | Assignment and residence | 0 | 0 |
| 2 | Checkin Overview | `/check-in/inventories/bulk` |  | Assignment and residence | 0 | 0 |
| 3 | Checkin Student Reports | `/check-in/inventories/:id` |  | Assignment and residence | 0 | 0 |
| 4 | Checkin Report Detail | `/check-in/inventories/:id/report/:n` |  | Assignment and residence | 0 | 0 |
| 5 | Checkin Compare | `/check-in/inventories/:id/compare` |  | Assignment and residence | 0 | 0 |
| 6 | Checkin Evidence | `/check-in/inventories/:id/evidence` |  | Assignment and residence | 0 | 0 |
| 7 | Sign In | `/signin` |  | Accounts | 1 | 0 |
| 8 | Forgot Password | `/forgot-password` |  | Accounts | 0 | 1 |
| 9 | Reset Password | `/reset-password` |  | Accounts | 0 | 1 |
| 10 | Reset Password | `/set-password` |  | Accounts | 0 | 1 |
| 11 | First Password | `/account/password` |  | Accounts | 0 | 1 |

**Student portal** (28 pages)

| # | Screen | Route | Page title | Feature | Fields | Transactions |
|---|---|---|---|---|---|---|
| 1 | Student Home | `/student` |  | Reports and dashboards | 0 | 0 |
| 2 | Apply Term | `/student/apply/term` |  | Applications | 0 | 0 |
| 3 | Apply Room | `/student/apply/room` |  | Assignment and residence | 1 | 0 |
| 4 | Apply Roommate | `/student/apply/roommate` |  | Applications | 8 | 1 |
| 5 | Apply Personal | `/student/apply/personal` |  | Applications | 2 | 0 |
| 6 | Apply Review | `/student/apply/review` |  | Applications | 1 | 1 |
| 7 | My Applications | `/student/applications` |  | Applications | 0 | 0 |
| 8 | Application Detail | `/student/applications/:id` |  | Applications | 1 | 2 |
| 9 | Roommate Invitation | `/student/roommate-invitation` |  | Applications | 3 | 1 |
| 10 | Round2 Offer | `/student/round-2-offer` |  | Assignment and residence | 1 | 1 |
| 11 | My Invoices | `/student/invoices` |  | Billing | 0 | 0 |
| 12 | Invoice Detail | `/student/invoices/:id` |  | Billing | 0 | 1 |
| 13 | Invoice Payment | `/student/invoices/:id/pay` |  | Billing | 2 | 2 |
| 14 | My Room | `/student/room` |  | Assignment and residence | 0 | 0 |
| 15 | Check In Inventory | `/student/room/inventory` |  | Assignment and residence | 10 | 9 |
| 16 | Check Out | `/student/room/check-out` |  | Assignment and residence | 6 | 2 |
| 17 | My Requests | `/student/requests` |  | Requests and Term transition | 1 | 2 |
| 18 | New Maintenance Request | `/student/requests/maintenance/new` |  | Requests and Term transition | 12 | 1 |
| 19 | New Room Change Request | `/student/requests/room-change/new` |  | Requests and Term transition | 9 | 1 |
| 20 | Swap Specific | `/student/requests/swap/new` |  | Requests and Term transition | 4 | 1 |
| 21 | Swap Board | `/student/requests/swap/board` |  | Requests and Term transition | 6 | 3 |
| 22 | Swap Invitation | `/student/requests/swap/invitations/:id` |  | Requests and Term transition | 0 | 1 |
| 23 | Notifications | `/student/notifications` |  | Notifications | 0 | 2 |
| 24 | Verification | `/student/verification` |  | Accounts | 14 | 1 |
| 25 | My Data | `/student/my-data` |  | Accounts | 1 | 3 |
| 26 | Registration Period | `/student/registration-periods/:termId` |  | Terms and settings | 0 | 0 |
| 27 | My Family Days | `/student/family-days` |  | Family Day | 0 | 0 |
| 28 | My Family Day | `/student/family-days/:id` |  | Family Day | 0 | 0 |

**Staff portal** (31 pages)

| # | Screen | Route | Page title | Feature | Fields | Transactions |
|---|---|---|---|---|---|---|
| 1 | Staff Dashboard | `/staff` |  | Reports and dashboards | 0 | 1 |
| 2 | My Schedule | `/staff/schedule` | My schedule | Accounts | 0 | 0 |
| 3 | Inventory | `/staff/inventory` |  | Inventory | 4 | 3 |
| 4 | Room Hub | `/staff/rooms/:code` |  | Inventory | 0 | 0 |
| 5 | Door Codes | `/staff/door-codes` | Door codes | Inventory | 3 | 6 |
| 6 | Furniture | `/staff/furniture` | Furniture | Inventory | 21 | 5 |
| 7 | Meter Readings | `/staff/meter-readings` | Meter readings | Billing | 9 | 5 |
| 8 | Maintenance Queue | `/staff/maintenance` | Maintenance | Maintenance and inspections | 0 | 1 |
| 9 | Maintenance Detail | `/staff/maintenance/:id` |  | Maintenance and inspections | 7 | 5 |
| 10 | Inspection Checklist | `/staff/inspections` | Inspections | Maintenance and inspections | 0 | 1 |
| 11 | Inspection Room Page | `/staff/inspections/:runId/rooms/:roomCode` |  | Maintenance and inspections | 7 | 2 |
| 12 | Room Change Queue | `/staff/room-changes` | Next-term room changes | Requests and Term transition | 3 | 3 |
| 13 | Swap Requests | `/staff/room-changes/swaps` | Next-term swaps | Requests and Term transition | 1 | 1 |
| 14 | Term Transition | `/staff/next-term` |  | Requests and Term transition | 1 | 0 |
| 15 | Term Transition | `/staff/next-term/:tab` |  | Requests and Term transition | 1 | 0 |
| 16 | Operational Moves | `/staff/moves` | Room transfers | Assignment and residence | 7 | 1 |
| 17 | Check In Desk | `/staff/check-in` | Check-in | Assignment and residence | 3 | 2 |
| 18 | Final Reports | `/staff/final-reports` |  | Reports and dashboards | 0 | 0 |
| 19 | Check Out Overview | `/staff/check-out` |  | Assignment and residence | 0 | 0 |
| 20 | Check Out Student | `/staff/check-out/:id` |  | Assignment and residence | 0 | 0 |
| 21 | Check Out Meters | `/staff/check-out/:id/meters` |  | Billing | 0 | 0 |
| 22 | Check Out Furniture | `/staff/check-out/:id/furniture` |  | Assignment and residence | 0 | 0 |
| 23 | Check Out Settlement | `/staff/check-out/:id/settlement` |  | Assignment and residence | 0 | 0 |
| 24 | Students | `/staff/students` | Students | Accounts | 6 | 0 |
| 25 | Student Hub | `/staff/students/:id` |  | Accounts | 24 | 4 |
| 26 | Family Days | `/staff/family-days` | Family Days | Family Day | 1 | 1 |
| 27 | Family Day Detail | `/staff/family-days/:id` |  | Family Day | 3 | 5 |
| 28 | Visitor Desk | `/staff/family-days/:id/desk` |  | Family Day | 4 | 4 |
| 29 | Family Day Stats | `/staff/family-day-stats` | Family Day statistics | Family Day | 0 | 0 |
| 30 | Family Day Stats Detail | `/staff/family-day-stats/:id` |  | Family Day | 0 | 0 |
| 31 | Announcements | `/staff/announcements` | Announcements | Notifications | 14 | 2 |

**Manager portal** (47 pages)

| # | Screen | Route | Page title | Feature | Fields | Transactions |
|---|---|---|---|---|---|---|
| 1 | Manager Dashboard | `/manager` |  | Reports and dashboards | 0 | 0 |
| 2 | Check Out Reviews | `/manager/approvals/check-out-charges` | Check-out charges | Assignment and residence | 1 | 1 |
| 3 | Application Queue | `/manager/applications` | Applications | Applications | 2 | 2 |
| 4 | Application Review | `/manager/applications/:id` |  | Applications | 0 | 2 |
| 5 | Assignment Runs | `/manager/assignment` | Assignment | Assignment and residence | 0 | 2 |
| 6 | Proposal Review | `/manager/assignment/:runId` |  | Assignment and residence | 4 | 3 |
| 7 | Payments | `/manager/payments` | Payments | Billing | 5 | 2 |
| 8 | Payment Claims | `/manager/payment-claims` | Payment confirmations | Billing | 6 | 3 |
| 9 | Terminations | `/manager/terminations` | Terminations | Assignment and residence | 7 | 2 |
| 10 | Family Days | `/manager/family-days` | Family Days | Family Day | 1 | 1 |
| 11 | Family Day Detail | `/manager/family-days/:id` |  | Family Day | 3 | 5 |
| 12 | Visitor Desk | `/manager/family-days/:id/desk` |  | Family Day | 4 | 4 |
| 13 | Family Day Stats | `/manager/family-day-stats` | Family Day statistics | Family Day | 0 | 0 |
| 14 | Family Day Stats Detail | `/manager/family-day-stats/:id` |  | Family Day | 0 | 0 |
| 15 | Room Change Queue | `/manager/room-changes` | Next-term room changes | Requests and Term transition | 3 | 3 |
| 16 | Swap Requests | `/manager/room-changes/swaps` | Next-term swaps | Requests and Term transition | 1 | 1 |
| 17 | Term Transition | `/manager/next-term` |  | Requests and Term transition | 1 | 0 |
| 18 | Term Transition | `/manager/next-term/:tab` |  | Requests and Term transition | 1 | 0 |
| 19 | Operational Moves | `/manager/moves` | Room transfers | Assignment and residence | 7 | 1 |
| 20 | Reconciliation | `/manager/reconciliation` | Reconciliation | Assignment and residence | 4 | 3 |
| 21 | Inventory | `/manager/inventory` |  | Inventory | 4 | 3 |
| 22 | Room Hub | `/manager/rooms/:code` |  | Inventory | 0 | 0 |
| 23 | Room Classes By Term | `/manager/room-classes` | Room tiers by term | Assignment and residence | 7 | 1 |
| 24 | Door Codes | `/manager/door-codes` | Door codes | Inventory | 3 | 6 |
| 25 | Furniture | `/manager/furniture` | Furniture | Inventory | 21 | 5 |
| 26 | Maintenance Queue | `/manager/maintenance` | Maintenance | Maintenance and inspections | 0 | 1 |
| 27 | Maintenance Detail | `/manager/maintenance/:id` |  | Maintenance and inspections | 7 | 5 |
| 28 | Inspection Schedule | `/manager/inspections` |  | Maintenance and inspections | 15 | 4 |
| 29 | Block Finance | `/manager/finance` |  | Billing | 6 | 5 |
| 30 | Block Staff | `/manager/staff` |  | Accounts | 7 | 3 |
| 31 | Routing Rules | `/manager/routing-rules` |  | Maintenance and inspections | 11 | 3 |
| 32 | Escalations | `/manager/escalations` |  | Maintenance and inspections | 2 | 1 |
| 33 | Block Reports | `/manager/reports` |  | Reports and dashboards | 0 | 1 |
| 34 | Occupancy Report | `/manager/reports/occupancy` | Occupancy report | Reports and dashboards | 0 | 1 |
| 35 | Financial Report | `/manager/reports/financial` | Financial report | Reports and dashboards | 0 | 1 |
| 36 | Block Settings | `/manager/block-settings` |  | Terms and settings | 3 | 1 |
| 37 | Students | `/manager/students` | Students | Accounts | 6 | 0 |
| 38 | Student Hub | `/manager/students/:id` |  | Accounts | 24 | 4 |
| 39 | Student Import | `/manager/student-import` | Import student list | Accounts | 2 | 3 |
| 40 | Erasure Requests | `/manager/erasure-requests` | Erasure requests | Requests and Term transition | 2 | 1 |
| 41 | Staff Accounts | `/manager/staff-accounts` | Staff accounts | Accounts | 10 | 2 |
| 42 | Staff Activity | `/manager/staff-activity` | Staff activity | Accounts | 6 | 0 |
| 43 | Staff Schedule | `/manager/staff-schedule` | Work schedule | Accounts | 2 | 7 |
| 44 | Term Requests | `/manager/term-requests` | Registration-period requests | Terms and settings | 26 | 5 |
| 45 | Term Dashboard | `/manager/terms` |  | Terms and settings | 0 | 0 |
| 46 | Term Dashboard | `/manager/terms/:id` |  | Terms and settings | 0 | 0 |
| 47 | Announcements | `/manager/announcements` | Announcements | Notifications | 14 | 2 |

**Admin portal** (24 pages)

| # | Screen | Route | Page title | Feature | Fields | Transactions |
|---|---|---|---|---|---|---|
| 1 | Admin Dashboard | `/admin` | System overview | Reports and dashboards | 0 | 0 |
| 2 | Terms | `/admin/terms` | Terms | Terms and settings | 0 | 0 |
| 3 | New Term | `/admin/terms/new` | New term | Terms and settings | 4 | 1 |
| 4 | Term Wizard | `/admin/terms/:id` |  | Terms and settings | 16 | 2 |
| 5 | Term Requests | `/admin/term-requests` | Registration-period requests | Terms and settings | 26 | 5 |
| 6 | Refunds Terminations | `/admin/refunds` |  | Billing | 6 | 0 |
| 7 | Announcements | `/admin/announcements` | Announcements | Notifications | 14 | 2 |
| 8 | Room Types | `/admin/room-types` | Room types | Assignment and residence | 10 | 1 |
| 9 | Room Classes | `/admin/room-classes` | Room tiers | Assignment and residence | 10 | 2 |
| 10 | Eligibility Rules | `/admin/eligibility` |  | Terms and settings | 4 | 0 |
| 11 | Matching Criteria | `/admin/matching` |  | Terms and settings | 2 | 1 |
| 12 | Inspection Checklists | `/admin/inspection-checklists` | Inspection checklists | Maintenance and inspections | 10 | 6 |
| 13 | Notification Templates | `/admin/notifications` | Notification Templates | Notifications | 8 | 2 |
| 14 | Send Email | `/admin/notifications/send` |  | Notifications | 18 | 1 |
| 15 | System Parameters | `/admin/system-parameters` |  | Terms and settings | 9 | 0 |
| 16 | Demo Data | `/admin/demo` | Demo data | Terms and settings | 0 | 0 |
| 17 | Buildings | `/admin/buildings` | Buildings | Inventory | 12 | 2 |
| 18 | Furniture Types | `/admin/furniture-types` | Furniture types | Inventory | 18 | 2 |
| 19 | Users Roles | `/admin/users` | Users and Roles | Accounts | 15 | 1 |
| 20 | Audit Log | `/admin/audit-log` | Audit log | Accounts | 4 | 1 |
| 21 | System Health | `/admin/system-health` | System health | Common | 0 | 0 |
| 22 | Students | `/admin/students` | Students | Accounts | 6 | 0 |
| 23 | Student Hub | `/admin/students/:id` |  | Accounts | 24 | 4 |
| 24 | Student Import | `/admin/student-import` | Import student list | Accounts | 2 | 3 |

**Student mobile app** (31 screens)

| # | Screen | File |
|---|---|---|
| 1 | Verification | `screens/account.dart` |
| 2 | Change Password | `screens/account.dart` |
| 3 | Account | `screens/account.dart` |
| 4 | Applications Page | `screens/activity.dart` |
| 5 | Requests Page | `screens/activity.dart` |
| 6 | Payments Page | `screens/activity.dart` |
| 7 | Application | `screens/applications.dart` |
| 8 | Roommate Invitation | `screens/applications.dart` |
| 9 | Round2 Offer | `screens/applications.dart` |
| 10 | Apply | `screens/apply.dart` |
| 11 | Assistant | `screens/assistant.dart` |
| 12 | Check Out | `screens/checkout.dart` |
| 13 | Family Days | `screens/family_day.dart` |
| 14 | Family Day | `screens/family_day.dart` |
| 15 | Handover | `screens/handover.dart` |
| 16 | Home | `screens/home.dart` |
| 17 | Board | `screens/home.dart` |
| 18 | Notifications | `screens/notifications.dart` |
| 19 | Payments | `screens/payments.dart` |
| 20 | Invoice Detail | `screens/payments.dart` |
| 21 | Invoice | `screens/payments.dart` |
| 22 | My Data | `screens/privacy.dart` |
| 23 | Registration Period | `screens/registration.dart` |
| 24 | Maintenance | `screens/requests.dart` |
| 25 | New Maintenance | `screens/requests.dart` |
| 26 | New Room Change | `screens/requests.dart` |
| 27 | Swap | `screens/requests.dart` |
| 28 | Swap Invitation | `screens/requests.dart` |
| 29 | Room | `screens/room.dart` |
| 30 | Sign In | `screens/sign_in.dart` |
| 31 | Set Password | `screens/sign_in.dart` |
