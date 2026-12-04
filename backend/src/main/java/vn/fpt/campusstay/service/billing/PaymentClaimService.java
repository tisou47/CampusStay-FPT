package vn.fpt.campusstay.service.billing;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.audit.Actor;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.common.file.FileLinks;
import vn.fpt.campusstay.common.file.FileStore;
import vn.fpt.campusstay.common.i18n.Messages;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.dto.PageQuery;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.event.PaymentClaimRejected;
import vn.fpt.campusstay.event.PaymentClaimsWaiting;
import vn.fpt.campusstay.event.PaymentConfirmed;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.repository.billing.InvoiceStore;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.setting.TermCatalog;

/**
 * Payment claims (ADR-22, spec §6.7, D-12). The student transfers the money and presses "I have transferred": the
 * Invoice waits for confirmation and its deadline stops. Managers confirm claims one by one or in bulk (each Invoice
 * is paid, audited and announced on its own) or reject them with a reason: the deadline then continues with the time
 * that was left, at least {@code payment.rejected_claim_min_hours}; after {@code payment.rejections_to_cancel}
 * rejections a Deposit or a Balance is cancelled together with what depends on it. Utility and charge Invoices are
 * debts: they are never cancelled, and a claim made after their due date leaves the date as it was.
 * <p>
 * One Invoice at a time is confirmed with the transfer receipt (R-23); in bulk a receipt is optional (user decision
 * 04/12/2026, for the demo): one attached before ({@link #attachReceipt}) is kept with the payment.
 */
@Service
public class PaymentClaimService {

    /**
     * The claim state of one Invoice, for the student's payment page.
     *
     * @param rejectionsLeft     rejected claims left before the Invoice is cancelled, null for a debt (BE-APP-BIL-19)
     * @param rejectionsToCancel rejected claims that cancel the Invoice; null for a debt or charge, never cancelled
     */
    public record ClaimView(String status, Instant claimedAt, String reference, int rejected, Integer rejectionsLeft,
            Rejection lastRejection, Integer rejectionsToCancel) {
    }

    /** @param dueAt the deadline after the latest rejection */
    public record Rejection(String reason, Instant at, Instant dueAt) {
    }

    /** @param since {@code today}, {@code 24h}, {@code 7d} or blank (every claim waiting) */
    public record Filter(Long termId, String block, String type, String since, String q) {
    }

    /**
     * @param timeLeftSeconds what was left of the deadline when the student claimed (0 for a debt already due)
     * @param receipt         the transfer receipt attached by a Manager, null until then
     */
    public record ClaimItem(String invoiceId, String studentName, String studentCode, String type, String typeLabel,
            String title, long amount, Instant claimedAt, Instant dueAt, long timeLeftSeconds, String reference,
            int rejected, String transferContent, Receipt receipt) {
    }

    public record Receipt(String name, long size, String url) {
    }

    public record ClaimSummary(long count, long amount) {
    }

    public record ClaimPage(List<ClaimItem> items, long total, ClaimSummary summary, List<String> types) {
    }

    public record Skipped(String invoiceId, String reason) {
    }

    public record Confirmed(int confirmed, long amount, List<Skipped> skipped) {
    }

    public record Rejected(int rejected, int cancelled, List<Skipped> skipped) {
    }

    /** Invoice types whose deadline decides a place: cancelled after too many rejected claims. */
    static final Set<String> PLACE_TYPES = Set.of("DEPOSIT", "BALANCE", "TERM_FEE");
    private static final int MAX_BULK = 200;

    private record Claim(long id, long invoiceId, Instant claimedAt, String reference, long timeLeftSeconds,
            Long receiptFileId) {
    }

    private final JdbcClient jdbc;
    private final InvoiceStore invoices;
    private final InvoiceScope scope;
    private final CurrentUser currentUser;
    private final TermCatalog terms;
    private final Parameters parameters;
    private final FileStore files;
    private final FileLinks links;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;
    private final JdbcBilling billing;
    private final Clock clock;

    private final Messages messages;

