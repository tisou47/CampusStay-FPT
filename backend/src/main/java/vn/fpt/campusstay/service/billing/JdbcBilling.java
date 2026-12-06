package vn.fpt.campusstay.service.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.event.PaymentClaimRejected;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.event.InvoiceIssued;
import vn.fpt.campusstay.service.setting.FeePolicy;
import vn.fpt.campusstay.service.setting.TermCatalog;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.service.setting.UtilityPolicy;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.config.PaymentProperties;
import vn.fpt.campusstay.repository.billing.InvoiceStore;

/**
 * Implements {@link Billing}. Invoice code and transfer content come from the
 * row id in the same statement ({@code INV-SP27-000123}, {@code CSTAY000123}),
 * so both are unique without a retry loop.
 */
@Component
class JdbcBilling implements Billing {

    private final JdbcClient jdbc;
    private final InvoiceStore invoices;
    private final TermCatalog terms;
    private final UserDirectory users;
    private final FeePolicy fees;
    private final PaymentProperties payment;
    private final JsonMapper json;
    private final AuditLog audit;
    private final CheckOutSettlements settlements;
    private final UtilityPolicy utility;
    private final ApplicationEventPublisher events;
    private final UtilityDebtService debts;
    private final Clock clock;

    JdbcBilling(JdbcClient jdbc, InvoiceStore invoices, TermCatalog terms, UserDirectory users, FeePolicy fees,
            PaymentProperties payment, JsonMapper json, AuditLog audit, CheckOutSettlements settlements,
            UtilityPolicy utility, ApplicationEventPublisher events, UtilityDebtService debts, Clock clock) {
        this.jdbc = jdbc;
        this.invoices = invoices;
        this.terms = terms;
        this.users = users;
        this.fees = fees;
        this.payment = payment;
        this.json = json;
        this.audit = audit;
        this.settlements = settlements;
        this.utility = utility;
        this.events = events;
        this.debts = debts;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public IssuedInvoice issueDeposit(DepositRequest r) {
        TermSummary term = term(r.termId());
        BigDecimal rate = fees.depositRate(r.termId());
        String line = "Deposit " + rate.movePointRight(2).stripTrailingZeros().toPlainString() + "% of the Term price "
                + vnd(r.termPrice());
        return insert(new Draft(term, r.studentId(), r.applicationId(), null, null, "DEPOSIT", "Deposit · " + term.name(),
                r.amount(), List.of(Map.of("label", line, "amount", r.amount())), r.dueAt(),
                "Application " + r.applicationCode(), 0));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<IssuedInvoice> issueBalance(BalanceRequest r) {
        long utility = fees.utilityDeposit(r.termId());
        long amount = r.termPrice() - r.depositAmount() + utility;
        if (amount <= 0) {
            return Optional.empty();
        }
        TermSummary term = term(r.termId());
        List<Map<String, Object>> lines = new ArrayList<>(List.of(
                Map.of("label", "Term price · Room " + r.room(), "amount", r.termPrice()),
                Map.of("label", "Deposit already invoiced", "amount", -r.depositAmount())));
        if (utility > 0) {
            lines.add(Map.of("label", "Utility Deposit (held until check-out)", "amount", utility));
        }
        return Optional.of(insert(new Draft(term, r.studentId(), r.applicationId(), r.allocationId(), r.buildingId(),
                "BALANCE", "Balance · " + term.name(), amount, lines, r.dueAt(),
                "Application " + r.applicationCode() + " · Room " + r.room(), utility)));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordMeterCut(long roomId, String room, BigDecimal electricity, BigDecimal water, String reason,
            Long allocationId, long recordedBy, String fieldPrefix) {
        settlements.checkReading(roomId, room, electricity, water, fieldPrefix, true);
        jdbc.sql("""
                INSERT INTO bil_meter_cut (room_id, cut_date, electricity, water, reason, allocation_id, recorded_by)
                VALUES (:room, :day, :electricity, :water, :reason, :allocation, :by)
                """)
                .param("room", roomId).param("day", LocalDate.ofInstant(Instant.now(clock), TimeConfig.CAMPUS_ZONE))
                .param("electricity", electricity).param("water", water).param("reason", reason)
                .param("allocation", allocationId).param("by", recordedBy).update();
        audit.record("METER_CUT", AuditLog.Tone.INFO, "Room", roomId, "Room " + room,
                Map.of("reason", reason, "electricity", electricity, "water", water));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void followAllocation(long fromAllocationId, long toAllocationId) {
        jdbc.sql("""
                UPDATE bil_invoice SET allocation_id = :to, updated_at = :now, version = version + 1
                WHERE allocation_id = :from AND type IN ('BALANCE', 'TERM_FEE')
                """).param("to", toAllocationId).param("from", fromAllocationId)
                .param("now", Timestamp.from(Instant.now(clock))).update();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, MeterCut> lastMeterCuts(Collection<Long> roomIds) {
        Map<Long, MeterCut> result = new HashMap<>();
        if (roomIds == null || roomIds.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                SELECT DISTINCT ON (room_id) room_id, cut_date, electricity, water FROM bil_meter_cut
                WHERE room_id IN (:rooms) ORDER BY room_id, cut_date DESC, created_at DESC, id DESC
                """)
                .param("rooms", List.copyOf(roomIds))
                .query((rs, i) -> Map.entry(rs.getLong("room_id"), new MeterCut(rs.getObject("cut_date", LocalDate.class),
                        rs.getBigDecimal("electricity"), rs.getBigDecimal("water")))).list()
                .forEach(e -> result.put(e.getKey(), e.getValue()));
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public IssuedInvoice issueTermFee(TermFeeRequest r) {
        TermSummary term = term(r.termId());
        String title = "Room fee · " + term.name();
        IssuedInvoice issued = insert(new Draft(term, r.studentId(), null, r.allocationId(), r.buildingId(), "TERM_FEE",
                title, r.price(), List.of(Map.of("label", "Room fee · " + term.name() + " · Room " + r.room(),
                        "amount", r.price())), r.dueAt(), "Next-Term fee · Room " + r.room(), 0));
        events.publishEvent(new InvoiceIssued(issued.id(), issued.code(), r.studentId(), title, issued.amount(),
                issued.dueAt()));
        return issued;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, InvoiceLine> termFees(Collection<Long> allocationIds) {
        Map<Long, InvoiceLine> result = new HashMap<>();
        if (allocationIds == null || allocationIds.isEmpty()) {
            return result;
        }
        jdbc.sql("SELECT " + InvoiceStore.COLUMNS + """
                 FROM bil_invoice WHERE allocation_id IN (:allocations) AND type = 'TERM_FEE' AND status <> 'VOID'
                """).param("allocations", List.copyOf(allocationIds)).query(InvoiceStore::map).list()
                .forEach(i -> result.put(i.allocationId(), line(i)));
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<DueBalance> termFeesPastDue() {
        return jdbc.sql("""
                SELECT id, code, allocation_id, student_id, term_id, due_at FROM bil_invoice
                WHERE type = 'TERM_FEE' AND status IN ('UNPAID', 'OVERDUE') AND due_at < :now AND allocation_id IS NOT NULL
                ORDER BY due_at, id
                """).param("now", Timestamp.from(Instant.now(clock)))
                .query((rs, i) -> new DueBalance(rs.getLong("id"), rs.getString("code"), rs.getLong("allocation_id"),
                        null, rs.getLong("student_id"), rs.getLong("term_id"), InvoiceStore.instant(rs, "due_at"), null))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public long utilityDepositHeld(Collection<Long> allocationIds) {
        if (allocationIds == null || allocationIds.isEmpty()) {
            return 0;
        }
        return jdbc.sql("""
                SELECT coalesce(sum(utility_deposit), 0) FROM bil_invoice
                WHERE allocation_id IN (:allocations) AND status = 'PAID'
                """).param("allocations", List.copyOf(allocationIds)).query(Long.class).single();
    }

    private record Draft(TermSummary term, long studentId, Long applicationId, Long allocationId, Long buildingId,
            String type, String title, long amount, List<? extends Map<String, ?>> lines, Instant dueAt,
            String reference, long utilityDeposit) {
    }

    /** One statement: the code and transfer content come from the new row id. */
    private IssuedInvoice insert(Draft d) {
        UserDirectory.StudentProfile student = users.studentProfile(d.studentId())
                .orElseThrow(() -> new IllegalStateException("Invoice for a user who is not a student: " + d.studentId()));
        return jdbc.sql("""
                WITH next AS (SELECT nextval(pg_get_serial_sequence('bil_invoice', 'id')) AS id)
                INSERT INTO bil_invoice (id, code, term_id, student_id, application_id, allocation_id, building_id, type,
                                         title, amount, utility_deposit, status, lines, transfer_content, issued_at, due_at,
                                         reference, student_name, student_code, gender)
                OVERRIDING SYSTEM VALUE
                SELECT id, 'INV-' || :termCode || '-' || lpad(id::text, greatest(6, length(id::text)), '0'),
                       :term, :student, :application, :allocation, :building, :type, :title, :amount, :utility, 'UNPAID',
                       CAST(:lines AS jsonb), :prefix || lpad(id::text, greatest(6, length(id::text)), '0'), :now, :due,
                       :reference, :studentName, :studentCode, :gender
                FROM next
                RETURNING id, code
                """)
                .param("termCode", d.term().code())
                .param("term", d.term().id())
                .param("student", d.studentId())
                .param("application", d.applicationId())
                .param("allocation", d.allocationId())
                .param("building", d.buildingId())
                .param("type", d.type())
                .param("title", d.title())
                .param("amount", d.amount())
                .param("utility", d.utilityDeposit())
                .param("lines", json.writeValueAsString(d.lines()))
                .param("prefix", payment.transferPrefix())
                .param("now", Timestamp.from(Instant.now(clock)))
                .param("due", Timestamp.from(d.dueAt()))
                .param("reference", d.reference())
                .param("studentName", student.name())
                .param("studentCode", student.studentCode())
                .param("gender", student.gender())
                .query((rs, i) -> new IssuedInvoice(rs.getLong("id"), rs.getString("code"), d.amount(), d.dueAt()))
                .single();
    }

    private TermSummary term(long termId) {
        return terms.findPublished(termId)
                .orElseThrow(() -> new IllegalStateException("Invoice for a Term that is not published: " + termId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean voidUnpaid(long invoiceId, String reason) {
        return jdbc.sql("""
                UPDATE bil_invoice SET status = 'VOID', voided_reason = :reason, updated_at = :now, version = version + 1
                WHERE id = :id AND status IN ('UPCOMING', 'UNPAID', 'OVERDUE')
                """)
                .param("reason", reason).param("now", Timestamp.from(Instant.now(clock))).param("id", invoiceId)
                .update() > 0;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isPaid(long invoiceId) {
        return invoices.find(invoiceId, false).map(i -> i.status().equals("PAID")).orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<InvoiceLine> invoicesOfApplication(long applicationId) {
        return invoices.ofApplication(applicationId).stream().map(JdbcBilling::line).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, InvoiceLine> depositsOf(Collection<Long> applicationIds) {
        Map<Long, InvoiceLine> result = new HashMap<>();
        if (applicationIds == null || applicationIds.isEmpty()) {
            return result;
        }
        jdbc.sql("SELECT " + InvoiceStore.COLUMNS + """
                 FROM bil_invoice WHERE application_id IN (:apps) AND type = 'DEPOSIT' AND status <> 'VOID'
                """).param("apps", List.copyOf(applicationIds)).query(InvoiceStore::map).list()
                .forEach(i -> result.put(i.applicationId(), line(i)));
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, InvoiceLine> invoices(Collection<Long> invoiceIds) {
        Map<Long, InvoiceLine> result = new HashMap<>();
        if (invoiceIds == null || invoiceIds.isEmpty()) {
            return result;
        }
        jdbc.sql("SELECT " + InvoiceStore.COLUMNS + " FROM bil_invoice WHERE id IN (:ids)")
                .param("ids", List.copyOf(invoiceIds)).query(InvoiceStore::map).list()
                .forEach(i -> result.put(i.id(), line(i)));
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public DueSummary dueSummary(long studentId, long termId) {
        List<InvoiceStore.Invoice> all = jdbc.sql("SELECT " + InvoiceStore.COLUMNS + """
                 FROM bil_invoice WHERE student_id = :student AND term_id = :term AND status <> 'VOID'
                ORDER BY due_at, id
                """)
                .param("student", studentId).param("term", termId)
                .query(InvoiceStore::map).list();
        List<InvoiceStore.Invoice> due = all.stream()
                .filter(i -> i.status().equals("UNPAID") || i.status().equals("OVERDUE")).toList();
        return new DueSummary(due.size(), all.size(), due.stream().findFirst().map(JdbcBilling::line));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, InvoiceLine> nextDue(Collection<Long> studentIds, long termId) {
        if (studentIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, InvoiceLine> result = new HashMap<>();
        jdbc.sql("SELECT DISTINCT ON (student_id) " + InvoiceStore.COLUMNS + """
                 FROM bil_invoice WHERE student_id = ANY(:students) AND term_id = :term AND status IN ('UNPAID', 'OVERDUE')
                ORDER BY student_id, due_at, id
                """)
                .param("students", studentIds.toArray(Long[]::new)).param("term", termId)
                .query(InvoiceStore::map).list().forEach(i -> result.put(i.studentId(), line(i)));
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> withUnpaid(long termId) {
        return Set.copyOf(jdbc.sql("""
                SELECT DISTINCT student_id FROM bil_invoice WHERE term_id = :term AND status IN ('UNPAID', 'OVERDUE')
                """).param("term", termId).query(Long.class).list());
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasOverdueInvoice(long studentId) {
        return jdbc.sql("SELECT count(*) FROM bil_invoice i WHERE i.student_id = :student AND " + InvoiceStore.DEBT)
                .param("student", studentId).query(Long.class).single() > 0;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> withOverdueInvoice(Collection<Long> studentIds) {
        if (studentIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(jdbc.sql("SELECT DISTINCT i.student_id FROM bil_invoice i WHERE i.student_id = ANY(:students) AND "
                        + InvoiceStore.DEBT)
                .param("students", studentIds.toArray(Long[]::new)).query(Long.class).list());
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasClaimWaiting(long studentId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM bil_payment_claim WHERE student_id = :s AND status = 'CLAIMED')")
                .param("s", studentId).query(Boolean.class).single();
    }

    @Override
    @Transactional(readOnly = true)
    public long studentsWithOverdueInvoice() {
        return jdbc.sql("SELECT count(DISTINCT i.student_id) FROM bil_invoice i WHERE " + InvoiceStore.DEBT)
                .query(Long.class).single();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RefundRequested> requestRefund(long invoiceId, String sourceType, long sourceId, String reason,
            String ruleTriggerCode) {
        InvoiceStore.Invoice invoice = invoices.find(invoiceId, true).orElse(null);
        Optional<FeePolicy.RefundRule> rule = fees.refundRule(ruleTriggerCode);
        if (invoice == null || !invoice.status().equals("PAID") || rule.isEmpty() || refunded(invoice.id())) {
            return Optional.empty();
        }
        long amount = BigDecimal.valueOf(invoice.amount()).multiply(rule.get().refundPercent())
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValueExact();
        return refund(invoice, sourceType, sourceId, reason, rule.get(), invoice.amount(), amount);
    }

    /** One refund per Invoice (a rejected one does not count); the unique index is the safety net. */
    private boolean refunded(long invoiceId) {
        return jdbc.sql("SELECT count(*) FROM bil_refund WHERE invoice_id = :id AND status <> 'REJECTED'")
                .param("id", invoiceId).query(Long.class).single() > 0;
    }

    /** A rule that gives nothing records nothing. */
    private Optional<RefundRequested> refund(InvoiceStore.Invoice invoice, String sourceType, long sourceId,
            String reason, FeePolicy.RefundRule rule, long base, long amount) {
        if (amount <= 0) {
            return Optional.empty();
        }
        boolean automatic = rule.approverRole().equals("SYSTEM");
        long id = insertRefund(new RefundDraft(invoice.termId(), invoice.studentId(), invoice.buildingId(), invoice.id(),
                sourceType, sourceId, reason, rule.id(), base, amount, automatic));
        audit.record("REFUND_REQUESTED", AuditLog.Tone.INFO, "Invoice", invoice.id(), invoice.code(),
                Map.of("amount", amount, "rule", rule.description(), "status", automatic ? "Approved" : "Pending"));
        return Optional.of(new RefundRequested(id, amount));
    }

    @Override
    @Transactional(readOnly = true)
    public List<DueBalance> balancesPastDue() {
        return jdbc.sql("""
                SELECT b.id, b.code, b.allocation_id, b.application_id, b.student_id, b.term_id, b.due_at,
                       (SELECT d.id FROM bil_invoice d WHERE d.application_id = b.application_id AND d.type = 'DEPOSIT'
                          AND d.status = 'PAID' ORDER BY d.id LIMIT 1) AS deposit_id
                FROM bil_invoice b
                WHERE b.type = 'BALANCE' AND b.status IN ('UNPAID', 'OVERDUE') AND b.due_at < :now
                  AND b.allocation_id IS NOT NULL
                ORDER BY b.due_at, b.id
                """).param("now", Timestamp.from(Instant.now(clock)))
                .query((rs, i) -> new DueBalance(rs.getLong("id"), rs.getString("code"), rs.getLong("allocation_id"),
                        rs.getObject("application_id", Long.class), rs.getLong("student_id"), rs.getLong("term_id"),
                        InvoiceStore.instant(rs, "due_at"), rs.getObject("deposit_id", Long.class)))
                .list();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean extendBalanceDeadline(long allocationId, Instant dueAt) {
        Instant now = Instant.now(clock);
        return jdbc.sql("""
                UPDATE bil_invoice SET due_at = :due, reminders_sent = 0, updated_at = :now, version = version + 1,
                       status = CASE WHEN status = 'OVERDUE' THEN 'UNPAID' ELSE status END
                WHERE allocation_id = :allocation AND type = 'BALANCE'
                  AND status IN ('UNPAID', 'OVERDUE', 'AWAITING_CONFIRMATION') AND due_at < :due
                """).param("due", Timestamp.from(dueAt)).param("now", Timestamp.from(now))
                .param("allocation", allocationId).update() > 0;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RefundRequested> refundUnusedRoomFee(UnusedFeeRefund r) {
        Optional<FeePolicy.RefundRule> rule = fees.refundRule(r.ruleTriggerCode());
        List<InvoiceStore.Invoice> paid = jdbc.sql("SELECT " + InvoiceStore.COLUMNS + """
                 FROM bil_invoice
                WHERE status = 'PAID' AND ((type IN ('BALANCE', 'TERM_FEE') AND allocation_id = :allocation)
                   OR (type = 'DEPOSIT' AND application_id = :application))
                ORDER BY id FOR UPDATE
                """).param("allocation", r.allocationId())
                .param("application", r.applicationId() == null ? -1L : r.applicationId())
                .query(InvoiceStore::map).list();
        // The room fee of the Term: its Balance (with the Deposit), or a continuing resident's next-Term fee.
        Optional<InvoiceStore.Invoice> balance = paid.stream()
                .filter(i -> i.type().equals("BALANCE") || i.type().equals("TERM_FEE")).findFirst();
        if (rule.isEmpty() || balance.isEmpty() || refunded(balance.get().id())) {
            return Optional.empty();
        }
        long roomFee = paid.stream().mapToLong(i -> i.amount() - i.utilityDeposit()).sum();
        long stayDays = Math.max(1, ChronoUnit.DAYS.between(r.stayStart(), r.stayEnd()) + 1);
        long unusedDays = Math.max(0, Math.min(stayDays, ChronoUnit.DAYS.between(r.from(), r.stayEnd())));
        long base = BigDecimal.valueOf(roomFee).multiply(BigDecimal.valueOf(unusedDays))
                .divide(BigDecimal.valueOf(stayDays), 0, RoundingMode.HALF_UP).longValueExact();
        long amount = BigDecimal.valueOf(base).multiply(rule.get().refundPercent())
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValueExact();
        return refund(balance.get(), r.sourceType(), r.sourceId(), r.reason(), rule.get(), base, amount);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public IssuedInvoice issueCharge(ChargeRequest r) {
        TermSummary term = term(r.termId());
        IssuedInvoice issued = insert(new Draft(term, r.studentId(), null, r.allocationId(), r.buildingId(), r.type(),
                r.title() + " · " + term.name(), r.amount(),
                r.lines().stream().map(l -> Map.<String, Object>of("label", l.label(), "amount", l.amount())).toList(),
                r.dueAt(), r.reference(), 0));
        events.publishEvent(new InvoiceIssued(issued.id(), issued.code(), r.studentId(), r.title() + " · " + term.name(),
                issued.amount(), issued.dueAt()));
        return issued;
    }

    /** A monthly Utility Invoice with its meter breakdown (Meter readings › Close period); then the debt rules. */
    @Transactional(propagation = Propagation.MANDATORY)
    IssuedInvoice issueUtility(long termId, long studentId, long allocationId, long buildingId, String periodLabel,
            long amount, List<Map<String, Object>> lines, Map<String, Object> breakdown, Instant dueAt, String reference) {
        TermSummary term = term(termId);
        String title = "Utility · " + periodLabel;
        IssuedInvoice issued = insert(new Draft(term, studentId, null, allocationId, buildingId, "UTILITY", title, amount,
                lines, dueAt, reference, 0));
        jdbc.sql("UPDATE bil_invoice SET breakdown = CAST(:breakdown AS jsonb) WHERE id = :id")
                .param("breakdown", json.writeValueAsString(breakdown)).param("id", issued.id()).update();
        events.publishEvent(new InvoiceIssued(issued.id(), issued.code(), studentId, title, amount, dueAt));
        debts.afterIssued(studentId, issued.id());
        return issued;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RefundRequested> refundInFull(long invoiceId, String sourceType, long sourceId, String reason) {
        InvoiceStore.Invoice invoice = invoices.find(invoiceId, true).orElse(null);
        if (invoice == null || !invoice.status().equals("PAID") || invoice.amount() <= 0 || refunded(invoice.id())) {
            return Optional.empty();
        }
        long id = insertRefund(new RefundDraft(invoice.termId(), invoice.studentId(), invoice.buildingId(), invoice.id(),
                sourceType, sourceId, reason, null, invoice.amount(), invoice.amount(), false));
        audit.record("REFUND_REQUESTED", AuditLog.Tone.INFO, "Invoice", invoice.id(), invoice.code(),
                Map.of("amount", invoice.amount(), "source", sourceType, "status", "Pending"));
        return Optional.of(new RefundRequested(id, invoice.amount()));
    }

    /** Money that pays no Invoice (an excess, a short or double transfer) goes back; no refund rule takes part of it. */
    RefundRequested refundTransfer(long invoiceId, long sourceId, long amount, String reason) {
        InvoiceStore.Invoice invoice = invoices.find(invoiceId, true).orElseThrow();
        long id = insertRefund(new RefundDraft(invoice.termId(), invoice.studentId(), invoice.buildingId(), null,
                "OTHER", sourceId, reason, null, amount, amount, false));
        audit.record("REFUND_REQUESTED", AuditLog.Tone.INFO, "Invoice", invoice.id(), invoice.code(),
                Map.of("amount", amount, "source", "OTHER", "status", "Pending"));
        return new RefundRequested(id, amount);
    }

    private record RefundDraft(long termId, long studentId, Long buildingId, Long invoiceId, String sourceType,
            long sourceId, String reason, Long ruleId, long paid, long amount, boolean automatic) {
    }

    /** Every refund row carries the student snapshot (V17) so lists are searched and scoped without Auth tables. */
    private long insertRefund(RefundDraft d) {
        UserDirectory.StudentProfile student = users.studentProfile(d.studentId())
                .orElseThrow(() -> new IllegalStateException("Refund for a user who is not a student: " + d.studentId()));
        return jdbc.sql("""
                INSERT INTO bil_refund (term_id, student_id, building_id, invoice_id, source_type, source_id, reason, rule_id,
                                        paid_amount, amount, status, decided_at, student_name, student_code, gender)
                VALUES (:term, :student, :building, :invoice, :sourceType, :sourceId, :reason, :rule, :paid, :amount,
                        :status, :decidedAt, :name, :code, :gender)
                RETURNING id
                """)
                .param("term", d.termId()).param("student", d.studentId()).param("building", d.buildingId())
                .param("invoice", d.invoiceId()).param("sourceType", d.sourceType()).param("sourceId", d.sourceId())
                .param("reason", d.reason()).param("rule", d.ruleId()).param("paid", d.paid()).param("amount", d.amount())
                .param("status", d.automatic() ? "APPROVED" : "PENDING")
                .param("decidedAt", d.automatic() ? Timestamp.from(Instant.now(clock)) : null)
                .param("name", student.name()).param("code", student.studentCode()).param("gender", student.gender())
                .query(Long.class).single();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, CheckInDue> checkInDues(Collection<Long> allocationIds) {
        return settlements.dues(allocationIds);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MeterValue> lastReading(long roomId) {
        return settlements.lastMeter(roomId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MeterValue> readingBeforeCheckOut(long roomId, long allocationId) {
        return settlements.meterBeforeCheckOut(roomId, allocationId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MeterValue> checkOutShareStart(long roomId, long allocationId) {
        return settlements.checkOutShareStart(roomId, allocationId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, MeterValue> lastReadings(Collection<Long> roomIds) {
        return settlements.lastMeters(roomIds);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordMeterCutOn(long roomId, String room, LocalDate day, BigDecimal electricity, BigDecimal water,
            String reason, Long allocationId, long recordedBy) {
        settlements.checkReading(roomId, room, electricity, water, "", false);
        jdbc.sql("""
                INSERT INTO bil_meter_cut (room_id, cut_date, electricity, water, reason, allocation_id, recorded_by)
                VALUES (:room, :day, :electricity, :water, :reason, :allocation, :by)
                """)
                .param("room", roomId).param("day", day).param("electricity", electricity).param("water", water)
                .param("reason", reason).param("allocation", allocationId).param("by", recordedBy).update();
        audit.record("METER_CUT", AuditLog.Tone.INFO, "Room", roomId, "Room " + room,
                Map.of("reason", reason, "electricity", electricity, "water", water));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> readingProblem(long roomId, BigDecimal electricity, BigDecimal water) {
        return settlements.readingProblem(roomId, electricity, water);
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = ApiException.class) // callers estimate again without the reading
    public Settlement estimateCheckOut(SettlementRequest request) {
        Settlement s = settlements.compute(request).settlement();
        return request.mover() ? moverSettlement(request) : s;
    }

    /**
     * A mover's check-out (spec 2026-12-06 R4): damage only; the close bills both Rooms' Utility by time and the
     * Utility Deposit carries over to the new Room.
     */
    private static Settlement moverSettlement(SettlementRequest r) {
        return new Settlement(0, null, 0, 0, r.damageCharge(), -r.damageCharge(), null, null, null);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public SettledCheckOut settleCheckOut(SettlementRequest r, long recordedBy) {
        if (r.electricity() == null || r.water() == null) {
            throw new IllegalArgumentException("A check-out settlement needs the final meter reading");
        }
        CheckOutSettlements.Computed computed = settlements.compute(r);
        Instant now = Instant.now(clock);
        jdbc.sql("""
                INSERT INTO bil_meter_cut (room_id, cut_date, electricity, water, reason, allocation_id, recorded_by)
                VALUES (:room, :day, :electricity, :water, 'CHECK_OUT', :allocation, :by)
                """)
                .param("room", r.roomId()).param("day", LocalDate.ofInstant(now, TimeConfig.CAMPUS_ZONE))
                .param("electricity", r.electricity()).param("water", r.water()).param("allocation", r.allocationId())
                .param("by", recordedBy).update();
        if (r.mover()) {
            Settlement s = moverSettlement(r);
            Optional<IssuedInvoice> invoice = r.damageCharge() <= 0 ? Optional.empty()
                    : Optional.of(issueCharge(new ChargeRequest(r.termId(), r.studentId(), r.allocationId(),
                            r.buildingId(), "DAMAGE", "Check-out damage", r.damageCharge(),
                            List.of(new ChargeLine("Damage charge", r.damageCharge())),
                            now.plus(Duration.ofDays(utility.prices().paymentDueDays())),
                            "Check-out · Room " + r.room())));
            return new SettledCheckOut(s, Optional.empty(), invoice);
        }
        return settle(computed, r.termId(), r.studentId(), r.allocationId(), r.buildingId(), r.room(), "Check-out", now);
    }

    @Override
    public Correction correctCheckOut(SettlementRequest r, long recordedBy) {
        record Cut(long id, Instant at, BigDecimal electricity, BigDecimal water) {
        }
        Cut cut = jdbc.sql("""
                SELECT id, created_at, electricity, water FROM bil_meter_cut
                WHERE allocation_id = :a AND reason = 'CHECK_OUT' ORDER BY id DESC LIMIT 1 FOR UPDATE
                """).param("a", r.allocationId())
                .query((rs, i) -> new Cut(rs.getLong("id"), rs.getTimestamp("created_at").toInstant(),
                        rs.getBigDecimal("electricity"), rs.getBigDecimal("water")))
                .optional().orElse(null);
        long before = 0;
        long after = 0;
        if (cut != null) {
            BigDecimal electricity = r.electricity() == null ? cut.electricity() : r.electricity();
            BigDecimal water = r.water() == null ? cut.water() : r.water();
            // A mover's Utility is billed by the close from the corrected cut: only the damage is corrected here.
            if (!r.mover()) {
                before = settlements.shareAt(r.roomId(), r.studentId(), cut.id(), cut.at(), cut.electricity(), cut.water());
                after = settlements.shareAt(r.roomId(), r.studentId(), cut.id(), cut.at(), electricity, water);
            }
            jdbc.sql("UPDATE bil_meter_cut SET electricity = :e, water = :w WHERE id = :id").param("e", electricity)
                    .param("w", water).param("id", cut.id()).update();
        } else if (r.electricity() != null || r.water() != null) {
            // A check-out recorded without a reading (an older desk check-out): only the furniture can be corrected.
            throw ApiException.conflict("NO_CHECK_OUT_READING",
                    "This check-out has no meter reading to correct. Record the furniture only.");
        }
        long difference = after - before + r.damageCharge();
        Instant now = Instant.now(clock);
        record Pending(long id, long amount, long paid) {
        }
        Optional<Pending> pending = jdbc.sql("""
                SELECT id, amount, paid_amount FROM bil_refund
                WHERE source_type = 'CHECK_OUT' AND source_id = :a AND status = 'PENDING' FOR UPDATE
                """).param("a", r.allocationId())
                .query((rs, i) -> new Pending(rs.getLong("id"), rs.getLong("amount"), rs.getLong("paid_amount")))
                .optional();
        long rest = difference;
        if (pending.isPresent()) {
            Pending p = pending.get();
            // More owed comes off the refund; less owed goes back on it, up to what was held.
            long amount = Math.max(0, Math.min(p.paid(), p.amount() - difference));
            rest = difference - (p.amount() - amount);
            jdbc.sql("UPDATE bil_refund SET amount = :amount, version = version + 1 WHERE id = :id")
                    .param("amount", amount).param("id", p.id()).update();
        }
        String room = "Room " + r.room();
        if (rest > 0) {
            List<ChargeLine> lines = new ArrayList<>();
            if (after != before) {
                lines.add(new ChargeLine("Utility share after Staff's reading", after - before));
            }
            if (r.damageCharge() != 0) {
                lines.add(new ChargeLine("Damage after Staff's record", r.damageCharge()));
            }
            if (rest != difference) {
                lines.add(new ChargeLine("Taken from the pending refund", rest - difference));
            }
            issueCharge(new ChargeRequest(r.termId(), r.studentId(), r.allocationId(), r.buildingId(), "DAMAGE",
                    "Check-out correction", rest, lines,
                    now.plus(Duration.ofDays(utility.prices().paymentDueDays())), "Check-out correction · " + room));
        } else if (rest < 0 && r.mover()) {
            // A mover has no deposit refund to put it back on: less damage first comes off the unpaid damage Invoices
            // (voided, the rest issued again), and only what was paid is refunded.
            long credit = -rest;
            List<long[]> unpaid = jdbc.sql("""
                    SELECT id, amount FROM bil_invoice
                    WHERE allocation_id = :a AND type = 'DAMAGE' AND (title LIKE 'Check-out damage%' OR title LIKE 'Check-out correction%')
                      AND status IN ('UNPAID', 'OVERDUE') ORDER BY id DESC
                    """).param("a", r.allocationId()).query((rs, i) -> new long[] {rs.getLong(1), rs.getLong(2)})
                    .list();
            for (long[] inv : unpaid) {
                if (credit <= 0 || !voidUnpaid(inv[0], "Check-out corrected by Staff")) {
                    continue;
                }
                long kept = inv[1] - Math.min(inv[1], credit);
                credit -= inv[1] - kept;
                if (kept > 0) {
                    issueCharge(new ChargeRequest(r.termId(), r.studentId(), r.allocationId(), r.buildingId(), "DAMAGE",
                            "Check-out correction", kept, List.of(new ChargeLine("Damage after Staff's record", kept)),
                            now.plus(Duration.ofDays(utility.prices().paymentDueDays())),
                            "Check-out correction · " + room));
                }
            }
            if (credit > 0) {
                insertRefund(new RefundDraft(r.termId(), r.studentId(), r.buildingId(), null, "OTHER", r.allocationId(),
                        "Check-out correction · " + room, null, credit, credit, false));
            }
        } else if (rest < 0) {
            insertRefund(new RefundDraft(r.termId(), r.studentId(), r.buildingId(), null, "OTHER", r.allocationId(),
                    "Check-out correction · " + room, null, -rest, -rest, false));
        }
        audit.record("CHECK_OUT_CORRECTED", AuditLog.Tone.INFO, "Allocation", r.allocationId(), room,
                Map.of("shareBefore", before, "shareAfter", after, "damage", r.damageCharge(), "difference",
                        difference));
        return new Correction(before, after, difference);
    }

    /**
     * Settles a stay that ended without a check-out once the month covering its end is closed (spec 2026-12-06 R2,
     * called by {@link MeterService#close}): the shares the closes kept and the unpaid Invoices are taken from the
     * Utility Deposit, as a check-out does. Once per stay.
     */
    void settleNoCheckOut(RoomStays.Stay stay, List<Long> stayAllocations, long buildingId, String room) {
        List<Long> ids = stayAllocations.isEmpty() ? List.of(stay.allocationId()) : stayAllocations;
        if (jdbc.sql("INSERT INTO bil_no_check_out_settlement (allocation_id) VALUES (:a) ON CONFLICT DO NOTHING")
                .param("a", stay.allocationId()).update() == 0) {
            return;
        }
        Instant now = Instant.now(clock);
        long share = jdbc.sql("""
                SELECT coalesce(sum(amount), 0) FROM bil_deferred_utility
                WHERE allocation_id IN (:ids) AND settled_at IS NULL
                """).param("ids", ids).query(Long.class).single();
        jdbc.sql("UPDATE bil_deferred_utility SET settled_at = :now WHERE allocation_id IN (:ids) AND settled_at IS NULL")
                .param("now", Timestamp.from(now)).param("ids", ids).update();
        String until = "until " + DateTimeFormatter.ofPattern("dd/MM/yyyy")
                .format(LocalDate.ofInstant(stay.to(), TimeConfig.CAMPUS_ZONE));
        settle(settlements.withoutReading(stay.termId(), stay.studentId(), ids, share, until), stay.termId(),
                stay.studentId(), stay.allocationId(), buildingId, room, "No check-out", now);
    }

    private SettledCheckOut settle(CheckOutSettlements.Computed computed, long termId, long studentId,
            long allocationId, long buildingId, String room, String source, Instant now) {
        Settlement s = computed.settlement();
        settleFromDeposit(computed.unpaidIds(), now);
        Optional<Long> refundId = Optional.empty();
        Optional<IssuedInvoice> invoice = Optional.empty();
        if (s.refund() > 0) {
            refundId = Optional.of(insertRefund(new RefundDraft(termId, studentId, buildingId, null,
                    "CHECK_OUT", allocationId, "Utility Deposit settlement · Room " + room,
                    fees.refundRule("UTILITY_DEPOSIT").map(FeePolicy.RefundRule::id).orElse(null), s.held(), s.refund(),
                    false)));
            audit.record("REFUND_REQUESTED", AuditLog.Tone.INFO, "Allocation", allocationId, "Room " + room,
                    Map.of("amount", s.refund(), "source", source, "status", "Pending"));
        } else if (s.refund() < 0) {
            List<Map<String, Object>> lines = new ArrayList<>();
            if (s.share() > 0) {
                lines.add(Map.of("label", "Final utility share " + s.periodLabel(), "amount", s.share()));
            }
            if (s.unpaid() > 0) {
                lines.add(Map.of("label", "Unpaid Invoices", "amount", s.unpaid()));
            }
            if (s.damage() > 0) {
                lines.add(Map.of("label", "Damage charge", "amount", s.damage()));
            }
            if (s.held() > 0) {
                lines.add(Map.of("label", "Utility Deposit held", "amount", -s.held()));
            }
            invoice = Optional.of(issueCharge(new ChargeRequest(termId, studentId, allocationId, buildingId,
                    "DAMAGE", "Check-out balance", -s.refund(),
                    lines.stream().map(l -> new ChargeLine((String) l.get("label"), ((Number) l.get("amount")).longValue()))
                            .toList(),
                    now.plus(Duration.ofDays(utility.prices().paymentDueDays())), source + " · Room " + room)));
        }
        return new SettledCheckOut(s, refundId, invoice);
    }

    private void settleFromDeposit(Collection<Long> invoiceIds, Instant now) {
        if (!invoiceIds.isEmpty()) {
            jdbc.sql("""
                    UPDATE bil_invoice SET status = 'VOID', voided_reason = 'Settled from the Utility Deposit at check-out',
                           updated_at = :now, version = version + 1
                    WHERE id IN (:ids) AND status IN ('UNPAID', 'OVERDUE')
                    """).param("now", Timestamp.from(now)).param("ids", List.copyOf(invoiceIds)).update();
        }
    }

    /**
     * The claim that held a check-out refund was rejected (same transaction): the debt is taken from the refund; what
     * the refund does not cover becomes the check-out balance.
     */
    @EventListener
    void on(PaymentClaimRejected e) {
        if (!CheckOutSettlements.SETTLED_TYPES.contains(e.type())) {
            return;
        }
        record Held(long id, long termId, Long buildingId, long allocationId, long amount) {
        }
        Optional<Held> held = jdbc.sql("""
                SELECT id, term_id, building_id, source_id, amount FROM bil_refund
                WHERE student_id = :s AND source_type = 'CHECK_OUT' AND status IN ('PENDING', 'APPROVED')
                ORDER BY id DESC LIMIT 1 FOR UPDATE
                """).param("s", e.studentId())
                .query((rs, i) -> new Held(rs.getLong("id"), rs.getLong("term_id"),
                        rs.getObject("building_id", Long.class), rs.getLong("source_id"), rs.getLong("amount")))
                .optional();
        if (held.isEmpty()) {
            return;
        }
        Held r = held.get();
        Instant now = Instant.now(clock);
        long left = r.amount() - e.amount();
        settleFromDeposit(List.of(e.invoiceId()), now);
        if (left > 0) {
            jdbc.sql("UPDATE bil_refund SET amount = :left, version = version + 1 WHERE id = :id").param("left", left)
                    .param("id", r.id()).update();
        } else {
            jdbc.sql("""
                    UPDATE bil_refund SET status = 'REJECTED', note = :note, decided_at = :now, version = version + 1
                    WHERE id = :id
                    """).param("note", "Used for the unpaid Invoice " + e.invoiceCode()).param("now", Timestamp.from(now))
                    .param("id", r.id()).update();
        }
        if (left < 0) {
            issueCharge(new ChargeRequest(r.termId(), e.studentId(), r.allocationId(), r.buildingId(), "DAMAGE",
                    "Check-out balance", -left, List.of(new ChargeLine("Unpaid Invoices", e.amount()),
                            new ChargeLine("Utility Deposit held", -r.amount())),
                    now.plus(Duration.ofDays(utility.prices().paymentDueDays())), "Check-out"));
        }
        audit.record("CHECK_OUT_REFUND_REDUCED", AuditLog.Tone.WARNING, "Refund", r.id(), e.invoiceCode(),
                Map.of("from", r.amount(), "to", Math.max(0, left)));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> checkOutRefundStatus(long allocationId) {
        return settlements.refundStatus(allocationId);
    }

    static InvoiceLine line(InvoiceStore.Invoice i) {
        return new InvoiceLine(i.id(), i.code(), InvoiceLabels.type(i.type()), i.title(), i.amount(),
                InvoiceLabels.status(i.status()), i.dueAt(), i.paidAt(), InvoiceLabels.method(i.paymentMethod()));
    }

    static String vnd(long amount) {
        return NumberFormat.getIntegerInstance(Locale.US).format(amount) + " VND";
    }
}
