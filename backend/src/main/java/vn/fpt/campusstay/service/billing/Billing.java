package vn.fpt.campusstay.service.billing;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Billing public API: issuing and reading Invoices for other modules. Invoices are
 * identified to clients by their code ({@code INV-SP27-000123}); other modules
 * keep the numeric id.
 */
public interface Billing {

    /** @param termPrice the Application's Term price the Deposit is a share of */
    record DepositRequest(long termId, long studentId, long applicationId, String applicationCode, long termPrice,
            long amount, Instant dueAt) {
    }

    record IssuedInvoice(long id, String code, long amount, Instant dueAt) {
    }

    /**
     * An Invoice as other modules show it.
     *
     * @param type   contract type: {@code deposit}, {@code balance}, {@code utility}, {@code roomChange}, {@code damage},
     *               {@code termFee}
     * @param status contract label, e.g. {@code Unpaid}, {@code Paid}
     * @param method {@code Bank transfer} (a confirmed claim), {@code VietQR} or {@code Manual transfer} (before
     *               phase 5), or null while unpaid
     */
    record InvoiceLine(long id, String code, String type, String title, long amount, String status, Instant dueAt,
            Instant paidAt, String method) {
    }

    /** Invoices of a student in a Term: how many are due and the next one to pay. */
    record DueSummary(long due, long total, Optional<InvoiceLine> next) {
    }

    /** @param depositAmount the Deposit already invoiced; the Balance is the Term price minus it */
    record BalanceRequest(long termId, long studentId, long applicationId, String applicationCode, long allocationId,
            long buildingId, String room, long termPrice, long depositAmount, Instant dueAt) {
    }

    /**
     * The unpaid Balance Invoice of an Allocation: the Term price part, the Utility Deposit it includes and its
     * deadline.
     */
    record CheckInDue(String invoiceCode, long balance, long utilityDeposit, Instant dueAt) {
    }

    /**
     * Input of a check-out settlement.
     *
     * @param stayAllocationIds every Allocation of the student's Stay (Terms and moves): the Utility Deposit is held for
     *                          the whole Stay, so it is found on any of them
     * @param electricity       final reading in kWh; null (with {@code water}) for an estimate before the reading
     */
    record SettlementRequest(long termId, long studentId, long allocationId, List<Long> stayAllocationIds, long roomId,
            String room, long buildingId, BigDecimal electricity, BigDecimal water, long damageCharge, boolean mover) {
    }

    /**
     * A next-Term room fee (spec §6.10 step 4): 100 % of the next Term's price of the Bed's Room Type × the Room's Room
     * Class in that Term; no Deposit, the Utility Deposit stays held.
     */
    record TermFeeRequest(long termId, long studentId, long allocationId, long buildingId, String room, long price,
            Instant dueAt) {
    }

    /**
     * Records a meter reading of a Room when its residents change (spec §6.13, §5.1 M9): the Utility of the month is
     * split by time between such cuts. Refuses a reading lower than the Room's latest one ({@code 400}, fields named
     * with {@code fieldPrefix}).
     *
     * @param reason {@code TURNOVER} ({@code MOVE} was the operational move, removed by ADR-34)
     */
    void recordMeterCut(long roomId, String room, BigDecimal electricity, BigDecimal water, String reason,
            Long allocationId, long recordedBy, String fieldPrefix);

    /**
     * A student moved to another Bed: the move made a new Allocation of the same Term, so the Invoices that hold the
     * Bed (the Balance and the next-Term fee) follow it. Otherwise a moved student would look unbilled (a second fee)
     * or escape the forfeit of an unpaid Balance. Runs in the caller's transaction.
     */
    void followAllocation(long fromAllocationId, long toAllocationId);

    /**
     * Why a final reading of a Room cannot be used (lower than the Room's latest one, or far above it), or empty when it can. Unlike
     * the settlement it does not throw, so a caller can check many Rooms in one transaction.
     */
    Optional<String> readingProblem(long roomId, BigDecimal electricity, BigDecimal water);

    /** A meter cut: the day and the electricity (kWh) and water (m³) read then. */
    record MeterCut(LocalDate day, BigDecimal electricity, BigDecimal water) {
    }

    /** Room id → its latest meter cut (check-in, check-out, move, turnover); Rooms without one left out. */
    Map<Long, MeterCut> lastMeterCuts(Collection<Long> roomIds);

    /** A Room's meters on a day. */
    record MeterValue(LocalDate date, BigDecimal electricity, BigDecimal water) {
    }

    /** The Room's latest reading (a cut at a resident change or a monthly reading); empty when it has none. */
    Optional<MeterValue> lastReading(long roomId);