    public PaymentClaimService(JdbcClient jdbc, InvoiceStore invoices, InvoiceScope scope, CurrentUser currentUser,
            TermCatalog terms, Parameters parameters, FileStore files, FileLinks links, ApplicationEventPublisher events,
            AuditLog audit, Messages messages, JdbcBilling billing, Clock clock) {
        this.billing = billing;
        this.messages = messages;
        this.jdbc = jdbc;
        this.invoices = invoices;
        this.scope = scope;
        this.currentUser = currentUser;
        this.terms = terms;
        this.parameters = parameters;
        this.files = files;
        this.links = links;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- the student

    /** The bank simulator's name in the Audit Log. */
    static final Actor BANK_SIMULATOR = Actor.anonymous("Bank simulator");

    /**
     * "I have transferred": the Invoice waits for a Manager and its deadline stops. With the bank simulator on
     * ({@code payment.bank_simulator}, demo) it is paid at once, as the bank's notification would (SePay).
     */
    @Transactional
    public ClaimView claim(String invoiceCode, String reference) {
        AuthenticatedUser me = currentUser.require(Role.STUDENT);
        InvoiceStore.Invoice found = invoices.find(invoiceCode).filter(i -> i.studentId() == me.userId())
                .orElseThrow(() -> ApiException.notFound("This Invoice does not exist."));
        InvoiceStore.Invoice inv = invoices.find(found.id(), true).orElseThrow();
        String ref = reference == null || reference.isBlank() ? null : reference.trim();
        if (ref != null && ref.length() > 60) {
            throw FieldErrors.single("reference", "Keep the reference under 60 characters.");
        }
        Instant now = Instant.now(clock);
        switch (inv.status()) {
            case "AWAITING_CONFIRMATION" -> throw ApiException.conflict("CLAIM_WAITING",
                    "You already said you transferred this Invoice. A Manager is checking it.");
            case "PAID", "REFUNDED" -> throw ApiException.conflict("ALREADY_PAID", "This Invoice is already paid.");
            case "UNPAID", "OVERDUE" -> {
            }
            default -> throw ApiException.conflict("INVOICE_NOT_PAYABLE", "This Invoice cannot be paid: it is "
                    + InvoiceLabels.status(inv.status()).toLowerCase(Locale.ROOT) + ".");
        }
        if (PLACE_TYPES.contains(inv.type()) && !now.isBefore(inv.dueAt())) {
            throw ApiException.conflict("DEADLINE_PASSED", "The deadline of this Invoice has passed.");
        }
        // Utility debt is never carried into the next Term (spec §6.7 step 6). One already claimed as transferred does
        // not block: a Manager slow to decide must not cost the next-Term Bed at M7 (user decision 04/12/2026); a
        // rejected claim makes it Overdue again and the Utility debt rules act on it.
        if (inv.type().equals("TERM_FEE") && jdbc.sql("SELECT count(*) FROM bil_invoice i WHERE i.student_id = :s "
                + "AND i.type = 'UTILITY' AND i.status = 'OVERDUE'").param("s", inv.studentId()).query(Long.class)
                .single() > 0) {
            throw ApiException.conflict("UTILITY_OVERDUE",
                    "Pay your overdue Utility Invoice first, then the next-Term fee.");
        }
        // The others are cancelled after too many rejections; a debt stays, so only a Manager records it then (R3).
        if (!PLACE_TYPES.contains(inv.type()) && rejections(inv.id())
                >= Math.max(1, parameters.intValue("payment.rejections_to_office"))) {
            throw ApiException.conflict("CLAIMS_EXHAUSTED", "Your transfer was not found too many times. Show the "
                    + "receipt at the dormitory office: a Manager records the payment.");
        }
        long timeLeft = Math.max(0, Duration.between(now, inv.dueAt()).toSeconds());
        long claimId = insertClaim(inv, me.userId(), now, ref, timeLeft);
        audit.record("PAYMENT_CLAIMED", AuditLog.Tone.INFO, "Invoice", inv.id(), inv.code(),
                ref == null ? Map.of("amount", inv.amount()) : Map.of("amount", inv.amount(), "reference", ref));
        if (bankSimulator()) {
            pay(inv, new Claim(claimId, inv.id(), now, ref, timeLeft, null), me.userId(), BANK_SIMULATOR, ref, null);
        }
        return view(inv.id()).orElseThrow();
    }

    /** The claim state of an Invoice, empty when it was never claimed. */
    @Transactional(readOnly = true)
    public Optional<ClaimView> view(long invoiceId) {
        record Row(String status, Instant claimedAt, String reference, String reason, Instant decidedAt) {
        }
        List<Row> rows = jdbc.sql("""
                SELECT status, claimed_at, reference, reason, decided_at FROM bil_payment_claim
                WHERE invoice_id = :id ORDER BY claimed_at DESC, id DESC
                """).param("id", invoiceId)
                .query((rs, i) -> new Row(rs.getString("status"), InvoiceStore.instant(rs, "claimed_at"),
                        rs.getString("reference"), rs.getString("reason"), InvoiceStore.instant(rs, "decided_at")))
                .list();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Row latest = rows.getFirst();
        int rejected = (int) rows.stream().filter(r -> r.status().equals("REJECTED")).count();
        Rejection last = rows.stream().filter(r -> r.status().equals("REJECTED")).findFirst()
                .map(r -> new Rejection(r.reason(), r.decidedAt(), null)).orElse(null);
        record Inv(String type, Instant dueAt) {
        }
        Inv inv = jdbc.sql("SELECT type, due_at FROM bil_invoice WHERE id = :id").param("id", invoiceId)
                .query((rs, i) -> new Inv(rs.getString("type"), InvoiceStore.instant(rs, "due_at"))).single();
        if (last != null) {
            last = new Rejection(last.reason(), last.at(), inv.dueAt());
        }
        Integer toCancel = PLACE_TYPES.contains(inv.type()) ? rejectionsToCancel() : null;
        Integer left = toCancel == null ? null : Math.max(0, toCancel - rejected);
        return Optional.of(new ClaimView(statusLabel(latest.status()), latest.claimedAt(), latest.reference(), rejected,
                left, last, toCancel));
    }

    // ---------------------------------------------------------------- Managers: the queue

    @Transactional(readOnly = true)
    public ClaimPage list(Filter f, PageQuery page) {
        currentUser.require(Permission.CONFIRM_PAYMENTS);
        InvoiceScope.Scope s = scope.resolve(f.block());
        Map<String, Object> params = new HashMap<>(s.params());
        StringBuilder where = new StringBuilder(" WHERE c.status = 'CLAIMED' AND " + s.where("i"));
        if (f.termId() != null) {
            TermSummary term = terms.findPublished(f.termId())
                    .orElseThrow(() -> ApiException.notFound("This Term does not exist."));
            where.append(" AND i.term_id = :term");
            params.put("term", term.id());
        }
        if (f.type() != null && !f.type().isBlank()) {
            String type = InvoiceLabels.typeCode(f.type());
            if (type == null) {
                throw FieldErrors.single("type", "Choose a valid Invoice type.");
            }
            where.append(" AND i.type = :type");
            params.put("type", type);
        }
        if (f.since() != null && !f.since().isBlank()) {
            Instant now = Instant.now(clock);
            Instant from = switch (f.since().trim().toLowerCase(Locale.ROOT)) {
                case "today" -> LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE)).atStartOfDay(TimeConfig.CAMPUS_ZONE)
                        .toInstant();
                case "24h" -> now.minus(Duration.ofHours(24));
                case "7d" -> now.minus(Duration.ofDays(7));
                default -> throw FieldErrors.single("since", "Choose today, 24h or 7d.");
            };
            where.append(" AND c.claimed_at >= :since");
            params.put("since", Timestamp.from(from));
        }
        if (f.q() != null && !f.q().isBlank()) {
            where.append(" AND (i.student_name ILIKE :q OR i.student_code ILIKE :q OR i.code ILIKE :q"
                    + " OR i.transfer_content ILIKE :q OR c.reference ILIKE :q)");
            params.put("q", "%" + f.q().trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        String from = " FROM bil_payment_claim c JOIN bil_invoice i ON i.id = c.invoice_id";
        ClaimSummary summary = jdbc.sql("SELECT count(*) AS n, coalesce(sum(i.amount), 0) AS amount" + from + where)
                .params(params).query((rs, i) -> new ClaimSummary(rs.getLong("n"), rs.getLong("amount"))).single();
        params.put("limit", page.limit());
        params.put("offset", page.offset());
        List<Map.Entry<ClaimItem, Long>> rows = jdbc.sql("""
                SELECT i.code, i.student_name, i.student_code, i.type, i.title, i.amount, i.due_at, i.transfer_content,
                       c.claimed_at, c.time_left_seconds, c.reference, c.receipt_file_id,
                       coalesce(rj.n, 0) AS rejected
                """ + from + """
                 LEFT JOIN (SELECT invoice_id, count(*) AS n FROM bil_payment_claim WHERE status = 'REJECTED'
                            GROUP BY invoice_id) rj ON rj.invoice_id = i.id
                """ + where + " ORDER BY c.claimed_at, c.id LIMIT :limit OFFSET :offset")
                .params(params).query(this::item).list();
        Map<Long, FileStore.StoredFile> receipts = files.infos(rows.stream().map(Map.Entry::getValue)
                .filter(java.util.Objects::nonNull).toList());
        List<ClaimItem> items = rows.stream().map(e -> withReceipt(e.getKey(),
                Optional.ofNullable(e.getValue()).map(receipts::get)
                        .map(file -> new Receipt(file.name(), file.size(), links.link(file.id()))).orElse(null)))
                .toList();
        return new ClaimPage(items, summary.count(), summary,
                List.of("Deposit", "Balance", "Utility", "Room change", "Damage", "Next-Term fee"));
    }

    // ---------------------------------------------------------------- Managers: decisions

    /**
     * The transfer receipt of an open claim, attached before a bulk confirmation (R-23); a new file replaces the one
     * attached before.
     */
    @Transactional
    public Receipt attachReceipt(String invoiceCode, String receiptName, byte[] receipt) {
        AuthenticatedUser user = currentUser.require(Permission.CONFIRM_PAYMENTS);
        InvoiceStore.Invoice inv = lockedInScope(invoiceCode == null ? "" : invoiceCode.trim().toUpperCase(Locale.ROOT))
                .orElseThrow(() -> ApiException.notFound("This Invoice does not exist."));
        Claim claim = openClaim(inv.id()).orElseThrow(() -> ApiException.conflict("NO_CLAIM_WAITING",
                "No payment claim is waiting for this Invoice."));
        if (receipt == null || receipt.length == 0) {
            throw FieldErrors.single("receipt", "Attach the transfer receipt.");
        }
        FileStore.StoredFile file = files.store("bil", Optional.ofNullable(receiptName).orElse("receipt"), receipt,
                FileStore.IMAGES_AND_PDF, user.userId());
        jdbc.sql("UPDATE bil_payment_claim SET receipt_file_id = :file WHERE id = :id")
                .param("file", file.id()).param("id", claim.id()).update();
        audit.record("PAYMENT_RECEIPT_ATTACHED", AuditLog.Tone.INFO, "Invoice", inv.id(), inv.code(),
                Map.of("file", file.name()));
        return new Receipt(file.name(), file.size(), links.link(file.id()));
    }

    /**
     * Confirms the open claims of the Invoices; each is paid, audited and announced on its own, with or without a
     * receipt.
     */
    @Transactional
    public Confirmed confirm(List<String> invoiceCodes) {
        AuthenticatedUser user = currentUser.require(Permission.CONFIRM_PAYMENTS);
        List<String> codes = codes(invoiceCodes);
        int confirmed = 0;
        long amount = 0;
        List<Skipped> skipped = new ArrayList<>();
        for (String code : codes) {
            Optional<InvoiceStore.Invoice> inv = lockedInScope(code);
            Optional<Claim> claim = inv.flatMap(i -> openClaim(i.id()));
            if (inv.isEmpty() || claim.isEmpty()) {
                skipped.add(skip(code, inv.isEmpty() ? "This Invoice does not exist."
                        : "No payment claim is waiting for this Invoice."));
                continue;
            }
            pay(inv.get(), claim.get(), user.userId(), null, claim.get().reference(), claim.get().receiptFileId());
            confirmed++;
            amount += inv.get().amount();
        }
        return new Confirmed(confirmed, amount, skipped);
    }

    /**
     * One Invoice with its transfer receipt (required, R-23; one attached to the claim before counts): its open claim,
     * or a transfer the Manager saw although the student did not claim it (the claim is recorded in the Manager's
     * name, at the time of the confirmation).
     *
     * @param received what arrived when it is not the Invoice's amount: more is paid back, less is not a payment (R16)
     */
    @Transactional
    public void confirmOne(String invoiceCode, Long received, String reference, String receiptName, byte[] receipt) {
        AuthenticatedUser user = currentUser.require(Permission.CONFIRM_PAYMENTS);
        InvoiceStore.Invoice inv = lockedInScope(invoiceCode == null ? "" : invoiceCode.trim())
                .orElseThrow(() -> ApiException.notFound("This Invoice does not exist."));
        String ref = reference == null || reference.isBlank() ? null : reference.trim();
        if (ref != null && ref.length() > 60) {
            throw FieldErrors.single("reference", "Keep the reference under 60 characters.");
        }
        Claim claim = openClaim(inv.id()).orElseGet(() -> {
            if (inv.status().equals("PAID") || inv.status().equals("REFUNDED")) {
                throw ApiException.conflict("ALREADY_PAID", "This Invoice is already paid.");
            }
            if (!inv.status().equals("UNPAID") && !inv.status().equals("OVERDUE")) {
                throw ApiException.conflict("INVOICE_NOT_PAYABLE", "This Invoice cannot be paid: it is "
                        + InvoiceLabels.status(inv.status()).toLowerCase(Locale.ROOT) + ".");
            }
            Instant now = Instant.now(clock);
            long id = insertClaim(inv, user.userId(), now, ref, Math.max(0, Duration.between(now, inv.dueAt()).toSeconds()));
            return new Claim(id, inv.id(), now, ref, 0, null);
        });
        Long receiptId = receipt == null || receipt.length == 0 ? claim.receiptFileId()
                : (Long) files.store("bil", Optional.ofNullable(receiptName).orElse("receipt"), receipt,
                        FileStore.IMAGES_AND_PDF, user.userId()).id();
        if (receiptId == null) { // nothing attached before the claim was decided: the claim is rolled back too
            throw FieldErrors.single("receipt", "Attach the transfer receipt.");
        }
        if (received != null && received < inv.amount()) {
            throw ApiException.conflict("AMOUNT_SHORT", "The transfer is less than the Invoice. Return it, or wait for the rest.");
        }
        long payment = pay(inv, claim, user.userId(), null, ref != null ? ref : claim.reference(), receiptId);
        if (received != null && received > inv.amount()) {
            billing.refundTransfer(inv.id(), payment, received - inv.amount(), "Overpaid · " + inv.code());
        }
    }

    /**
     * A transfer that does not pay its Invoice goes back in full (R16): too little, made twice, or for an Invoice that
     * is cancelled. The Invoice keeps its state; the refund waits for a Manager like every other.
     *
     * @return the refund
     */
    @Transactional
    public String returnTransfer(String invoiceCode, Long received, String reference, String receiptName, byte[] receipt) {
        AuthenticatedUser user = currentUser.require(Permission.CONFIRM_PAYMENTS);
        InvoiceStore.Invoice inv = lockedInScope(invoiceCode == null ? "" : invoiceCode.trim())
                .orElseThrow(() -> ApiException.notFound("This Invoice does not exist."));
        String ref = reference == null ? "" : reference.trim();
        FieldErrors errors = new FieldErrors();
        errors.check(received != null && received > 0, "received", "Enter the amount received.");
        errors.check(!ref.isEmpty() && ref.length() <= 60, "reference", "Enter the bank transfer reference (up to 60 characters).");
        errors.check(receipt != null && receipt.length > 0, "receipt", "Attach the transfer receipt.");
        errors.throwIfAny();
        if (inv.payable() && received >= inv.amount()) {
            throw ApiException.conflict("INVOICE_PAYABLE", "This transfer pays the Invoice: confirm it instead.");
        }
        if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM bil_payment WHERE invoice_id = :id AND upper(reference) = upper(:ref))")
                .param("id", inv.id()).param("ref", ref).query(Boolean.class).single()) {
            throw ApiException.conflict("TRANSFER_RECORDED", "This transfer is already recorded.");
        }
        Long receiptId = files.store("bil", Optional.ofNullable(receiptName).orElse("receipt"), receipt,
                FileStore.IMAGES_AND_PDF, user.userId()).id();
        long payment = jdbc.sql("""
                INSERT INTO bil_payment (invoice_id, amount, method, status, reference, receipt_file_id, paid_at, confirmed_by)
                VALUES (:invoice, :amount, 'MANUAL', 'REVERSED', :reference, :receipt, :now, :by) RETURNING id
                """).param("invoice", inv.id()).param("amount", received).param("reference", ref)
                .param("receipt", receiptId).param("now", Timestamp.from(Instant.now(clock))).param("by", user.userId())
                .query(Long.class).single();
        audit.record("TRANSFER_RETURNED", AuditLog.Tone.WARNING, "Invoice", inv.id(), inv.code(),
                Map.of("received", received, "amount", inv.amount(), "reference", ref));
        return String.valueOf(billing.refundTransfer(inv.id(), payment, received, "Transfer returned · " + inv.code()).id());
    }

    /** A 200 body is not translated by LocalizedErrors: the reason is given in the request's language (BE-APP-BIL-14). */
    private Skipped skip(String code, String reason) {
        return new Skipped(code, messages.forRequest(reason));
    }

    /** The bank simulator is on (demo). */
    public boolean bankSimulator() {
        return parameters.boolValue("payment.bank_simulator");
    }

    private int rejections(long invoiceId) {
        return jdbc.sql("SELECT count(*) FROM bil_payment_claim WHERE invoice_id = :id AND status = 'REJECTED'")
                .param("id", invoiceId).query(Integer.class).single();
    }

    private int rejectionsToCancel() {
        return Math.max(1, parameters.intValue("payment.rejections_to_cancel"));
    }

    /** Rejects the open claims of the Invoices with one reason (shown to each student). */
    @Transactional
    public Rejected reject(List<String> invoiceCodes, String reason) {
        AuthenticatedUser user = currentUser.require(Permission.CONFIRM_PAYMENTS);
        String why = reason == null ? "" : reason.trim();
        if (why.isEmpty()) {
            throw FieldErrors.single("reason", "Write why the transfer cannot be confirmed.");
        }
        if (why.length() > 500) {
            throw FieldErrors.single("reason", "Keep the reason under 500 characters.");
        }
        List<String> codes = codes(invoiceCodes);
        int limit = rejectionsToCancel();
        Duration minimum = Duration.ofHours(Math.max(0, parameters.intValue("payment.rejected_claim_min_hours")));
        int rejected = 0;
        int cancelled = 0;
        List<Skipped> skipped = new ArrayList<>();
        for (String code : codes) {
            Optional<InvoiceStore.Invoice> found = lockedInScope(code);
            Optional<Claim> claim = found.flatMap(i -> openClaim(i.id()));
            if (found.isEmpty() || claim.isEmpty()) {
                skipped.add(skip(code, found.isEmpty() ? "This Invoice does not exist."
                        : "No payment claim is waiting for this Invoice."));
                continue;
            }
            InvoiceStore.Invoice inv = found.get();
            Instant now = Instant.now(clock);
            jdbc.sql("""
                    UPDATE bil_payment_claim SET status = 'REJECTED', reason = :reason, decided_by = :by, decided_at = :now
                    WHERE id = :id
                    """).param("reason", why).param("by", user.userId()).param("now", Timestamp.from(now))
                    .param("id", claim.get().id()).update();
            int count = rejections(inv.id());
            boolean cancel = PLACE_TYPES.contains(inv.type()) && count >= limit;
            Instant due = inv.dueAt();
            if (cancel) {
                jdbc.sql("""
                        UPDATE bil_invoice SET status = 'VOID', voided_reason = :reason, updated_at = :now,
                               version = version + 1
                        WHERE id = :id
                        """).param("reason", "Payment claims rejected " + count + " times")
                        .param("now", Timestamp.from(now)).param("id", inv.id()).update();
                cancelled++;
            } else {
                long left = claim.get().timeLeftSeconds();
                if (left > 0) {
                    Duration back = Duration.ofSeconds(left);
                    due = now.plus(back.compareTo(minimum) < 0 ? minimum : back);
                }
                jdbc.sql("""
                        UPDATE bil_invoice SET status = :status, due_at = :due, reminders_sent = 0, updated_at = :now,
                               version = version + 1
                        WHERE id = :id
                        """).param("status", due.isAfter(now) || inv.type().equals("DEPOSIT") ? "UNPAID" : "OVERDUE")
                        .param("due", Timestamp.from(due)).param("now", Timestamp.from(now)).param("id", inv.id())
                        .update();
            }
            rejected++;
            audit.record("PAYMENT_CLAIM_REJECTED", AuditLog.Tone.WARNING, "Invoice", inv.id(), inv.code(),
                    Map.of("amount", inv.amount(), "reason", why, "rejected", count, "cancelled", cancel));
            events.publishEvent(new PaymentClaimRejected(inv.id(), inv.code(), inv.studentId(), inv.applicationId(),
                    inv.allocationId(), inv.type(), inv.title(), inv.amount(), why, due, count, cancel));
        }
        return new Rejected(rejected, cancelled, skipped);
    }

    // ---------------------------------------------------------------- the hourly summary

    /** Managers hear once an hour that claims wait, when new ones arrived since {@code since}. @return claims waiting */
    @Transactional
    public long summarize(Instant since) {
        long fresh = jdbc.sql("SELECT count(*) FROM bil_payment_claim WHERE status = 'CLAIMED' AND claimed_at >= :since")
                .param("since", Timestamp.from(since)).query(Long.class).single();
        if (fresh == 0) {
            return 0;
        }
        ClaimSummary waiting = jdbc.sql("""
                SELECT count(*) AS n, coalesce(sum(i.amount), 0) AS amount
                FROM bil_payment_claim c JOIN bil_invoice i ON i.id = c.invoice_id WHERE c.status = 'CLAIMED'
                """).query((rs, i) -> new ClaimSummary(rs.getLong("n"), rs.getLong("amount"))).single();
        events.publishEvent(new PaymentClaimsWaiting(waiting.count(), waiting.amount()));
        return waiting.count();
    }

    // ---------------------------------------------------------------- helpers

    private long insertClaim(InvoiceStore.Invoice inv, long by, Instant at, String reference, long timeLeft) {
        long id;
        try {
            id = jdbc.sql("""
                    INSERT INTO bil_payment_claim (invoice_id, student_id, claimed_at, claimed_by, reference, time_left_seconds)
                    VALUES (:invoice, :student, :at, :by, :reference, :left) RETURNING id
                    """)
                    .param("invoice", inv.id()).param("student", inv.studentId()).param("at", Timestamp.from(at))
                    .param("by", by).param("reference", reference).param("left", timeLeft)
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("CLAIM_WAITING",
                    "You already said you transferred this Invoice. A Manager is checking it.");
        }
        jdbc.sql("""
                UPDATE bil_invoice SET status = 'AWAITING_CONFIRMATION', updated_at = :now, version = version + 1
                WHERE id = :id
                """).param("now", Timestamp.from(at)).param("id", inv.id()).update();
        return id;
    }

    /**
     * Pays the Invoice at the time of the claim (spec §6.7: only a confirmed claim's time counts).
     *
     * @param by    who confirmed it (the student for the bank simulator)
     * @param actor the Audit Log's actor, null for the signed-in user
     * @return the payment
     */
    private long pay(InvoiceStore.Invoice inv, Claim claim, long by, Actor actor, String reference, Long receiptId) {
        Instant now = Instant.now(clock);
        long payment;
        try {
            payment = jdbc.sql("""
                    INSERT INTO bil_payment (invoice_id, amount, method, claim_id, reference, receipt_file_id, paid_at,
                                             confirmed_by)
                    VALUES (:invoice, :amount, 'TRANSFER', :claim, :reference, :receipt, :paidAt, :by) RETURNING id
                    """)
                    .param("invoice", inv.id()).param("amount", inv.amount()).param("claim", claim.id())
                    .param("reference", reference).param("receipt", receiptId)
                    .param("paidAt", Timestamp.from(claim.claimedAt())).param("by", by)
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("ALREADY_PAID", "This Invoice is already paid.");
        }
        jdbc.sql("""
                UPDATE bil_payment_claim SET status = 'CONFIRMED', decided_by = :by, decided_at = :now WHERE id = :id
                """).param("by", by).param("now", Timestamp.from(now)).param("id", claim.id()).update();
        jdbc.sql("""
                UPDATE bil_invoice SET status = 'PAID', paid_at = :paidAt, payment_method = 'TRANSFER', updated_at = :now,
                       version = version + 1
                WHERE id = :id
                """).param("paidAt", Timestamp.from(claim.claimedAt())).param("now", Timestamp.from(now))
                .param("id", inv.id()).update();
        Map<String, Object> details = receiptId == null ? Map.of("amount", inv.amount(), "method", "Bank transfer")
                : Map.of("amount", inv.amount(), "method", "Bank transfer", "receipt", true);
        if (actor == null) {
            audit.record("PAYMENT_CONFIRMED", AuditLog.Tone.SUCCESS, "Invoice", inv.id(), inv.code(), details);
        } else {
            audit.record(actor, "PAYMENT_CONFIRMED", AuditLog.Tone.SUCCESS, "Invoice", inv.id(), inv.code(), details);
        }
        events.publishEvent(new PaymentConfirmed(inv.id(), inv.code(), inv.studentId(), inv.applicationId(),
                inv.allocationId(), inv.type(), inv.title(), inv.amount(), claim.claimedAt()));
        return payment;
    }

    /** The Invoice in the Manager's scope, locked; an Invoice outside it does not exist for them. */
    private Optional<InvoiceStore.Invoice> lockedInScope(String code) {
        return invoices.find(code).filter(scope::visible).flatMap(i -> invoices.find(i.id(), true));
    }

    private Optional<Claim> openClaim(long invoiceId) {
        return jdbc.sql("""
                SELECT id, invoice_id, claimed_at, reference, time_left_seconds, receipt_file_id FROM bil_payment_claim
                WHERE invoice_id = :id AND status = 'CLAIMED' FOR UPDATE
                """).param("id", invoiceId)
                .query((rs, i) -> new Claim(rs.getLong("id"), rs.getLong("invoice_id"),
                        InvoiceStore.instant(rs, "claimed_at"), rs.getString("reference"), rs.getLong("time_left_seconds"),
                        rs.getObject("receipt_file_id", Long.class)))
                .optional();
    }

    private static List<String> codes(List<String> invoiceCodes) {
        if (invoiceCodes == null || invoiceCodes.isEmpty()) {
            throw FieldErrors.single("invoiceIds", "Select at least one Invoice.");
        }
        if (invoiceCodes.size() > MAX_BULK) {
            throw FieldErrors.single("invoiceIds", "Select at most " + MAX_BULK + " Invoices at a time.");
        }
        // Sorted, so overlapping bulks lock their Invoices in the same order and cannot deadlock (TC-BIL-606).
        Set<String> codes = new java.util.TreeSet<>();
        invoiceCodes.stream().filter(c -> c != null && !c.isBlank()).map(c -> c.trim().toUpperCase(Locale.ROOT))
                .forEach(codes::add);
        if (codes.isEmpty()) {
            throw FieldErrors.single("invoiceIds", "Select at least one Invoice.");
        }
        return List.copyOf(codes);
    }

    static String statusLabel(String code) {
        return switch (code) {
            case "CLAIMED" -> "Waiting for confirmation";
            case "CONFIRMED" -> "Confirmed";
            default -> "Rejected";
        };
    }

    private static ClaimItem withReceipt(ClaimItem c, Receipt receipt) {
        return new ClaimItem(c.invoiceId(), c.studentName(), c.studentCode(), c.type(), c.typeLabel(), c.title(),
                c.amount(), c.claimedAt(), c.dueAt(), c.timeLeftSeconds(), c.reference(), c.rejected(),
                c.transferContent(), receipt);
    }

    /** A claim row and its receipt file id (the receipts are read together, BE-APP-BIL-13). */
    private Map.Entry<ClaimItem, Long> item(ResultSet rs, int i) throws SQLException {
        String type = rs.getString("type");
        Long receiptId = rs.getObject("receipt_file_id", Long.class);
        ClaimItem claim = new ClaimItem(rs.getString("code"), rs.getString("student_name"), rs.getString("student_code"),
                InvoiceLabels.type(type), InvoiceLabels.typeLabel(type), rs.getString("title"), rs.getLong("amount"),
                InvoiceStore.instant(rs, "claimed_at"), InvoiceStore.instant(rs, "due_at"),
                rs.getLong("time_left_seconds"), rs.getString("reference"), rs.getInt("rejected"),
                rs.getString("transfer_content"), null);
        return new java.util.AbstractMap.SimpleEntry<>(claim, receiptId);
    }
}
