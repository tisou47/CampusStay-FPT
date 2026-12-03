**Scheduled jobs** (16)

| Class | Method | Schedule | What it does |
|---|---|---|---|
| ApplicationExpiryJob | run | every 5m (setting campusstay.app.expiry-interval) |  |
| DutyPresence | sweep | every 5m (setting campusstay.auth.duty-interval) | A Staff member's or Manager's duty follows their presence: signing in (or using the app again) puts them on duty; signing out, or no live session used within workload.duty_idle_minutes, takes them off. |
| EmailOutboxDispatcher | dispatch | every 30s (setting campusstay.mail.dispatch-interval) |  |
| EscalationJob | run | every 15m (setting campusstay.req.sla-interval) |  |
| FamilyDayJob | run | every 5m (setting campusstay.vis.family-day-interval) |  |
| InspectionJob | run | cron ${campusstay.mnt.inspection-cron:0 0 6 * * *} |  |
| MeterReminderJob | run | every 1h (setting campusstay.bil.meter-interval) |  |
| OverdueJob | run | every 1h (setting campusstay.bil.overdue-interval) |  |
| PaymentReminderJob | run | every 1h (setting campusstay.bil.reminder-interval) |  |
| RefundAccountRetention | daily | cron ${campusstay.bil.refund-account-retention-cron:0 30 3 * * *} |  |
| RenewalJobs | run | every 15m (setting campusstay.asg.renewal-interval) |  |
| ResidenceJobs | forfeit | every 5m (setting campusstay.asg.forfeit-interval) |  |
| ResidenceJobs | release | every 15m (setting campusstay.asg.release-interval) |  |
| SessionService | purgeOldSessions | cron 0 15 3 * * * | Opaque bearer sessions (ADR-07). |
| SwapExpiryJob | run | every 5m (setting campusstay.req.expiry-interval) |  |
| WeekScheduleService | remindJob | cron 0 5 * * * * | The weekly handover of the Staff schedule: shifts repeat every week, and a Manager sends next week's schedule to the Staff of their Blocks (each Staff member is told their shifts). |

**Event listeners** (24): a domain event published by one feature and handled by another, in the same transaction or after commit.

| Event | Handled by | When | What it does |
|---|---|---|---|
| AllocationForfeited | ApplicationService.on | same transaction | The Application lifecycle up to submission (S2): create with a Deposit Invoice, roommate invitation and its answer, Deposit payment, cancellation and expiry. |
| AllocationMoved | NextTermRequestsService.on | same transaction | Every next-Term request of a requests window still waiting for a decision, in one list (spec §5.1 M4: Managers decide in bulk), and the bulk decision itself. |
| DoorCodeActivated | DoorCodeRelease.on | same transaction |  |
| FurnitureDamaged | FurnitureService.on | same transaction |  |
| FurnitureFoundDamaged | FurnitureFoundListener.on | same transaction |  |
| FurnitureRepairLogged | FurnitureService.on | same transaction |  |
| MaintenanceReported | MaintenanceRouting.on | same transaction |  |
| NextTermAllocationCancelled | NextTermRequestsService.on | same transaction | Every next-Term request of a requests window still waiting for a decision, in one list (spec §5.1 M4: Managers decide in bulk), and the bulk decision itself. |
| PasswordResetRequested | AuthEmailListener.on | same transaction |  |
| PaymentClaimRejected | ApplicationService.on | same transaction | The Application lifecycle up to submission (S2): create with a Deposit Invoice, roommate invitation and its answer, Deposit payment, cancellation and expiry. |
| PaymentClaimRejected | ForfeitService.on | same transaction | The forfeit (spec §6.6, §8): an Allocation whose Balance is still unpaid at its deadline, with no claim waiting for confirmation and no approved late check-in still running, is cancelled; the Balance is void and the Deposit is kept (refund rule "Balance not paid", default 0 %). |
| PaymentClaimRejected | JdbcBilling.on | same transaction | Implements Billing. |
| PaymentClaimRejected | RenewalService.on | same transaction | The requests window of a Term (spec §5.1, §6.10). |
| PaymentConfirmed | ApplicationService.on | same transaction | The Application lifecycle up to submission (S2): create with a Deposit Invoice, roommate invitation and its answer, Deposit payment, cancellation and expiry. |
| PaymentConfirmed | DoorCodeRelease.on | same transaction | Releases a Room's door code to its paid residents (ADR-23, spec §6.8): (a) the Balance or the next-Term fee is paid, (b) the Term's check-in start has come, (c) the Room's code is confirmed on the lock and no change is waiting because someone left. |
| PaymentConfirmed | RenewalService.on | same transaction | The requests window of a Term (spec §5.1, §6.10). |
| PaymentConfirmed | UtilityDebtService.on | same transaction |  |
| ResidentLeftRoom | DoorCodeRotation.on | same transaction |  |
| RoomTypeBedsChanged | RoomTypeBedsListener.on | same transaction |  |
| StudentNotEnrolled | ApplicationReviewService.on | same transaction |  |
| StudentNotEnrolled | RenewalService.on | same transaction | The requests window of a Term (spec §5.1, §6.10). |
| TerminationCancelled | UtilityDebtService.on | same transaction |  |
| TerminationStarted | UtilityDebtService.on | same transaction |  |
| UtilityTerminationDue | TerminationService.on | same transaction | Terminations of a stay (spec §6.15, D-27): Utility debt (automatic, from Billing's rule), not enrolled, or a Manager's decision with a reason. |
