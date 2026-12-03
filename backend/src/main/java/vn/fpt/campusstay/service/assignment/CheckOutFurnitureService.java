package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.event.CheckOutDisputeAnswered;
import vn.fpt.campusstay.event.CheckOutToAgree;
import vn.fpt.campusstay.event.DamageToAcknowledge;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.assignment.CheckOutChargeStore.Saved;
import vn.fpt.campusstay.service.assignment.CheckOutChargeStore.Target;

/**
 * The furniture part of a check-out, with the student at the desk. Staff record the condition of each item the
 * student answers for (their Bed's items and the Room's shared items); the charges follow {@link CheckOutCharges}
 * and the student reads them on the app and agrees before Staff complete the check-out. An item the student does not
 * accept goes to a Manager, who keeps or drops it the same day; until then it is not charged. Shared items are
 * charged for damage the student acknowledged ({@link #claim}); damage Staff record on a shared item at the check-out
 * is split evenly among the Room's residents, and the roommates' shares are invoiced when the check-out is completed
 * ({@link #chargeRoommates}). Two ways to disagree, at two moments: the leaving student disagrees with the charges on
 * the app before agreeing ({@link MyCheckOut#disputeMine}, answered by the Staff who recorded them, {@link #answerDispute}); a
 * roommate declines a shared-item share attributed to them ({@link MyCheckOut#answerClaim}), which a Manager then keeps or drops
 * ({@link CheckOutChargeReviews#decideClaim}). There is no dispute window after the check-out is completed.
 */
@Service
public class CheckOutFurnitureService {

    /**
     * A line as screens show it; {@code review}: Pending, Kept or Dropped when a Manager was asked. A shared item's
     * damage split among the Room's residents: {@code sharedWith} residents (1: not split), {@code fullAmount} the
     * whole charge, {@code amount} the leaver's share.
     */
    public record Line(String itemId, String assetCode, String type, String typeVi, String bed, boolean personal,
            String atCheckIn, String atCheckOut, boolean preExisting, long unitPrice, int percent, long amount,
            String source, String note, String review, String reviewNote, String studentReportedCondition,
            String studentReportedNote, Instant studentReportedAt, int sharedWith, long fullAmount,
            List<String> studentReportedPhotos) {
    }

    /** Settlement preview shown to the student when checking and confirming the check-out package. */
    public record SettlementPreview(long held, String periodLabel, long share, long unpaid, long damage, long refund) {
    }

    /**
     * @param total          what is charged now (lines a Manager is reviewing or dropped are left out)
     * @param studentPresent the student is at the desk and must agree
     * @param residents      the Room's residents a shared item's damage is split among (the student and roommates)
     */
    public record Charges(String allocationId, String room, String bed, List<Line> items, long total,
            boolean studentPresent, Instant agreedAt, boolean saved, List<Claim> claims,
            Map<String, Integer> conditionRates, List<Inventory.ConditionLevel> conditionLevels,
            BigDecimal electricity, BigDecimal water, SettlementPreview settlement, CheckInReport checkInReport,
            int residents, StudentMeters studentMeters, Instant declarationSubmittedAt, Dispute dispute,
            Instant checkedOutAt) {
    }

    /**
     * The student's latest disagreement with the charges: {@code status} Open (Staff check again) or Answered; the
     * items they named ({@code furniture-<id>}), why, and Staff's answer.
     */
    public record Dispute(String id, String status, List<String> itemIds, String reason, Instant createdAt,
            String answer, Instant answeredAt) {
    }

    /** The meter readings the student entered before check-out, with photos of the meters; null fields when none. */
    public record StudentMeters(BigDecimal electricity, BigDecimal water, Instant updatedAt, List<MeterPhoto> photos) {
    }

    public record MeterPhoto(String id, String url) {
    }

    /**
     * The student's final check-in inventory (the Final report kept through the stay) the charges are compared with:
     * its code, when it became final and how (Checked in the Room, As filed, Deadline passed); null without one.
     */
    public record CheckInReport(String id, Instant finalizedAt, String source) {
    }

