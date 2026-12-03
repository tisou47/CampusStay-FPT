package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.common.file.FileLinks;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.Charges;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.CheckInReport;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.Claim;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.Dispute;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.Line;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.MeterPhoto;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.SettlementPreview;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.StudentMeters;

/** The charges of a check-out as every screen shows them. */
@Component
class CheckOutChargeStore {

    record Target(long allocationId, long termId, long studentId, long bedId, long roomId, String roomCode,
            String bedLabel, long buildingId, Instant residentAt, String status) {
    }

    record Saved(long itemId, String condition, String baseline, long amount, Long unitPrice, Integer percent,
            String source, String note, String overrideReason, String review, String reviewNote, Integer sharedWith,
            Long fullAmount) {
    }

    private final JdbcClient jdbc;
    private final BlockScope blockScope;
    private final CheckOutCharges charges;
    private final Inventory inventory;
    private final Billing billing;
    private final JdbcStays stays;
    private final FileLinks links;

    CheckOutChargeStore(JdbcClient jdbc, BlockScope blockScope, CheckOutCharges charges, Inventory inventory,
            Billing billing, JdbcStays stays, FileLinks links) {
        this.jdbc = jdbc;
        this.blockScope = blockScope;
        this.charges = charges;
        this.inventory = inventory;
        this.billing = billing;
        this.stays = stays;
        this.links = links;
    }

    // ---------------------------------------------------------------- helpers

