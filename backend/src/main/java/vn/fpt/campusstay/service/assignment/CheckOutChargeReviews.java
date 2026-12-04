package vn.fpt.campusstay.service.assignment;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.assignment.CheckOutChargeStore.Saved;
import vn.fpt.campusstay.service.assignment.CheckOutChargeStore.Target;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.Charges;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.ReviewRow;

/** Managers decide the charges a student does not accept. */
@Service
public class CheckOutChargeReviews {

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final Inventory inventory;
    private final Billing billing;
    private final Parameters parameters;
    private final vn.fpt.campusstay.service.auth.UserDirectory users;
    private final AuditLog audit;
    private final Clock clock;
    private final CheckOutChargeStore store;
    private final CheckOutFurnitureService checkOutFurnitureService;

    public CheckOutChargeReviews(JdbcClient jdbc, CurrentUser currentUser, BlockScope blockScope, Inventory inventory,
            Billing billing, Parameters parameters, vn.fpt.campusstay.service.auth.UserDirectory users, AuditLog audit,
            Clock clock, CheckOutChargeStore store, CheckOutFurnitureService checkOutFurnitureService) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.inventory = inventory;
        this.billing = billing;
        this.parameters = parameters;
        this.users = users;
        this.audit = audit;
        this.clock = clock;
        this.store = store;
        this.checkOutFurnitureService = checkOutFurnitureService;
    }

    // ---------------------------------------------------------------- Managers

    @Transactional(readOnly = true)
    public List<ReviewRow> reviews(String block) {
        currentUser.require(Permission.DESK);
        java.util.Set<Long> buildings = blockScope.resolve(block).ids();
        record Raw(long allocationId, long studentId, long bedId, long termId, long itemId, String condition,
                long amount, String note, Long claimId) {
        }
        List<Raw> raws = jdbc.sql("""
                SELECT c.allocation_id, a.student_id, a.bed_id, a.term_id, d.furniture_item_id, d.condition, d.amount,
                       d.note, NULL::bigint AS claim_id, c.updated_at AS waiting_since
                FROM asg_check_out_damage d JOIN asg_check_out c ON c.id = d.check_out_id
                JOIN asg_allocation a ON a.id = c.allocation_id
                WHERE d.manager_review = 'PENDING'
                UNION ALL
                SELECT k.allocation_id, a.student_id, a.bed_id, a.term_id, k.furniture_item_id, k.condition, k.amount,
                       k.note, k.id, k.answered_at
                FROM asg_damage_claim k JOIN asg_allocation a ON a.id = k.allocation_id
                WHERE k.status = 'DECLINED' AND k.manager_review IS NULL
                ORDER BY waiting_since, furniture_item_id
                """).query((rs, i) -> new Raw(rs.getLong("allocation_id"), rs.getLong("student_id"), rs.getLong("bed_id"),
                        rs.getLong("term_id"), rs.getLong("furniture_item_id"), rs.getString("condition"),
                        rs.getLong("amount"), rs.getString("note"), rs.getObject("claim_id", Long.class)))
                .list();
        List<ReviewRow> rows = new ArrayList<>();
        Map<Long, String> names = users.displayNames(raws.stream().map(Raw::studentId).toList());
        // One Bed lookup per Term and one furniture list per Room (BE-ASG-18), not one of each per line.
        Map<Long, Map<Long, Inventory.BedSlot>> bedsByTerm = new HashMap<>();
        raws.stream().collect(java.util.stream.Collectors.groupingBy(Raw::termId,
                java.util.stream.Collectors.mapping(Raw::bedId, java.util.stream.Collectors.toSet())))
                .forEach((term, ids) -> bedsByTerm.put(term, inventory.beds(term, ids)));
        Map<Long, List<Inventory.FurnitureLine>> linesByRoom = new HashMap<>();
        for (Raw r : raws) {
            Inventory.BedSlot bed = bedsByTerm.get(r.termId()).get(r.bedId());
            if (bed == null || !buildings.contains(bed.buildingId())) {
                continue;
            }
            Inventory.FurnitureLine line = linesByRoom.computeIfAbsent(bed.roomId(), inventory::furnitureLines).stream()
                    .filter(l -> l.id() == r.itemId()).findFirst().orElse(null);
            rows.add(new ReviewRow(String.valueOf(r.allocationId()), "furniture-" + r.itemId(),
                    line == null ? null : line.assetCode(), line == null ? null : line.type(), bed.roomCode(),
                    names.get(r.studentId()), StudentHandoverService.label(r.condition()), r.amount(), r.note(),
                    r.claimId() == null ? null : String.valueOf(r.claimId())));
        }
        return rows;
    }

    /**
     * A Manager keeps or drops an item the student did not accept. Kept after the check-out was completed, it is
     * invoiced to the student (DAMAGE); dropped, nobody pays.
     */
    @Transactional
    public Charges decide(String allocationId, String itemId, boolean keep, String note) {
        AuthenticatedUser me = currentUser.require(Permission.REVIEW_CHECK_OUT_CHARGES);
        Target t = store.target(allocationId, true);
        long item = StudentHandoverService.parseItem(itemId);
        String text = note == null ? "" : note.trim();
        if (text.isEmpty() || text.length() > 300) {
            throw FieldErrors.single("note", "Write the reason of your decision (at most 300 characters).");
        }
        long checkOutId = jdbc.sql("SELECT id FROM asg_check_out WHERE allocation_id = :a").param("a", t.allocationId())
                .query(Long.class).optional().orElseThrow(() -> ApiException.notFound("No check-out to review."));
        Saved line = store.saved(checkOutId).get(item);
        if (line == null || !"PENDING".equals(line.review())) {
            throw ApiException.conflict("NOTHING_TO_REVIEW", "This item is not waiting for a Manager.");
        }
        Instant now = Instant.now(clock);
        jdbc.sql("""
                UPDATE asg_check_out_damage SET manager_review = :r, reviewed_by = :by, reviewed_at = :now,
                       review_note = :note
                WHERE check_out_id = :c AND furniture_item_id = :item
                """).param("r", keep ? "KEPT" : "DROPPED").param("by", me.userId()).param("now", Timestamp.from(now))
                .param("note", text).param("c", checkOutId).param("item", item).update();
        if (keep) {
            if ("COMPLETED".equals(t.status())) {
                billing.issueCharge(new Billing.ChargeRequest(t.termId(), t.studentId(), t.allocationId(),
                        t.buildingId(), "DAMAGE", "Furniture charge · Room " + t.roomCode(), line.amount(),
                        List.of(new Billing.ChargeLine("Furniture item " + item, line.amount())),
                        now.plus(Duration.ofDays(parameters.intValue("checkout.damage_due_days"))),
                        "CHECK_OUT-" + t.allocationId() + "-" + item));
                checkOutFurnitureService.chargeRoommates(t.allocationId(), item);
            } else {
                jdbc.sql("UPDATE asg_check_out SET damage_charge = damage_charge + :a WHERE id = :id")
                        .param("a", line.amount()).param("id", checkOutId).update();
            }
        }
        audit.record(keep ? "CHECK_OUT_CHARGE_KEPT" : "CHECK_OUT_CHARGE_DROPPED", AuditLog.Tone.INFO, "Allocation",
                t.allocationId(), "Room " + t.roomCode(), Map.of("item", item, "amount", line.amount(), "note", text));
        return store.charges(t);
    }

    /**
     * A Manager decides shared damage the student declined (owner decision 25/11/2026): kept, it is charged as if
     * acknowledged (invoiced at once when the check-out is already completed); dropped, nobody pays.
     */
    @Transactional
    public Charges decideClaim(String claimId, boolean keep, String note) {
        AuthenticatedUser me = currentUser.require(Permission.REVIEW_CHECK_OUT_CHARGES);
        long id;
        try {
            id = Long.parseLong(claimId == null ? "" : claimId.trim());
        } catch (NumberFormatException e) {
            throw ApiException.notFound("This damage record does not exist.");
        }
        String text = note == null ? "" : note.trim();
        if (text.isEmpty() || text.length() > 300) {
            throw FieldErrors.single("note", "Write the reason of your decision (at most 300 characters).");
        }
        record Row(long allocationId, long itemId, long amount, String status, String review) {
        }
        Row row = jdbc.sql("""
                SELECT allocation_id, furniture_item_id, amount, status, manager_review FROM asg_damage_claim
                WHERE id = :id FOR UPDATE
                """).param("id", id).query((rs, i) -> new Row(rs.getLong("allocation_id"), rs.getLong("furniture_item_id"),
                        rs.getLong("amount"), rs.getString("status"), rs.getString("manager_review")))
                .optional().orElseThrow(() -> ApiException.notFound("This damage record does not exist."));
        Target t = store.target(String.valueOf(row.allocationId()), true);
        if (!"DECLINED".equals(row.status()) || row.review() != null) {
            throw ApiException.conflict("NOTHING_TO_REVIEW", "This item is not waiting for a Manager.");
        }
        Instant now = Instant.now(clock);
        jdbc.sql("""
                UPDATE asg_damage_claim SET manager_review = :r, reviewed_by = :by, reviewed_at = :now, review_note = :note
                WHERE id = :id
                """).param("r", keep ? "KEPT" : "DROPPED").param("by", me.userId()).param("now", Timestamp.from(now))
                .param("note", text).param("id", id).update();
        if (keep) {
            if ("COMPLETED".equals(t.status())) {
                billing.issueCharge(new Billing.ChargeRequest(t.termId(), t.studentId(), t.allocationId(),
                        t.buildingId(), "DAMAGE", "Shared furniture damage · Room " + t.roomCode(), row.amount(),
                        List.of(new Billing.ChargeLine("Furniture item " + row.itemId(), row.amount())),
                        now.plus(Duration.ofDays(parameters.intValue("checkout.damage_due_days"))), "CLAIM-" + id));
            } else {
                // A check-out already drafted counts it now; one recorded later reads the kept claim (CheckOutCharges).
                jdbc.sql("UPDATE asg_check_out SET damage_charge = damage_charge + :a WHERE allocation_id = :al")
                        .param("a", row.amount()).param("al", t.allocationId()).update();
            }
        }
        audit.record(keep ? "DAMAGE_CLAIM_KEPT" : "DAMAGE_CLAIM_DROPPED", AuditLog.Tone.INFO, "Allocation",
                t.allocationId(), "Room " + t.roomCode(), Map.of("claim", id, "amount", row.amount(), "note", text));
        return store.charges(t);
    }
}