    /**
     * The Room's latest reading before the Allocation's check-out cut (its own cut and later readings left out): what a
     * finished check-out's reading is compared with; {@link #lastReading} when it has no check-out cut.
     */
    Optional<MeterValue> readingBeforeCheckOut(long roomId, long allocationId);

    /** The closed monthly reading a finished check-out's final Utility share started from; empty when none. */
    Optional<MeterValue> checkOutShareStart(long roomId, long allocationId);

    /** {@link #lastReading} of many Rooms in one query: Room id → its latest reading; Rooms without one left out. */
    Map<Long, MeterValue> lastReadings(Collection<Long> roomIds);

    /**
     * {@link #recordMeterCut} on a given day (a check-in inventory read the meters before it was confirmed). The
     * reading may not be lower than the latest one.
     */
    void recordMeterCutOn(long roomId, String room, LocalDate day, BigDecimal electricity, BigDecimal water,
            String reason, Long allocationId, long recordedBy);

    /** Issues the next-Term room fee "Room fee · Term · Room" and tells the student. */
    IssuedInvoice issueTermFee(TermFeeRequest request);

    /** Allocation id → its live next-Term fee (not void); Allocations without one are left out. */
    Map<Long, InvoiceLine> termFees(Collection<Long> allocationIds);

    /** Unpaid next-Term fees past their deadline with no claim waiting for confirmation, oldest first (spec §5.1 M7). */
    List<DueBalance> termFeesPastDue();

    /** The Utility Deposit held on paid Invoices of the Allocations (VND). */
    long utilityDepositHeld(Collection<Long> allocationIds);

    /**
     * The Utility Deposit settlement shown at check-out.
     *
     * @param periodLabel what the share covers ({@code since 02/01/2031}), null without an earlier reading
     * @param refund      held − share − unpaid − damage; negative = what the student still owes
     * @param freeKwh     free electricity per person taken off the share (the days since the last reading), 0 for none
     * @param freeM3      free water per person taken off the share
     * @param shareFrom   the Room's reading the share starts from (the last closed month), null without a reading
     */
    record Settlement(long held, String periodLabel, long share, long unpaid, long damage, long refund,
            BigDecimal freeKwh, BigDecimal freeM3, MeterValue shareFrom) {
    }

    /**
     * @param refundId the refund waiting for the Block Manager, when the refund is positive
     * @param invoice  the Invoice for what the student still owes, when the refund is negative
     */
    record SettledCheckOut(Settlement settlement, Optional<Long> refundId, Optional<IssuedInvoice> invoice) {
    }

    /** A line of a charge Invoice. */
    record ChargeLine(String label, long amount) {
    }

    /**
     * A charge for a student who holds a Bed: what is still owed at check-out ({@code DAMAGE}) or the difference of a
     * Room Class set back after the next-Term fee was paid ({@code ROOM_CHANGE}, spec §6.11 step 6, the only price
     * difference left). {@code title} is suffixed with the Term name.
     */
    record ChargeRequest(long termId, long studentId, Long allocationId, long buildingId, String type, String title,
            long amount, List<ChargeLine> lines, Instant dueAt, String reference) {
    }

    IssuedInvoice issueDeposit(DepositRequest request);

    /** Issues a charge Invoice and tells the student (in-app and push). */
    IssuedInvoice issueCharge(ChargeRequest request);

    /**
     * The whole of a paid Invoice back to the student outside the rules (a waitlisted Deposit, BE-APP-BIL-08): a
     * refund linked to the Invoice, waiting for a Manager, so the Invoice is refunded once. @return the refund, or
     * empty when the Invoice is not paid or already has a refund
     */
    Optional<RefundRequested> refundInFull(long invoiceId, String sourceType, long sourceId, String reason);

    /** Allocation id → its unpaid Balance; Allocations whose Balance is paid (or not issued) are left out. */
    Map<Long, CheckInDue> checkInDues(Collection<Long> allocationIds);

    /** Empty when the Balance (with its Utility Deposit) is paid or none was issued. */
    default Optional<CheckInDue> checkInDue(long allocationId) {
        return Optional.ofNullable(checkInDues(List.of(allocationId)).get(allocationId));
    }

    Settlement estimateCheckOut(SettlementRequest request);

    /**
     * Settles the Utility Deposit at check-out: records the final meter reading, settles unpaid utility
     * Invoices from the deposit, then requests the refund or invoices what is still owed.
     */
    SettledCheckOut settleCheckOut(SettlementRequest request, long recordedBy);

    /**
     * A check-out corrected by Staff's verification (spec 2026-12-06 R6): the share with {@code shareBefore} the
     * student's reading and {@code shareAfter} Staff's, {@code difference} = their gap + the damage difference.
     */
    record Correction(long shareBefore, long shareAfter, long difference) {
    }