    /** Staff's answer for an item; {@code amount} overrides the computed charge (with a reason). */
    public record Answer(String itemId, String condition, String note, Long amount, String overrideReason,
            Boolean managerReview) {
    }

    public record Claim(String id, String itemId, String assetCode, String type, String condition, String status,
            long amount, Instant dueAt) {
    }

    /** @param claimId set for shared damage the student declined (decided at {@link CheckOutChargeReviews#decideClaim}), else null */
    public record ReviewRow(String allocationId, String itemId, String assetCode, String type, String room,
            String studentName, String condition, long amount, String note, String claimId) {
    }

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final CheckOutCharges charges;
    private final Inventory inventory;
    private final Billing billing;
    private final Parameters parameters;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;
    private final Clock clock;
    private final CheckOutChargeStore store;

    public CheckOutFurnitureService(JdbcClient jdbc, CurrentUser currentUser, CheckOutCharges charges,
            Inventory inventory, Billing billing, Parameters parameters, ApplicationEventPublisher events,
            AuditLog audit, Clock clock, CheckOutChargeStore store) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.charges = charges;
        this.inventory = inventory;
        this.billing = billing;
        this.parameters = parameters;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
        this.store = store;
    }

    // ---------------------------------------------------------------- Staff

    @Transactional(readOnly = true)
    public Charges view(String allocationId) {
        currentUser.require(Permission.DESK);
        return store.charges(store.target(allocationId, false));
    }

    /**
     * Records the furniture of the check-out (a draft until the desk completes it) and, with the student present,
     * asks them to agree on the app. Any change asks for a new agreement.
     */
    @Transactional
    public Charges record(String allocationId, List<Answer> answers, boolean studentPresent, BigDecimal electricity,
            BigDecimal water) {
        AuthenticatedUser me = currentUser.require(Permission.DESK);
        Target t = store.target(allocationId, true);
        if ("COMPLETED".equals(t.status())) {
            throw ApiException.conflict("ALREADY_CHECKED_OUT", "This student has already checked out.");
        }
        if (electricity != null && water != null) {
            billing.readingProblem(t.roomId(), electricity, water).ifPresent(msg -> {
                throw FieldErrors.single("electricity", msg);
            });
        }
        Map<Long, Answer> byItem = new HashMap<>();
        for (Answer a : answers == null ? List.<Answer>of() : answers) {
            if (a != null) {
                byItem.put(StudentHandoverService.parseItem(a.itemId()), a);
            }
        }
        Map<Long, String> conditions = new HashMap<>();
        byItem.forEach((item, a) -> {
            String c = StudentHandoverService.condition(a.condition());
            if (c != null) {
                conditions.put(item, c);
            }
        });
        List<CheckOutCharges.Line> lines = charges.lines(t.allocationId(), t.termId(), t.roomId(), t.bedId(),
                t.residentAt(), conditions);
        for (Long item : byItem.keySet()) {
            if (lines.stream().noneMatch(l -> l.itemId() == item)) {
                throw FieldErrors.single("items", "Record only the items this student answers for.");
            }
        }
        long checkOutId = checkOutRow(t, me.userId());
        Map<Long, Saved> before = store.saved(checkOutId);
        jdbc.sql("DELETE FROM asg_check_out_damage WHERE check_out_id = :c").param("c", checkOutId).update();
        long total = 0;
        for (CheckOutCharges.Line l : lines) {
            Answer a = byItem.get(l.itemId());
            long amount = l.amount();
            String source = l.source().equals("NONE") ? null : l.source();
            String reason = null;
            if (a != null && a.amount() != null) {
                reason = a.overrideReason() == null ? "" : a.overrideReason().trim();
                if (reason.isEmpty() || reason.length() > 300) {
                    throw FieldErrors.single("items", "Write why the charge of " + l.assetCode()
                            + " differs from the price list (at most 300 characters).");
                }
                if (a.amount() < 0 || a.amount() > 1_000_000_000) {
                    throw FieldErrors.single("items", "Enter a charge of 0 or more.");
                }
                amount = a.amount();
                source = "OVERRIDE";
            }
            String note = a == null || a.note() == null || a.note().isBlank() ? null : a.note().trim();
            if (note != null && note.length() > 300) {
                throw FieldErrors.single("items", "Keep each note under 300 characters.");
            }
            Saved previous = before.get(l.itemId());
            String review = a != null && Boolean.TRUE.equals(a.managerReview()) && amount > 0 ? "PENDING"
                    : previous != null && previous.review() != null && previous.amount() == amount ? previous.review() : null;
            // A shared item's damage split among the residents (not when Staff override the charge).
            boolean split = !"OVERRIDE".equals(source) && l.sharedWith() > 1;
            jdbc.sql("""
                    INSERT INTO asg_check_out_damage (check_out_id, furniture_item_id, amount, note, condition,
                                                      baseline_condition, unit_price, percent, source, override_reason,
                                                      manager_review, review_note, shared_with, full_amount)
                    VALUES (:c, :item, :amount, :note, :condition, :baseline, :price, :percent, :source, :reason,
                            :review, :reviewNote, :shared, :full)
                    """).param("c", checkOutId).param("item", l.itemId()).param("amount", amount).param("note", note)
                    .param("condition", l.now()).param("baseline", l.start()).param("price", l.unitPrice())
                    .param("percent", l.percent()).param("source", source).param("reason", reason)
                    .param("review", review).param("reviewNote", previous == null ? null : previous.reviewNote())
                    .param("shared", split ? l.sharedWith() : null).param("full", split ? l.fullAmount() : null)
                    .update();
            if (review == null || review.equals("KEPT")) {
                total += amount;
            }
        }
        boolean allGood = lines.stream().allMatch(l -> "GOOD".equals(l.now()));
        jdbc.sql("""
                UPDATE asg_check_out SET damage_charge = :total, student_present = :present, student_agreed_at = NULL,
                       electricity = coalesce(:electricity, electricity), water = coalesce(:water, water),
                       condition_good = :good, updated_at = :now, version = version + 1
                WHERE id = :id
                """).param("total", total).param("present", studentPresent)
                .param("electricity", electricity).param("water", water).param("good", allGood)
                .param("now", Timestamp.from(Instant.now(clock))).param("id", checkOutId).update();
        audit.record("CHECK_OUT_FURNITURE_RECORDED", AuditLog.Tone.INFO, "Allocation", t.allocationId(),
                "Room " + t.roomCode() + " · Bed " + t.bedLabel(), Map.of("charge", total));
        // The student agrees (or disagrees) on the app, at the desk or later.
        events.publishEvent(new CheckOutToAgree(t.studentId(), t.roomCode(), total));
        return store.charges(t);
    }

    /**
     * Damage to a shared item that Staff attribute to a resident of the Room: charged at check-out only once the
     * student acknowledges it within {@code handover.acknowledge_hours}.
     */
    @Transactional
    public Claim claim(String allocationId, String itemId, String condition, String note) {
        AuthenticatedUser me = currentUser.require(Permission.DESK);
        Target t = store.target(allocationId, true);
        long item = StudentHandoverService.parseItem(itemId);
        String c = StudentHandoverService.condition(condition);
        if (!"DAMAGED".equals(c) && !"MISSING".equals(c)) {
            throw FieldErrors.single("condition", "Choose Damaged or Missing.");
        }
        Inventory.FurnitureLine line = inventory.furnitureLines(t.roomId()).stream().filter(l -> l.id() == item)
                .findFirst().orElseThrow(() -> FieldErrors.single("itemId", "Choose an item of the student's Room."));
        if (line.personal() && line.bedId() != null) {
            throw FieldErrors.single("itemId", "Personal items are charged at check-out; choose a shared item.");
        }
        String text = note == null || note.isBlank() ? null : note.trim();
        if (text != null && text.length() > 300) {
            throw FieldErrors.single("note", "Keep the note under 300 characters.");
        }
        long amount = charges.claimAmount(t.roomId(), t.termId(), item, c);
        Instant now = Instant.now(clock);
        Instant due = now.plus(Duration.ofHours(parameters.intValue("handover.acknowledge_hours")));
        long id = jdbc.sql("""
                INSERT INTO asg_damage_claim (allocation_id, furniture_item_id, condition, note, amount, created_by,
                                              created_at, due_at)
                VALUES (:a, :item, :c, :note, :amount, :by, :now, :due) RETURNING id
                """).param("a", t.allocationId()).param("item", item).param("c", c).param("note", text)
                .param("amount", amount).param("by", me.userId()).param("now", Timestamp.from(now))
                .param("due", Timestamp.from(due)).query(Long.class).single();
        audit.record("DAMAGE_CLAIM_CREATED", AuditLog.Tone.WARNING, "Allocation", t.allocationId(),
                line.assetCode() + " · Room " + t.roomCode(), Map.of("condition", c, "amount", amount));
        events.publishEvent(new DamageToAcknowledge(t.studentId(), line.type() + " " + line.assetCode(), t.roomCode(),
                StudentHandoverService.label(c), due, amount));
        return new Claim(String.valueOf(id), "furniture-" + item, line.assetCode(), line.type(),
                StudentHandoverService.label(c), "Pending", amount, due);
    }

    /**
     * Invoices each roommate their share of the shared items' damage split at this check-out: one DAMAGE Invoice per
     * roommate and item, due in {@code checkout.damage_due_days} like a charge a Manager keeps after the check-out, which tells them on the
     * app; unpaid, it becomes Overdue like every other charge. Called when the check-out is completed (lines a Manager
     * has not kept are left out) and when a Manager keeps a line afterwards ({@code onlyItem}).
     *
     * @return the Invoices issued
     */
    @Transactional
    public int chargeRoommates(long allocationId, Long onlyItem) {
        Target t = store.targetOf(allocationId);
        record Split(long itemId, int sharedWith, long full, String condition, int percent, String note) {
        }
        List<Split> splits = jdbc.sql("""
                SELECT d.furniture_item_id, d.shared_with, d.full_amount, d.condition, d.percent, d.note
                FROM asg_check_out_damage d JOIN asg_check_out c ON c.id = d.check_out_id
                WHERE c.allocation_id = :a AND d.shared_with > 1 AND d.full_amount > 0
                  AND coalesce(d.source, '') <> 'OVERRIDE'
                  AND (d.manager_review IS NULL OR d.manager_review = 'KEPT')
                  AND (CAST(:item AS BIGINT) IS NULL OR d.furniture_item_id = :item)
                ORDER BY d.furniture_item_id
                """).param("a", allocationId).param("item", onlyItem)
                .query((rs, i) -> new Split(rs.getLong("furniture_item_id"), rs.getInt("shared_with"),
                        rs.getLong("full_amount"), rs.getString("condition"), rs.getInt("percent"),
                        rs.getString("note")))
                .list();
        if (splits.isEmpty()) {
            return 0;
        }
        record Roommate(long allocationId, long studentId) {
        }
        Instant checkedOutAt = jdbc.sql("""
                SELECT completed_at FROM asg_check_out WHERE allocation_id = :a AND completed_at IS NOT NULL
                ORDER BY completed_at DESC LIMIT 1
                """).param("a", allocationId).query(java.sql.Timestamp.class).optional().map(java.sql.Timestamp::toInstant)
                .orElse(Instant.now(clock));
        List<Long> roommateIds = charges.roommatesAt(allocationId, t.termId(), t.roomId(), checkedOutAt);
        List<Roommate> roommates = roommateIds.isEmpty() ? List.of() : jdbc.sql("""
                SELECT id, student_id FROM asg_allocation WHERE id IN (:ids) ORDER BY id
                """).param("ids", roommateIds)
                .query((rs, i) -> new Roommate(rs.getLong("id"), rs.getLong("student_id"))).list();
        Map<Long, Inventory.FurnitureLine> furniture = new HashMap<>();
        inventory.furnitureLines(t.roomId()).forEach(l -> furniture.put(l.id(), l));
        Instant now = Instant.now(clock);
        int days = parameters.intValue("checkout.damage_due_days"); // as a charge a Manager keeps (decide)
        int issued = 0;
        for (Split split : splits) {
            long share = CheckOutCharges.roommateShare(split.full(), split.sharedWith());
            if (share <= 0) {
                continue;
            }
            Inventory.FurnitureLine line = furniture.get(split.itemId());
            String item = line == null ? "Furniture item " + split.itemId() : line.type() + " " + line.assetCode();
            String condLabel = StudentHandoverService.label(split.condition());
            String fullFormatted = java.text.NumberFormat.getIntegerInstance(java.util.Locale.of("vi", "VN"))
                    .format(split.full()) + " ₫";
            String detail = item + " · " + condLabel
                    + (split.percent() > 0 ? " (" + split.percent() + "%)" : "")
                    + " · " + fullFormatted + " ÷ " + split.sharedWith() + " residents"
                    + (split.note() != null && !split.note().isBlank() ? " · " + split.note().trim() : "");
            for (Roommate r : roommates) {
                billing.issueCharge(new Billing.ChargeRequest(t.termId(), r.studentId(), r.allocationId(), t.buildingId(),
                        "DAMAGE", "Shared furniture damage · Room " + t.roomCode(), share,
                        List.of(new Billing.ChargeLine(detail, share)),
                        now.plus(Duration.ofDays(days)),
                        "SHARED-" + allocationId + "-" + split.itemId() + "-" + r.allocationId()));
                issued++;
            }
            audit.record("SHARED_DAMAGE_SPLIT", AuditLog.Tone.INFO, "Allocation", allocationId,
                    item + " · Room " + t.roomCode(), Map.of("full", split.full(), "residents", split.sharedWith(),
                            "share", share, "roommates", roommates.size()));
        }
        return issued;
    }

    /**
     * Staff answer a student's disagreement after checking the Room again (and changing the charges if needed, through
     * {@link #record}); the student is asked to agree with the charges now recorded.
     */
    @Transactional
    public Charges answerDispute(String allocationId, String answer) {
        AuthenticatedUser me = currentUser.require(Permission.DESK);
        Target t = store.target(allocationId, true);
        String text = answer == null ? "" : answer.trim();
        if (text.isEmpty()) {
            throw FieldErrors.single("answer", "Write what you checked and decided.");
        }
        if (text.length() > 500) {
            throw FieldErrors.single("answer", "Keep the answer under 500 characters.");
        }
        int answered = jdbc.sql("""
                UPDATE asg_check_out_dispute SET status = 'ANSWERED', answer = :ans, answered_at = :now, answered_by = :by
                WHERE allocation_id = :a AND status = 'OPEN'
                """).param("ans", text).param("now", Timestamp.from(Instant.now(clock))).param("by", me.userId())
                .param("a", t.allocationId()).update();
        if (answered == 0) {
            throw ApiException.conflict("NO_OPEN_DISPUTE", "The student has no disagreement to answer.");
        }
        Charges view = store.charges(t);
        audit.record("CHECK_OUT_DISPUTE_ANSWERED", AuditLog.Tone.INFO, "Allocation", t.allocationId(),
                "Room " + t.roomCode() + " · Bed " + t.bedLabel(), Map.of("charge", view.total()));
        events.publishEvent(new CheckOutDisputeAnswered(t.studentId(), t.roomCode(), view.total(), text));
        return view;
    }

    /** Claims not answered by their deadline are not charged. @return how many expired */
    @Transactional
    public int expireClaims() {
        return jdbc.sql("UPDATE asg_damage_claim SET status = 'EXPIRED' WHERE status = 'PENDING' AND due_at <= :now")
                .param("now", Timestamp.from(Instant.now(clock))).update();
    }

    /** The check-out record of the Allocation, created as a draft when Staff start with the furniture. */
    private long checkOutRow(Target t, long by) {
        return jdbc.sql("""
                INSERT INTO asg_check_out (allocation_id, reason, status, draft_by, updated_at)
                VALUES (:a, 'TERM_END', 'DRAFT', :by, :now)
                ON CONFLICT (allocation_id) DO UPDATE SET updated_at = EXCLUDED.updated_at
                RETURNING id
                """).param("a", t.allocationId()).param("by", by).param("now", Timestamp.from(Instant.now(clock)))
                .query(Long.class).single();
    }
}
