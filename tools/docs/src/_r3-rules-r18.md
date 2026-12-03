The table below lists the deadline, money, Bed and operations rules added on 04/12/2026. Each rule names the setting an Administrator may change (if any) and the test cases that check it.

Table: Deadline, money, Bed and operations rules
| Rule | What the system does | Setting | Test cases |
|---|---|---|---|
| Fee deadline of a fee issued late | A next-Term fee is due at the later of its milestone and 72 hours after it is issued, also when it is issued after check-in opened. Managers are reminded when the issue date passed. | `renewal.fee_min_hours` | TC-REG-701 |
| Releasing a Bed | Only an Allocation nobody lives in is cancelled. A resident's Allocation ends only at the check-out desk or at the Term transition. | — | TC-REG-700, TC-REG-702 |
| Overdue money waiting for confirmation | An overdue Invoice only claimed as paid is still a debt. A claim made before the deadline is not. After 3 rejected claims only a Manager records the payment. A claim waiting over 48 hours is escalated. | `payment.rejections_to_office`, `payment.claim_decide_hours` | TC-REG-703, TC-REG-704, TC-REG-705 |
| Money confirmed for a released Bed | The payment is recorded and a full refund is created. | — | TC-REG-706, TC-REG-707 |
| Applications without a Bed | When check-in starts, an Application still without a Bed closes and its Deposit is refunded in full. Managers are reminded 3 days before. | — | TC-REG-708 |
| Refund at check-out | The refund waits while a payment claim of the student waits. An unpaid damage Invoice is taken from it. The student may still leave. | — | TC-REG-711 |
| Late residents and the next Term | Who becomes a resident, or whose termination is cancelled, before filing closes receives a next-Term Bed when one is free. | — | TC-REG-709, TC-REG-710 |
| Committing an assignment | A run may be tried at any time. It is committed after registration closed and nobody waits for a Deposit or a decision; a Manager may commit earlier with a reason kept in the Audit Log. | — | TC-CFG-041 |
| Family Day after leaving the Block | Leaving the Block cancels the student's future registrations and their passes. A guest already inside is not affected. | — | TC-OPS-700, TC-OPS-701 |
| Occupied Bed and separate payer | Nobody is checked in to a Bed somebody still lives in. The Manager who decides a refund may be forbidden to pay it. | `refund.separate_payer` | TC-REG-712 |
| Reasons and database refusals | A rejected Application always has a reason. A value the database refuses never becomes a server error. | — | TC-API-001 |
| Reopened Maintenance Request | Reopening starts a new deadline; from the third time it goes to a Manager. The student may withdraw a request nobody started. | — | TC-OPS-704 |
| Rooms left out of an inspection | They become a follow-up run due in 3 days. | — | TC-OPS-705 |
| Guests past their time slot | The student is reminded after 15 minutes, Managers are told after 30. | `family_day.overdue_remind_minutes` | TC-OPS-702 |
| Round 2 | Beds are offered by priority group, then by the time the Deposit was paid. | — | TC-CFG-042 |
| Transfers nobody claimed, or of another amount | A Manager records them. The excess is refunded; a smaller amount is refunded or waits for the rest; a transfer for a void Invoice is refunded in full. | — | TC-REG-713 |
| Family Day time slots and names | A slot stays in one day within the opening hours. A name has only letters, spaces, apostrophes and hyphens. | `family_day.open_hour`, `family_day.close_hour` | TC-OPS-703 |
| Order of a Term's milestones | Registration closes, results, room-fee deadline, first and last check-in day follow in this order; check-out ends at most 14 days after the Term. | — | TC-CFG-040 |
| Meter readings | A reading lower than the last one, or beyond what one Room can use since then, is refused before it is billed. | `utility.max_kwh_per_day`, `utility.max_m3_per_day` | TC-BIL-620 |