    /**
     * Corrects a settled check-out by difference (spec R6): the check-out's meter cut takes Staff's reading
     * ({@code request.electricity/water}, null keeps it), the share is computed again at the check-out instant and
     * {@code request.damageCharge} is the damage difference. More owed: taken from the pending CHECK_OUT refund, the rest
     * a DAMAGE Invoice "Check-out correction". Less owed: added to the pending refund, else an OTHER refund. Issued
     * Invoices are never edited.
     */
    Correction correctCheckOut(SettlementRequest request, long recordedBy);

    /** Status label of the check-out refund of an Allocation ({@code Pending}, {@code Approved} …). */
    Optional<String> checkOutRefundStatus(long allocationId);

    /** A refund recorded by a rule: its id and amount (VND). */
    record RefundRequested(long id, long amount) {
    }

    /**
     * An unpaid Balance whose deadline passed with no claim waiting for confirmation (the forfeit job, spec §6.6).
     *
     * @param depositInvoiceId the paid Deposit of the same Application, null without one
     */
    record DueBalance(long invoiceId, String code, long allocationId, Long applicationId, long studentId, long termId,
            Instant dueAt, Long depositInvoiceId) {
    }

    /**
     * The unused part of a resident's room fee, refunded by a rule when a termination ends the stay (spec §6.15):
     * the room fee paid (Deposit + Balance without the Utility Deposit) × the days left from {@code from} to the end
     * of the stay ÷ the days of the stay × the rule's percentage.
     *
     * @param ruleTriggerCode {@code TERMINATION} or {@code NOT_ENROLLED}
     */
    record UnusedFeeRefund(long termId, long studentId, long allocationId, Long applicationId, Long buildingId,
            String sourceType, long sourceId, String reason, String ruleTriggerCode, LocalDate from,
            LocalDate stayStart, LocalDate stayEnd) {
    }

    /** Unpaid Balances past their deadline, oldest first (claims waiting stop the clock). */
    List<DueBalance> balancesPastDue();

    /**
     * Moves the deadline of the Allocation's unpaid Balance to {@code dueAt} when that is later (a Manager approving a
     * late check-in chose a later Balance deadline, never past the arrival day, spec §6.9); reminders start again.
     * Never moves a deadline earlier. @return whether it moved
     */
    boolean extendBalanceDeadline(long allocationId, Instant dueAt);

    /** @return the refund, empty when nothing was paid, no rule is active or the amount is 0 */
    Optional<RefundRequested> refundUnusedRoomFee(UnusedFeeRefund request);

    /** The Balance Invoice for a new Allocation; empty when the Deposit already covers the Term price. */
    Optional<IssuedInvoice> issueBalance(BalanceRequest request);

    /**
     * Voids an Invoice that is not paid; a paid one, or one whose claim waits for a Manager, is left alone.
     * @return whether it was voided
     */
    boolean voidUnpaid(long invoiceId, String reason);

    boolean isPaid(long invoiceId);

    List<InvoiceLine> invoicesOfApplication(long applicationId);

    /** Application id → its live Deposit Invoice. */
    Map<Long, InvoiceLine> depositsOf(Collection<Long> applicationIds);

    /** Invoices by id; unknown ids are left out. */
    Map<Long, InvoiceLine> invoices(Collection<Long> invoiceIds);

    DueSummary dueSummary(long studentId, long termId);

    /** Each student's next Invoice to pay in the Term (as {@link DueSummary#next}), in one read; students with none are left out. */
    Map<Long, InvoiceLine> nextDue(Collection<Long> studentIds, long termId);

    /** Any Invoice of the student, from any Term, that is Overdue. */
    boolean hasOverdueInvoice(long studentId);

    /** Those of the students with an Overdue Invoice of any Term, in one read. */
    Set<Long> withOverdueInvoice(Collection<Long> studentIds);

    /** Any payment claim of the student waiting for a Manager's confirmation. */
    boolean hasClaimWaiting(long studentId);

    /** Students with an overdue Invoice of any Term (Admin › Who may apply counts them). */
    long studentsWithOverdueInvoice();

    /** Students with an unpaid or overdue Invoice in the Term (Notifications email groups). */
    Set<Long> withUnpaid(long termId);

    /**
     * Records a refund of a paid Invoice by an active refund rule (Admin › Fees). Rules approved by
     * the System are approved at once; the others wait for their approver.
     *
     * @param ruleTriggerCode e.g. {@code CANCEL_BEFORE_RESULTS}
     * @return the refund, or empty when nothing was paid, no rule is active, the rule gives 0 or the Invoice already
     *         has a refund (an Invoice is refunded once)
     */
    Optional<RefundRequested> requestRefund(long invoiceId, String sourceType, long sourceId, String reason,
            String ruleTriggerCode);
}