    Charges charges(Target t) {
        Optional<Long> checkOutId = jdbc.sql("SELECT id FROM asg_check_out WHERE allocation_id = :a")
                .param("a", t.allocationId()).query(Long.class).optional();
        Map<Long, Saved> saved = checkOutId.map(this::saved).orElse(Map.of());
        boolean recorded = saved.values().stream().anyMatch(s -> s.condition() != null);
        Map<Long, String> answers = new HashMap<>();
        saved.forEach((item, s) -> {
            if (s.condition() != null) {
                answers.put(item, s.condition());
            }
        });
        List<CheckOutCharges.Line> lines = charges.lines(t.allocationId(), t.termId(), t.roomId(), t.bedId(),
                t.residentAt(), answers);
        record StudentReport(String condition, String note, Instant at) {
        }
        Map<Long, StudentReport> studentReports = new HashMap<>();
        jdbc.sql("""
                SELECT furniture_item_id, condition, note, updated_at
                FROM asg_furniture_report WHERE allocation_id = :a
                """).param("a", t.allocationId())
                .query((rs, i) -> Map.entry(rs.getLong("furniture_item_id"),
                        new StudentReport(rs.getString("condition"), rs.getString("note"),
                                rs.getTimestamp("updated_at").toInstant())))
                .list().forEach(e -> studentReports.put(e.getKey(), e.getValue()));
        Map<Long, List<String>> studentPhotos = new HashMap<>();
        jdbc.sql("""
                SELECT furniture_item_id, file_id FROM asg_furniture_report_photo
                WHERE allocation_id = :a ORDER BY id
                """).param("a", t.allocationId())
                .query((rs, i) -> Map.entry(rs.getLong("furniture_item_id"), links.link(rs.getLong("file_id"))))
                .list().forEach(e -> studentPhotos.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        List<Line> items = new ArrayList<>();
        long total = 0;
        for (CheckOutCharges.Line l : lines) {
            Saved s = saved.get(l.itemId());
            long amount = s != null && recorded ? s.amount() : l.amount();
            String review = s == null || s.review() == null ? null : switch (s.review()) {
                case "PENDING" -> "Pending";
                case "KEPT" -> "Kept";
                default -> "Dropped";
            };
            if (review == null || review.equals("Kept")) {
                total += amount;
            }
            StudentReport rep = studentReports.get(l.itemId());
            items.add(new Line("furniture-" + l.itemId(), l.assetCode(), l.type(), l.typeVi(), l.bed(), l.personal(),
                    StudentHandoverService.label(l.start()), StudentHandoverService.label(l.now()), l.preExisting(),
                    l.unitPrice(), l.percent(), amount,
                    s != null && "OVERRIDE".equals(s.source()) ? "Override" : l.source().equals("ACKNOWLEDGED")
                            ? "Acknowledged" : l.personal() ? "Personal" : "Shared",
                    s != null ? (s.overrideReason() != null ? s.overrideReason() : s.note()) : l.note(), review,
                    s == null ? null : s.reviewNote(),
                    rep == null ? null : StudentHandoverService.label(rep.condition()),
                    rep == null ? null : rep.note(), rep == null ? null : rep.at(),
                    s != null && recorded ? (s.sharedWith() == null ? 1 : s.sharedWith()) : l.sharedWith(),
                    s != null && recorded ? (s.fullAmount() == null ? s.amount() : s.fullAmount()) : l.fullAmount(),
                    studentPhotos.getOrDefault(l.itemId(), List.of())));
        }
        record Meta(Boolean present, Instant agreed, BigDecimal electricity, BigDecimal water, String status,
                Long held, String period, Long share, Long unpaid, Long damage, Long settled, Instant completed) {
        }
        Meta meta = checkOutId.map(id -> jdbc.sql("""
                SELECT student_present, student_agreed_at, electricity, water, status, deposit_held, share_period,
                       utility_share, unpaid_utility, damage_charge, settled_amount,
                       CASE WHEN status = 'COMPLETED' THEN coalesce(completed_at, updated_at) END AS completed
                FROM asg_check_out WHERE id = :id
                """)
                .param("id", id).query((rs, i) -> new Meta(rs.getObject("student_present", Boolean.class),
                        HandoverCore.instant(rs, "student_agreed_at"), rs.getBigDecimal("electricity"),
                        rs.getBigDecimal("water"), rs.getString("status"), rs.getObject("deposit_held", Long.class),
                        rs.getString("share_period"), rs.getObject("utility_share", Long.class),
                        rs.getObject("unpaid_utility", Long.class), rs.getObject("damage_charge", Long.class),
                        rs.getObject("settled_amount", Long.class), HandoverCore.instant(rs, "completed"))).single())
                .orElse(new Meta(null, null, null, null, null, null, null, null, null, null, null, null));
        List<Claim> claims = jdbc.sql("""
                SELECT id, furniture_item_id, condition, status, amount, due_at FROM asg_damage_claim
                WHERE allocation_id = :a ORDER BY id
                """).param("a", t.allocationId()).query((rs, i) -> {
                    long item = rs.getLong("furniture_item_id");
                    Inventory.FurnitureLine line = inventory.furnitureLines(t.roomId()).stream().filter(l -> l.id() == item)
                            .findFirst().orElse(null);
                    String status = rs.getString("status");
                    return new Claim(String.valueOf(rs.getLong("id")), "furniture-" + item,
                            line == null ? null : line.assetCode(), line == null ? null : line.type(),
                            StudentHandoverService.label(rs.getString("condition")),
                            status.charAt(0) + status.substring(1).toLowerCase(), rs.getLong("amount"),
                            rs.getTimestamp("due_at").toInstant());
                }).list();
        Map<String, Integer> loss = inventory.conditionLoss();
        Map<String, Integer> conditionRates = new java.util.LinkedHashMap<>();
        conditionRates.put("Good", loss.getOrDefault("GOOD", 0));
        conditionRates.put("Worn", loss.getOrDefault("WORN", 25));
        conditionRates.put("Damaged", loss.getOrDefault("DAMAGED", 50));
        conditionRates.put("Missing", loss.getOrDefault("MISSING", 100));
        SettlementPreview settlement = "COMPLETED".equals(meta.status())
                ? new SettlementPreview(meta.held() == null ? 0 : meta.held(), meta.period(),
                        meta.share() == null ? 0 : meta.share(), meta.unpaid() == null ? 0 : meta.unpaid(),
                        meta.damage() == null ? total : meta.damage(), meta.settled() == null ? 0 : meta.settled())
                : estimateSettlement(t, meta.electricity(), meta.water(), total);
        return new Charges(String.valueOf(t.allocationId()), t.roomCode(), t.bedLabel(), items, total,
                Boolean.TRUE.equals(meta.present()), meta.agreed(), recorded, claims, conditionRates,
                inventory.conditionLevels(), meta.electricity(), meta.water(), settlement,
                checkInReport(t.allocationId()), charges.roommates(t.allocationId(), t.termId(), t.roomId()).size() + 1,
                studentMeters(t.allocationId()), declarationSubmitted(t.allocationId()), dispute(t.allocationId()),
                meta.completed());
    }

    Dispute dispute(long allocationId) {
        record Row(long id, String status, String reason, Instant createdAt, String answer, Instant answeredAt) {
        }
        return jdbc.sql("""
                SELECT id, status, reason, created_at, answer, answered_at FROM asg_check_out_dispute
                WHERE allocation_id = :a ORDER BY id DESC LIMIT 1
                """).param("a", allocationId)
                .query((rs, i) -> new Row(rs.getLong("id"), rs.getString("status"), rs.getString("reason"),
                        rs.getTimestamp("created_at").toInstant(), rs.getString("answer"),
                        rs.getTimestamp("answered_at") == null ? null : rs.getTimestamp("answered_at").toInstant()))
                .optional().map(r -> new Dispute(String.valueOf(r.id()), "OPEN".equals(r.status()) ? "Open" : "Answered",
                        jdbc.sql("SELECT furniture_item_id FROM asg_check_out_dispute_item WHERE dispute_id = :d ORDER BY 1")
                                .param("d", r.id()).query(Long.class).list().stream().map(id -> "furniture-" + id).toList(),
                        r.reason(), r.createdAt(), r.answer(), r.answeredAt()))
                .orElse(null);
    }

    Instant declarationSubmitted(long allocationId) {
        return jdbc.sql("SELECT submitted_at FROM asg_check_out_declaration WHERE allocation_id = :a")
                .param("a", allocationId).query((rs, i) -> rs.getTimestamp("submitted_at").toInstant()).optional()
                .orElse(null);
    }

    StudentMeters studentMeters(long allocationId) {
        List<MeterPhoto> photos = jdbc.sql("""
                SELECT id, file_id FROM asg_furniture_report_photo
                WHERE allocation_id = :a AND furniture_item_id IS NULL ORDER BY id
                """).param("a", allocationId)
                .query((rs, i) -> new MeterPhoto(String.valueOf(rs.getLong("id")), links.link(rs.getLong("file_id"))))
                .list();
        record Reading(BigDecimal electricity, BigDecimal water, Instant at) {
        }
        Reading r = jdbc.sql("SELECT electricity, water, updated_at FROM asg_check_out_meter_report WHERE allocation_id = :a")
                .param("a", allocationId)
                .query((rs, i) -> new Reading(rs.getBigDecimal("electricity"), rs.getBigDecimal("water"),
                        rs.getTimestamp("updated_at").toInstant()))
                .optional().orElse(new Reading(null, null, null));
        return new StudentMeters(r.electricity(), r.water(), r.at(), photos);
    }

    CheckInReport checkInReport(long allocationId) {
        return jdbc.sql("""
                SELECT id, finalized_at, source FROM asg_handover
                WHERE allocation_id = :a AND status = 'FINAL' ORDER BY id DESC LIMIT 1
                """).param("a", allocationId)
                .query((rs, i) -> new CheckInReport(HandoverCore.code(rs.getLong("id")),
                        rs.getTimestamp("finalized_at") == null ? null : rs.getTimestamp("finalized_at").toInstant(),
                        switch (String.valueOf(rs.getString("source"))) {
                            case "AUTO" -> "Deadline passed";
                            case "VERIFIED" -> "Checked in the Room";
                            default -> "As filed";
                        }))
                .optional().orElse(null);
    }

    SettlementPreview estimateSettlement(Target t, BigDecimal electricity, BigDecimal water, long damage) {
        List<Long> beds = inventory.bedsOfRoom(t.roomId()).stream().map(Inventory.BedSlot::bedId).toList();
        int residents = beds.isEmpty() ? 1 : Math.max(1, jdbc.sql("""
                SELECT count(*) FROM asg_allocation
                WHERE term_id = :term AND status = 'ACTIVE' AND resident_at IS NOT NULL AND bed_id IN (:beds)
                """).param("term", t.termId()).param("beds", beds).query(Integer.class).single());
        List<Long> stayIds = stays.allocationsOfStay(t.allocationId());
        Billing.Settlement s;
        try {
            s = billing.estimateCheckOut(new Billing.SettlementRequest(t.termId(), t.studentId(), t.allocationId(),
                    stayIds, t.roomId(), t.roomCode(), t.buildingId(), electricity, water, damage, residents));
        } catch (ApiException e) {
            s = billing.estimateCheckOut(new Billing.SettlementRequest(t.termId(), t.studentId(), t.allocationId(),
                    stayIds, t.roomId(), t.roomCode(), t.buildingId(), null, null, damage, residents));
        }
        return new SettlementPreview(s.held(), s.periodLabel(), s.share(), s.unpaid(), s.damage(), s.refund());
    }

    Map<Long, Saved> saved(long checkOutId) {
        Map<Long, Saved> result = new HashMap<>();
        jdbc.sql("SELECT * FROM asg_check_out_damage WHERE check_out_id = :c").param("c", checkOutId)
                .query((rs, i) -> new Saved(rs.getLong("furniture_item_id"), rs.getString("condition"),
                        rs.getString("baseline_condition"), rs.getLong("amount"), rs.getObject("unit_price", Long.class),
                        rs.getObject("percent", Integer.class), rs.getString("source"), rs.getString("note"),
                        rs.getString("override_reason"), rs.getString("manager_review"), rs.getString("review_note"),
                        rs.getObject("shared_with", Integer.class), rs.getObject("full_amount", Long.class)))
                .list().forEach(s -> result.put(s.itemId(), s));
        return result;
    }

    Target target(String allocationId, boolean lock) {
        long id;
        try {
            id = Long.parseLong(allocationId == null ? "" : allocationId.trim());
        } catch (NumberFormatException e) {
            throw ApiException.notFound("This Allocation does not exist.");
        }
        if (lock) {
            jdbc.sql("SELECT id FROM asg_allocation WHERE id = :id FOR UPDATE").param("id", id).query(Long.class)
                    .optional();
        }
        Target t = targetOf(id);
        blockScope.check(t.buildingId());
        return t;
    }

    Target targetOf(long id) {
        record Raw(long id, long termId, long studentId, long bedId, Instant residentAt, String status) {
        }
        Raw raw = jdbc.sql("""
                SELECT a.id, a.term_id, a.student_id, a.bed_id, a.resident_at, c.status
                FROM asg_allocation a LEFT JOIN asg_check_out c ON c.allocation_id = a.id WHERE a.id = :id
                """).param("id", id).query((rs, i) -> new Raw(rs.getLong("id"), rs.getLong("term_id"),
                        rs.getLong("student_id"), rs.getLong("bed_id"), HandoverCore.instant(rs, "resident_at"),
                        rs.getString("status")))
                .optional().orElseThrow(() -> ApiException.notFound("This Allocation does not exist."));
        Inventory.BedSlot bed = inventory.beds(raw.termId(), List.of(raw.bedId())).get(raw.bedId());
        if (bed == null) {
            throw ApiException.notFound("This Allocation does not exist.");
        }
        return new Target(raw.id(), raw.termId(), raw.studentId(), raw.bedId(), bed.roomId(), bed.roomCode(),
                bed.bedLabel(), bed.buildingId(), raw.residentAt(), raw.status());
    }
}
