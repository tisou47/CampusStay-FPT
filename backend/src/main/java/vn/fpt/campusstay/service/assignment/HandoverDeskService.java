package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.common.file.FileLinks;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.dto.PageQuery;
import vn.fpt.campusstay.event.CheckInToAgree;
import vn.fpt.campusstay.event.CheckInVisit;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.setting.Parameters;

/**
 * Staff › Check-in › Inventories: the check-in inventories of the Blocks. Staff compare the student's answers with
 * the Room's record side by side, then either confirm the inventory or ask for a visit; in the visit they record
 * what they find and send it to the student, who agrees on the spot (the inventory becomes final). Staff may cancel
 * an inventory filed for the wrong Room, and accept a late report after the deadline.
 */
@Service
public class HandoverDeskService {

    /** @param comparison Matched, Minor difference or Major difference */
    public record Row(String id, String studentName, String studentCode, String room, String bed, String block,
            String status, String comparison, Instant openedAt, Instant dueAt, Instant submittedAt, Instant visitAt,
            boolean lateReport) {
    }

    public record Page(List<Row> items, long total, Map<String, Long> counts) {
    }

    public record Photo(String id, String url) {
    }

    /**
     * @param baseline       what the Room's record said; {@code baselineSource} Inspection, Inventory or Check-out
     * @param differs        the student's answer differs from the record as it stood when they filed
     * @param recordRequestCode the request report 1 opened on the item ({@code recordRequestStatus}), and
     *                        {@code recordRepairedAt} when it repaired the item;
     *                        {@code recordNow} report 1 today (Good once repaired), {@code recordAtFiling} when the
     *                        student filed, {@code recordAtFinal} when the inventory was made final (null before)
     * @param replacedBy     the spare (asset code) Staff brought from the Block store in the item's place, if any
     */
    public record Item(String itemId, String assetCode, String type, String typeVi, String bed, boolean personal,
            String baseline, String baselineSource, String baselineNote, List<Photo> baselinePhotos, String condition,
            String note, String verified, String verifiedNote, boolean differs, boolean preExisting,
            List<Photo> photos, String maintenanceCode, String maintenanceStatus, String maintenanceCondition,
            Instant maintenanceRepairedAt, String maintenanceAssigneeId, String maintenanceAssignee,
            String recordRequestCode, String recordRequestStatus, Instant recordRepairedAt, String recordAssigneeId,
            String recordAssignee, String recordNow, String recordAtFiling,
            String recordAtFinal, String finalCondition, String replacedBy) {
    }

    public record Meter(BigDecimal baseline, Instant baselineAt, BigDecimal student, BigDecimal verified) {
    }

    public record Detail(Row row, List<String> differences, Meter electricity, Meter water,
            List<Photo> baselineMeterPhotos, List<Photo> meterPhotos, List<Item> items, String studentComment,
            String confirmReason, String source, Instant finalizedAt, Instant utilityFrom, String lateNote,
            String cancelledReason, boolean sentToStudent, VisitWindow visitWindow, List<String> createdRequests,
            boolean metersFromReportOne, String baselineBy) {
    }

    /**
     * When a Room visit may be set (System parameters › Room handover): from {@code fromHour} to before
     * {@code toHour} on the campus clock, from now to {@code lastDay}; {@code suggestions} are the next free hours.
     */
    public record VisitWindow(int fromHour, int toHour, LocalDate lastDay, List<Instant> suggestions) {
    }

    public record VerifyItem(String itemId, String condition, String note) {
    }

    public record Verification(List<VerifyItem> items, BigDecimal electricity, BigDecimal water) {
    }

    private record Head(long id, long allocationId, long studentId, long bedId, long termId, String status,
            String comparison, Instant openedAt, Instant dueAt, Instant submittedAt, Instant visitAt, String lateNote,
            boolean lateAccepted, long total) {
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final HandoverCore core;
    private final Inventory inventory;
    private final UserDirectory users;
    private final FileLinks links;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;
    private final Clock clock;
    private final Parameters parameters;
    private final InspectionRecords inspections;

    public HandoverDeskService(JdbcClient jdbc, CurrentUser currentUser, BlockScope blockScope, HandoverCore core,
            Inventory inventory, UserDirectory users, FileLinks links, ApplicationEventPublisher events, AuditLog audit,
            Clock clock, Parameters parameters, InspectionRecords inspections) {
        this.parameters = parameters;
        this.inspections = inspections;
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.core = core;
        this.inventory = inventory;
        this.users = users;
        this.links = links;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * @param status     To review (Submitted, the default), Verifying, Draft, Final, Late report or All
     * @param comparison Matched, Minor or Major
     */
    @Transactional(readOnly = true)
    public Page list(String block, String status, String comparison, PageQuery page) {
        return list(block, status, comparison, null, null, page);
    }

    @Transactional(readOnly = true)
    public Page list(String block, String status, String comparison, String room, PageQuery page) {
        return list(block, status, comparison, room, null, page);
    }

    /**
     * {@code room}: a Room code ({@code A-301}) keeps that Room's inventories (Rooms and beds); {@code q}: a student
     * code or name, a Room or a report code ({@code HO-000123}), never logged.
     */
    @Transactional(readOnly = true)
    public Page list(String block, String status, String comparison, String room, String q, PageQuery page) {
        currentUser.require(Permission.DESK);
        Set<Long> buildings = blockScope.resolve(block).ids();
        Map<Long, Inventory.BedSlot> beds = new HashMap<>();
        buildings.forEach(b -> inventory.bedsOfBuilding(b).forEach(s -> beds.put(s.bedId(), s)));
        if (room != null && !room.isBlank()) {
            beds.values().removeIf(s -> !s.roomCode().equalsIgnoreCase(room.trim()));
        }
        Search search = search(q, beds);
        if (beds.isEmpty()) {
            return new Page(List.of(), 0, Map.of());
        }
        String state = status == null || status.isBlank() ? "SUBMITTED" : switch (status.trim().toLowerCase()) {
            case "verifying" -> "VERIFYING";
            case "draft" -> "DRAFT";
            case "final" -> "FINAL";
            case "late report" -> "LATE";
            case "all" -> "ALL";
            default -> "SUBMITTED";
        };
        String level = comparison == null ? null : switch (comparison.trim().toLowerCase()) {
            case "matched" -> "MATCHED";
            case "minor", "minor difference" -> "MINOR";
            case "major", "major difference" -> "MAJOR";
            default -> null;
        };
        List<Head> heads = jdbc.sql("""
                SELECT h.id, h.allocation_id, a.student_id, a.bed_id, a.term_id, h.status, h.comparison, h.opened_at,
                       h.due_at, h.submitted_at, h.visit_at, h.late_note,
                       EXISTS (SELECT 1 FROM asg_handover_item i WHERE i.handover_id = h.id AND i.pre_existing
                               AND h.late_submitted_at IS NOT NULL AND h.confirm_reason LIKE 'Late report%') AS late_ok,
                       count(*) OVER () AS total
                FROM asg_handover h JOIN asg_allocation a ON a.id = h.allocation_id
                WHERE a.bed_id IN (:beds) AND h.status <> 'CANCELLED'
                  AND (:state = 'ALL' OR (:state = 'LATE' AND h.late_note IS NOT NULL
                                            AND (h.confirm_reason IS NULL OR h.confirm_reason NOT LIKE 'Late report%'))
                       OR h.status = :state)
                  AND (CAST(:level AS VARCHAR) IS NULL OR h.comparison = :level)
                  AND (CAST(:any AS BOOLEAN) IS NULL OR h.id = :hid OR a.student_id IN (:students) OR a.bed_id IN (:qbeds))
                ORDER BY
                         -- Final inventories: the latest made final first (user request 03/12/2026).
                         CASE WHEN :state = 'FINAL' THEN coalesce(h.finalized_at, h.submitted_at, h.opened_at) END
                             DESC NULLS LAST,
                         CASE h.comparison WHEN 'MAJOR' THEN 0 WHEN 'MINOR' THEN 1 ELSE 2 END,
                         coalesce(h.submitted_at, h.opened_at), h.id
                LIMIT :limit OFFSET :offset
                """).param("beds", List.copyOf(beds.keySet())).param("state", state).param("level", level)
                .param("any", search == null ? null : Boolean.TRUE).param("hid", search == null ? -1L : search.handoverId())
                .param("students", search == null || search.students().isEmpty() ? List.of(-1L) : search.students())
                .param("qbeds", search == null || search.beds().isEmpty() ? List.of(-1L) : search.beds())
                .param("limit", page.limit()).param("offset", page.offset())
                .query((rs, i) -> new Head(rs.getLong("id"), rs.getLong("allocation_id"), rs.getLong("student_id"),
                        rs.getLong("bed_id"), rs.getLong("term_id"), rs.getString("status"), rs.getString("comparison"),
                        HandoverCore.instant(rs, "opened_at"), HandoverCore.instant(rs, "due_at"),
                        HandoverCore.instant(rs, "submitted_at"), HandoverCore.instant(rs, "visit_at"),
                        rs.getString("late_note"), rs.getBoolean("late_ok"), rs.getLong("total")))
                .list();
        Map<String, Long> counts = new HashMap<>();
        jdbc.sql("""
                SELECT h.status, count(*) AS n FROM asg_handover h JOIN asg_allocation a ON a.id = h.allocation_id
                WHERE a.bed_id IN (:beds) AND h.status <> 'CANCELLED' GROUP BY h.status
                """).param("beds", List.copyOf(beds.keySet()))
                .query((rs, i) -> Map.entry(HandoverCore.STATUSES.get(rs.getString("status")), rs.getLong("n"))).list()
                .forEach(e -> counts.put(e.getKey(), e.getValue()));
        return new Page(rows(heads, beds), heads.isEmpty() ? 0 : heads.getFirst().total(), counts);
    }


    private record Search(long handoverId, List<Long> students, List<Long> beds) {
    }

    /** What a search text matches among the Blocks' inventories: a report code, Rooms, or students by code or name. */
    private Search search(String q, Map<Long, Inventory.BedSlot> beds) {
        if (q == null || q.isBlank()) {
            return null;
        }
        String needle = q.trim().toLowerCase(java.util.Locale.ROOT);
        long handoverId = -1;
        if (needle.matches("ho-?[0-9]+")) {
            handoverId = Long.parseLong(needle.replaceAll("[^0-9]", ""));
        }
        List<Long> rooms = beds.values().stream()
                .filter(b -> b.roomCode().toLowerCase(java.util.Locale.ROOT).contains(needle)
                        || b.roomCode().replace("-", "").toLowerCase(java.util.Locale.ROOT).contains(needle))
                .map(Inventory.BedSlot::bedId).toList();
        List<Long> people = jdbc.sql("""
                SELECT DISTINCT a.student_id FROM asg_handover h JOIN asg_allocation a ON a.id = h.allocation_id
                WHERE a.bed_id IN (:beds) AND h.status <> 'CANCELLED'
                """).param("beds", List.copyOf(beds.keySet())).query(Long.class).list();
        List<Long> students = users.students(people).values().stream()
                .filter(s -> s.studentCode() != null && s.studentCode().toLowerCase(java.util.Locale.ROOT).contains(needle)
                        || s.name() != null && s.name().toLowerCase(java.util.Locale.ROOT).contains(needle))
                .map(UserDirectory.Student::userId).toList();
        return new Search(handoverId, students, rooms);
    }
    @Transactional(readOnly = true)
    public Detail detail(String id) {
        currentUser.require(Permission.DESK);
        HandoverCore.Row h = find(id, false);
        return detail(h);
    }

    /**
     * The inventory is right as the student filed it (a Major difference needs a reason): it becomes final with the
     * student's answers and meters.
     */
    @Transactional
    public Detail confirm(String id, String reason) {
        AuthenticatedUser me = currentUser.require(Permission.DESK);
        HandoverCore.Row h = find(id, true);
        if (!h.status().equals("SUBMITTED")) {
            throw ApiException.conflict("NOT_TO_REVIEW", "Only a submitted inventory can be confirmed.");
        }
        // A major difference (an item Missing, too many items or a meter beyond the limit) is never confirmed from the
        // desk: Staff check the Room with the student.
        if ("MAJOR".equals(h.comparison())) {
            throw ApiException.conflict("MAJOR_NEEDS_VISIT",
                    "An inventory with a major difference is checked in the Room with the student: set a visit.");
        }
        String why = reason == null || reason.isBlank() ? null : reason.trim();
        if (why != null && why.length() > 500) {
            throw FieldErrors.single("reason", "Keep the reason under 500 characters.");
        }
        jdbc.sql("UPDATE asg_handover SET confirm_reason = :r, version = version + 1 WHERE id = :id")
                .param("r", why).param("id", h.id()).update();
        HandoverCore.Alloc a = core.allocation(h.allocationId()).orElseThrow();
        core.finalize(core.byId(h.id(), false).orElseThrow(), a, "STUDENT", me.userId(), Instant.now(clock));
        return detail(core.byId(h.id(), false).orElseThrow());
    }

    /**
     * Staff will check the Room with the student at {@code visitAt}: within the office hours and the days of
     * {@link #visitWindow()}. Nothing is recorded for Staff until they record what they find in the Room.
     */
    @Transactional
    public Detail requestVisit(String id, Instant visitAt) {
        AuthenticatedUser me = currentUser.require(Permission.DESK);
        HandoverCore.Row h = find(id, true);
        if (!h.status().equals("SUBMITTED")) {
            throw ApiException.conflict("NOT_TO_REVIEW", "Only a submitted inventory can be checked in the Room.");
        }
        Instant now = Instant.now(clock);
        VisitWindow window = visitWindow();
        if (visitAt == null) {
            throw FieldErrors.single("visitAt", "Choose when you come to the Room.");
        }
        ZonedDateTime at = visitAt.atZone(TimeConfig.CAMPUS_ZONE);
        if (visitAt.isBefore(now) || at.toLocalDate().isAfter(window.lastDay()) || at.getHour() < window.fromHour()
                || at.getHour() >= window.toHour()) {
            throw FieldErrors.single("visitAt", "Choose a time from " + window.fromHour() + ":00 to "
                    + window.toHour() + ":00, from now until " + DAY.format(window.lastDay()) + ".");
        }
        jdbc.sql("""
                UPDATE asg_handover SET status = 'VERIFYING', verify_requested_at = :now, verify_requested_by = :by,
                       visit_at = :visit, version = version + 1
                WHERE id = :id
                """).param("now", Timestamp.from(now)).param("by", me.userId())
                .param("visit", Timestamp.from(visitAt)).param("id", h.id()).update();
        // Nothing is copied into Staff's columns: they stay empty until Staff record what they find in the Room (an
        // item they leave out keeps the student's answer: readers take coalesce(verified, student)).
        HandoverCore.Alloc a = core.allocation(h.allocationId()).orElseThrow();
        audit.record("CHECK_IN_VISIT_REQUESTED", AuditLog.Tone.WARNING, "Check-in inventory", h.id(),
                HandoverCore.code(h.id()), null);
        events.publishEvent(new CheckInVisit(a.studentId(), roomCode(a), visitAt));
        return detail(core.byId(h.id(), false).orElseThrow());
    }

    /**
     * In the Room: what Staff found (items not sent keep the student's answer), saved and, with {@code send}, sent to
     * the student to agree on the app. With {@code finalizeOnSite} the student is with Staff in the Room and signs
     * there: the inventory is final at once (the Final report, kept until check-out), with no step on the app.
     */
    @Transactional
    public Detail saveVerification(String id, Verification v, boolean send) {
        return saveVerification(id, v, send, false);
    }

    @Transactional
    public Detail saveVerification(String id, Verification v, boolean send, boolean finalizeOnSite) {
        AuthenticatedUser me = currentUser.require(Permission.DESK);
        HandoverCore.Row h = find(id, true);
        if (!h.status().equals("VERIFYING")) {
            throw ApiException.conflict("NOT_VERIFYING", "Ask for a visit before recording what you find.");
        }
        Set<Long> items = new java.util.HashSet<>(core.items(h.id()).stream().map(HandoverCore.ItemRow::itemId).toList());
        for (VerifyItem item : v == null || v.items() == null ? List.<VerifyItem>of() : v.items()) {
            if (item == null) {
                continue;
            }
            long itemId = StudentHandoverService.parseItem(item.itemId());
            if (!items.contains(itemId)) {
                throw FieldErrors.single("items", "Record only the items of this inventory.");
            }
            String condition = StudentHandoverService.condition(item.condition());
            String note = item.note() == null || item.note().isBlank() ? null : item.note().trim();
            if (note != null && note.length() > 300) {
                throw FieldErrors.single("items", "Keep each note under 300 characters.");
            }
            jdbc.sql("""
                    UPDATE asg_handover_item SET verified_condition = coalesce(:c, verified_condition), verified_note = :n
                    WHERE handover_id = :h AND furniture_item_id = :i
                    """).param("c", condition).param("n", note).param("h", h.id()).param("i", itemId).update();
        }
        // Meters taken from report 1 are not re-read in the Room: readings sent for such an inventory are ignored.
        if (v != null && (v.electricity() != null || v.water() != null) && !metersFromReportOne(h)) {
            FieldErrors errors = new FieldErrors();
            errors.check(v.electricity() == null || v.electricity().signum() >= 0, "electricity",
                    "Enter the electricity reading (kWh).");
            errors.check(v.water() == null || v.water().signum() >= 0, "water", "Enter the water reading (m³).");
            errors.throwIfAny();
            core.checkReadings(h, v.electricity(), v.water(), true);
            jdbc.sql("""
                    UPDATE asg_handover SET verified_electricity = coalesce(:e, verified_electricity),
                           verified_water = coalesce(:w, verified_water), version = version + 1
                    WHERE id = :id
                    """).param("e", v.electricity()).param("w", v.water()).param("id", h.id()).update();
        }
        if (finalizeOnSite) {
            // The student checked the Room with Staff and agrees in person: final now, checked in, nothing on the app.
            Instant now = Instant.now(clock);
            jdbc.sql("""
                    UPDATE asg_handover SET verified_at = coalesce(verified_at, :now), verified_by = coalesce(verified_by, :by)
                    WHERE id = :id
                    """).param("now", Timestamp.from(now)).param("by", me.userId()).param("id", h.id()).update();
            HandoverCore.Alloc a = core.allocation(h.allocationId()).orElseThrow();
            audit.record("CHECK_IN_VERIFIED", AuditLog.Tone.SUCCESS, "Check-in inventory", h.id(),
                    HandoverCore.code(h.id()), Map.of("finalizedOnSite", true));
            core.finalize(core.byId(h.id(), false).orElseThrow(), a, "VERIFIED", me.userId(), now);
        } else {
            // Report 3 opens its Maintenance Requests once it is confirmed (the student agrees, or on site), not when
            // Staff save or send what they found (user decision 03/12/2026): HandoverCore.finalize.
            if (send) {
                jdbc.sql("UPDATE asg_handover SET verified_at = :now, verified_by = :by WHERE id = :id")
                        .param("now", Timestamp.from(Instant.now(clock))).param("by", me.userId()).param("id", h.id()).update();
                HandoverCore.Alloc a = core.allocation(h.allocationId()).orElseThrow();
                audit.record("CHECK_IN_VERIFIED", AuditLog.Tone.INFO, "Check-in inventory", h.id(), HandoverCore.code(h.id()),
                        null);
                events.publishEvent(new CheckInToAgree(a.studentId(), roomCode(a)));
            }
        }
        return detail(core.byId(h.id(), false).orElseThrow());
    }

    /** Filed for the wrong Room or by mistake: cancelled (the student may start again). */
    @Transactional
    public void cancel(String id, String reason) {
        currentUser.require(Permission.DESK);
        HandoverCore.Row h = find(id, true);
        if (h.status().equals("FINAL") || h.status().equals("CANCELLED")) {
            throw ApiException.conflict("INVENTORY_FINAL", "A final inventory cannot be cancelled.");
        }
        String why = reason == null ? "" : reason.trim();
        if (why.isEmpty() || why.length() > 300) {
            throw FieldErrors.single("reason", "Write why the inventory is cancelled (at most 300 characters).");
        }
        jdbc.sql("UPDATE asg_handover SET status = 'CANCELLED', cancelled_reason = :r, version = version + 1 WHERE id = :id")
                .param("r", why).param("id", h.id()).update();
        audit.record("CHECK_IN_INVENTORY_CANCELLED", AuditLog.Tone.WARNING, "Check-in inventory", h.id(),
                HandoverCore.code(h.id()), Map.of("reason", why));
    }

    /**
     * A late report after the deadline: Staff accept the items they agree were there before the student (marked as
     * such, never charged to them).
     */
    @Transactional
    public Detail acceptLate(String id, List<VerifyItem> items) {
        currentUser.require(Permission.DESK);
        HandoverCore.Row h = find(id, true);
        if (h.lateNote() == null) {
            throw ApiException.conflict("NO_LATE_REPORT", "The student sent no late report.");
        }
        Set<Long> mine = new java.util.HashSet<>(core.items(h.id()).stream().map(HandoverCore.ItemRow::itemId).toList());
        List<String> accepted = new ArrayList<>();
        String sourceTag = "check-in inventory " + HandoverCore.code(h.id());
        long actorId = currentUser.id();
        for (VerifyItem item : items == null ? List.<VerifyItem>of() : items) {
            long itemId = StudentHandoverService.parseItem(item.itemId());
            if (!mine.contains(itemId)) {
                throw FieldErrors.single("items", "Choose items of this inventory.");
            }
            String condition = StudentHandoverService.condition(item.condition());
            if (!"DAMAGED".equals(condition) && !"MISSING".equals(condition)) {
                throw FieldErrors.single("items", "Accept items as Damaged or Missing.");
            }
            jdbc.sql("""
                    UPDATE asg_handover_item SET verified_condition = :c, pre_existing = TRUE,
                           verified_note = 'Accepted from the late report'
                    WHERE handover_id = :h AND furniture_item_id = :i
                    """).param("c", condition).param("h", h.id()).param("i", itemId).update();
            events.publishEvent(new vn.fpt.campusstay.event.FurnitureFoundDamaged(h.roomId(), itemId, condition,
                    h.lateNote(), actorId, sourceTag));
            accepted.add(String.valueOf(itemId));
        }
        jdbc.sql("UPDATE asg_handover SET confirm_reason = :r, version = version + 1 WHERE id = :id")
                .param("r", "Late report reviewed (" + accepted.size() + " items accepted)").param("id", h.id()).update();
        audit.record("CHECK_IN_LATE_REVIEWED", AuditLog.Tone.INFO, "Check-in inventory", h.id(), HandoverCore.code(h.id()),
                Map.of("accepted", accepted));
        return detail(core.byId(h.id(), false).orElseThrow());
    }

    /**
     * A free item of the Block store that can replace an inventory item; {@code planned} = the store already set it
     * aside for this item (a Missing item of an inventory made final).
     */
    public record Spare(String id, String assetCode, String type, String typeVi, String condition, String note,
            String block, boolean planned) {
    }

    public record Spares(List<Spare> items) {
    }

    /** The spares of the item's type in the Room's Block store, the one set aside for it first, then Good ones. */
    @Transactional(readOnly = true)
    public Spares spares(String id, String itemId) {
        currentUser.require(Permission.DESK);
        HandoverCore.Row h = find(id, false);
        HandoverCore.ItemRow item = replaceable(h, itemId);
        Inventory.FurnitureLine line = itemLine(h.roomId(), item.itemId());
        Long planned = plannedSpare(h.roomId(), line.assetCode());
        List<Spare> free = new ArrayList<>();
        if (planned != null) {
            inventory.furnitureItems(List.of(planned)).stream().filter(l -> "IN_STORE".equals(l.status()))
                    .forEach(l -> free.add(new Spare(String.valueOf(l.id()), l.assetCode(), l.type(), l.typeVi(),
                            StudentHandoverService.label(l.condition()), null, null, true)));
        }
        inventory.spares(h.roomId(), line.typeId()).forEach(s -> free.add(new Spare(String.valueOf(s.id()),
                s.assetCode(), s.type(), s.typeVi(), StudentHandoverService.label(s.condition()), s.note(), s.block(),
                false)));
        return new Spares(free);
    }

    /**
     * Staff bring a spare from the Block store for an item the inventory found Missing or Damaged (user decision
     * 03/12/2026): the item gets its Maintenance Request (or keeps the open one), then the spare moves into the Room in
     * its place at once and the item goes to the store. The inventory keeps which spare replaced it.
     */
    @Transactional
    public Detail replaceFromStore(String id, String itemId, String spareId) {
        AuthenticatedUser me = currentUser.require(Permission.DESK);
        HandoverCore.Row h = find(id, true);
        HandoverCore.ItemRow item = replaceable(h, itemId);
        Inventory.FurnitureLine line = itemLine(h.roomId(), item.itemId());
        long spare;
        try {
            spare = Long.parseLong(spareId == null ? "" : spareId.trim());
        } catch (NumberFormatException e) {
            throw FieldErrors.single("spareId", "Choose a spare from the store.");
        }
        // The spare the store set aside for this item is free to take now.
        jdbc.sql("""
                UPDATE inv_furniture_move SET status = 'CANCELLED', closed_by = :by, closed_at = :now
                WHERE item_id = :spare AND to_room_id = :room AND status = 'PLANNED'
                """).param("by", me.userId()).param("now", Timestamp.from(Instant.now(clock))).param("spare", spare)
                .param("room", h.roomId()).update();
        Inventory.Spare chosen = inventory.spares(h.roomId(), line.typeId()).stream().filter(s -> s.id() == spare)
                .findFirst().orElseThrow(() -> ApiException.conflict("SPARE_NOT_AVAILABLE",
                        "This spare is no longer free in the Block store. Choose another one."));
        String condition = item.finalCondition();
        String sourceTag = "check-in inventory " + HandoverCore.code(h.id());
        String found = item.verifiedNote() != null ? item.verifiedNote() : item.note();
        String swap = "Replaced by " + chosen.assetCode() + " from the Block " + chosen.block() + " store";
        events.publishEvent(new vn.fpt.campusstay.event.FurnitureFoundDamaged(h.roomId(), item.itemId(), condition,
                found == null || found.isBlank() ? swap : found.trim() + " · " + swap, me.userId(), sourceTag, true,
                core.staffOf(me.userId())));
        String request = jdbc.sql("""
                SELECT code FROM mnt_request WHERE furniture_item_id = :item AND status NOT IN ('RESOLVED', 'CLOSED')
                ORDER BY id DESC LIMIT 1
                """).param("item", item.itemId()).query(String.class).optional().orElse(null);
        inventory.replaceFromStore(h.roomId(), item.itemId(), chosen.id(),
                "Check-in inventory " + HandoverCore.code(h.id()) + (request == null ? "" : " · " + request),
                me.userId());
        jdbc.sql("""
                UPDATE asg_handover_item SET spare_item_id = :spare, replaced_at = :now, replaced_by = :by
                WHERE handover_id = :h AND furniture_item_id = :i
                """).param("spare", chosen.id()).param("now", Timestamp.from(Instant.now(clock)))
                .param("by", me.userId()).param("h", h.id()).param("i", item.itemId()).update();
        audit.record("CHECK_IN_ITEM_REPLACED", AuditLog.Tone.INFO, "Check-in inventory", h.id(),
                HandoverCore.code(h.id()), Map.of("item", line.assetCode(), "spare", chosen.assetCode(),
                        "request", request == null ? "" : request));
        return detail(core.byId(h.id(), false).orElseThrow());
    }

    /** The inventory's item, found Missing or Damaged and not replaced yet. */
    private HandoverCore.ItemRow replaceable(HandoverCore.Row h, String itemId) {
        if (h.status().equals("CANCELLED") || h.status().equals("DRAFT")) {
            throw ApiException.conflict("NOT_REPLACEABLE", "The student has not filed this inventory yet.");
        }
        long id;
        try {
            id = StudentHandoverService.parseItem(itemId);
        } catch (RuntimeException e) {
            throw FieldErrors.single("itemId", "Choose an item of this inventory.");
        }
        HandoverCore.ItemRow item = core.items(h.id()).stream().filter(i -> i.itemId() == id).findFirst()
                .orElseThrow(() -> FieldErrors.single("itemId", "Choose an item of this inventory."));
        if (replacedBy(h.id()).containsKey(item.itemId())) {
            throw ApiException.conflict("ALREADY_REPLACED", "This item was already replaced from the store.");
        }
        String condition = item.finalCondition();
        if (!"MISSING".equals(condition) && !"DAMAGED".equals(condition)) {
            throw ApiException.conflict("NOT_REPLACEABLE", "Only a Missing or Damaged item is replaced from the store.");
        }
        return item;
    }

    private Inventory.FurnitureLine itemLine(long roomId, long itemId) {
        return inventory.furnitureLines(roomId).stream().filter(l -> l.id() == itemId).findFirst()
                .orElseThrow(() -> ApiException.conflict("NOT_REPLACEABLE", "This item is no longer in the Room."));
    }

    /** The spare the store set aside (a planned move) for the Room's item with this asset code. */
    private Long plannedSpare(long roomId, String assetCode) {
        return jdbc.sql("""
                SELECT item_id FROM inv_furniture_move
                WHERE to_room_id = :room AND status = 'PLANNED' AND reason LIKE :tag
                ORDER BY id DESC LIMIT 1
                """).param("room", roomId).param("tag", "%(" + assetCode + ")%").query(Long.class).optional()
                .orElse(null);
    }

    /** The inventory's items replaced from the store: item → the spare's asset code. */
    private Map<Long, String> replacedBy(long handoverId) {
        Map<Long, String> map = new HashMap<>();
        jdbc.sql("""
                SELECT i.furniture_item_id, f.asset_code FROM asg_handover_item i
                JOIN inv_furniture_item f ON f.id = i.spare_item_id
                WHERE i.handover_id = :h
                """).param("h", handoverId)
                .query((rs, n) -> Map.entry(rs.getLong(1), rs.getString(2))).list()
                .forEach(e -> map.put(e.getKey(), e.getValue()));
        return map;
    }

    // ---------------------------------------------------------------- helpers

    private HandoverCore.Row find(String id, boolean lock) {
        HandoverCore.Row h = HandoverCore.parseCode(id).flatMap(n -> core.byId(n, lock))
                .orElseThrow(() -> ApiException.notFound("This check-in inventory does not exist."));
        HandoverCore.Alloc a = core.allocation(h.allocationId()).orElseThrow();
        Inventory.BedSlot bed = inventory.beds(a.termId(), List.of(a.bedId())).get(a.bedId());
        if (bed == null) {
            throw ApiException.notFound("This check-in inventory does not exist.");
        }
        blockScope.check(bed.buildingId());
        return h;
    }

    private String roomCode(HandoverCore.Alloc a) {
        Inventory.BedSlot bed = inventory.beds(a.termId(), List.of(a.bedId())).get(a.bedId());
        return bed == null ? "" : bed.roomCode();
    }

    private List<Row> rows(List<Head> heads, Map<Long, Inventory.BedSlot> beds) {
        Map<Long, UserDirectory.StudentProfile> students = new HashMap<>();
        heads.forEach(h -> students.computeIfAbsent(h.studentId(), s -> users.studentProfile(s).orElse(null)));
        return heads.stream().map(h -> {
            Inventory.BedSlot bed = beds.get(h.bedId());
            UserDirectory.StudentProfile s = students.get(h.studentId());
            return new Row(HandoverCore.code(h.id()), s == null ? null : s.name(), s == null ? null : s.studentCode(),
                    bed == null ? null : bed.roomCode(), bed == null ? null : bed.bedLabel(),
                    bed == null ? null : "Block " + bed.block(), HandoverCore.STATUSES.get(h.status()),
                    h.comparison() == null ? null : HandoverCore.COMPARISONS.get(h.comparison()), h.openedAt(), h.dueAt(),
                    h.submittedAt(), h.visitAt(), h.lateNote() != null && !h.lateAccepted());
        }).toList();
    }

    private Detail detail(HandoverCore.Row h) {
        HandoverCore.Alloc a = core.allocation(h.allocationId()).orElseThrow();
        Inventory.BedSlot bed = inventory.beds(a.termId(), List.of(a.bedId())).get(a.bedId());
        Map<Long, Inventory.BedSlot> beds = bed == null ? Map.of() : Map.of(bed.bedId(), bed);
        Head head = new Head(h.id(), a.id(), a.studentId(), a.bedId(), a.termId(), h.status(), h.comparison(),
                h.openedAt(), h.dueAt(), h.submittedAt(), h.visitAt(), h.lateNote(),
                h.confirmReason() != null && h.confirmReason().startsWith("Late report"), 1);
        Row row = rows(List.of(head), beds).getFirst();
        Map<Long, Inventory.FurnitureLine> lines = new HashMap<>();
        inventory.furnitureLines(h.roomId()).forEach(l -> lines.put(l.id(), l));
        Map<Long, String> baseNotes = inspections.latestNotes(h.roomId());
        List<InspectionRecords.Photo> basePhotos = inspections.latestPhotos(h.roomId());
        List<HandoverCore.PhotoRow> photos = core.photos(h.id());
        List<HandoverCore.ItemRow> rawItems = core.items(h.id());
        // An item replaced from the store left the Room: the inventory still names it.
        List<Long> gone = rawItems.stream().map(HandoverCore.ItemRow::itemId).filter(i -> !lines.containsKey(i)).toList();
        inventory.furnitureItems(gone).forEach(l -> lines.put(l.id(), l));
        Map<Long, String> replaced = replacedBy(h.id());
        record MaintRow(long itemId, String code, String status, Instant repairedAt, int residents, Long assigneeId) {
        }
        // The Maintenance Request that answers each item Staff found Damaged, Missing or Worn: the one this inventory
        // opened (its description carries the inventory's code) or, when the item already had a request open (no
        // second one is opened, FurnitureFoundListener), that request: filed before the inventory was made final (or
        // now) and not closed before it was opened. A request filed later for another reason is not it.
        List<Long> foundItemIds = rawItems.stream().filter(i -> {
            String c = i.verified() != null ? i.verified() : i.finalCondition();
            return "DAMAGED".equals(c) || "MISSING".equals(c) || "WORN".equals(c);
        }).map(HandoverCore.ItemRow::itemId).toList();
        String tag = "%check-in inventory " + HandoverCore.code(h.id()) + "%";
        Map<Long, MaintRow> maintByItem = new HashMap<>();
        if (!foundItemIds.isEmpty()) {
            Instant until = h.finalizedAt() != null ? h.finalizedAt() : Instant.now(clock);
            jdbc.sql("""
                    SELECT DISTINCT ON (r.furniture_item_id) r.furniture_item_id, r.code, r.status, r.assignee_id,
                           coalesce(r.closed_at, r.resolved_at) AS repaired_at,
                           (SELECT count(*) FROM asg_allocation a
                            JOIN inv_bed b ON b.id = a.bed_id
                            WHERE b.room_id = r.room_id AND a.status = 'ACTIVE' AND a.resident_at IS NOT NULL) AS residents
                    FROM mnt_request r
                    WHERE r.room_id = :room AND r.furniture_item_id IN (:items)
                      AND (r.description LIKE :tag
                           OR (r.reported_at <= :until
                               AND (r.status NOT IN ('RESOLVED', 'CLOSED')
                                    OR coalesce(r.closed_at, r.resolved_at) >= :since)))
                    ORDER BY r.furniture_item_id, (r.description LIKE :tag) DESC,
                             (r.status NOT IN ('RESOLVED', 'CLOSED')) DESC, r.id DESC
                    """)
                    .param("room", h.roomId())
                    .param("items", foundItemIds)
                    .param("tag", tag)
                    .param("until", Timestamp.from(until))
                    .param("since", Timestamp.from(h.openedAt() != null ? h.openedAt() : Instant.EPOCH))
                    .query((rs, i) -> new MaintRow(rs.getLong("furniture_item_id"), rs.getString("code"),
                            rs.getString("status"),
                            rs.getTimestamp("repaired_at") == null ? null : rs.getTimestamp("repaired_at").toInstant(),
                            rs.getInt("residents"), rs.getObject("assignee_id", Long.class)))
                    .list().forEach(m -> maintByItem.put(m.itemId(), m));
        }
        // The request report 1 opened on each item it found Worn, Damaged or Missing (filed before the inventory
        // opened): the one that repaired it, else the latest one still open.
        record RecordRequest(long itemId, String code, String status, Long assigneeId) {
        }
        List<Long> recordItemIds = rawItems.stream()
                .filter(i -> i.repairCode() != null || "DAMAGED".equals(i.baseline()) || "MISSING".equals(i.baseline())
                        || "WORN".equals(i.baseline()))
                .map(HandoverCore.ItemRow::itemId).toList();
        Map<Long, RecordRequest> recordRequests = new HashMap<>();
        if (!recordItemIds.isEmpty() && h.openedAt() != null) {
            jdbc.sql("""
                    SELECT DISTINCT ON (r.furniture_item_id) r.furniture_item_id, r.code, r.status, r.assignee_id
                    FROM mnt_request r
                    WHERE r.room_id = :room AND r.furniture_item_id IN (:items) AND r.reported_at <= :opened
                      AND r.status <> 'CLOSED' -- resolved: waiting for the residents' confirmation, still report 1's
                    ORDER BY r.furniture_item_id, r.id DESC
                    """)
                    .param("room", h.roomId())
                    .param("items", recordItemIds)
                    .param("opened", Timestamp.from(h.openedAt()))
                    .query((rs, n) -> new RecordRequest(rs.getLong(1), rs.getString(2), rs.getString(3),
                            rs.getObject("assignee_id", Long.class)))
                    .list().forEach(r -> recordRequests.put(r.itemId(), r));
        }
        Set<String> repairCodes = rawItems.stream().map(HandoverCore.ItemRow::repairCode).filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        Map<String, Long> repairAssignees = new HashMap<>();
        if (!repairCodes.isEmpty()) {
            jdbc.sql("SELECT code, assignee_id FROM mnt_request WHERE code IN (:codes)")
                    .param("codes", repairCodes)
                    .query((rs, n) -> Map.entry(rs.getString("code"),
                            java.util.Optional.ofNullable(rs.getObject("assignee_id", Long.class))))
                    .list().forEach(e -> e.getValue().ifPresent(id -> repairAssignees.put(e.getKey(), id)));
        }
        Set<Long> allAssigneeIds = new java.util.HashSet<>();
        maintByItem.values().stream().map(MaintRow::assigneeId).filter(Objects::nonNull).forEach(allAssigneeIds::add);
        recordRequests.values().stream().map(RecordRequest::assigneeId).filter(Objects::nonNull).forEach(allAssigneeIds::add);
        allAssigneeIds.addAll(repairAssignees.values());
        Map<Long, String> assigneeNames = users.displayNames(allAssigneeIds);
        List<Item> items = rawItems.stream().map(i -> {
            Inventory.FurnitureLine line = lines.get(i.itemId());
            // Report 2 against the record as it stood when the student filed (a repair before → Good).
            String recordAtFiling = i.recordAt(h.submittedAt());
            boolean differs = recordAtFiling != null && i.condition() != null
                    && !HandoverComparison.same(i.condition(), recordAtFiling);
            String finalCond = StudentHandoverService.label(i.finalCondition());
            MaintRow m = maintByItem.get(i.itemId());
            boolean fromRecord = false;
            if (m == null && i.repairedBy(h.finalizedAt())) {
                // Final: the item counts Good because report 1's request repaired it; that request is its link.
                m = new MaintRow(i.itemId(), i.repairCode(), "CLOSED", i.repairedAt(), 0,
                        repairAssignees.get(i.repairCode()));
                fromRecord = true;
            }
            boolean mFixed = m != null && (fromRecord || "CLOSED".equals(m.status())
                    || ("RESOLVED".equals(m.status()) && m.residents() == 0));
            RecordRequest open = recordRequests.get(i.itemId());
            String recordCode = i.repairCode() != null ? i.repairCode() : open == null ? null : open.code();
            String recordStatus = i.repairCode() != null ? "Closed" : open == null ? null : statusLabel(open.status());
            Long recAssigneeId = i.repairCode() != null ? repairAssignees.get(i.repairCode())
                    : open == null ? null : open.assigneeId();
            String mStatusLabel = m == null ? null : statusLabel(m.status());
            String mCond = mFixed ? "Good" : finalCond;
            Instant mRepairedAt = mFixed ? m.repairedAt() : null;
            MaintRow mm = m;
            return new Item("furniture-" + i.itemId(), line == null ? null : line.assetCode(),
                    line == null ? null : line.type(), line == null ? null : line.typeVi(),
                    line == null ? null : line.bedLabel(), line != null && line.personal(),
                    StudentHandoverService.label(i.baseline()), i.baselineSource() == null ? null
                            : switch (i.baselineSource()) {
                                case "INSPECTION" -> "Inspection";
                                case "HANDOVER" -> "Inventory";
                                default -> "Check-out";
                            },
                    baseNotes.get(i.itemId()),
                    basePhotos.stream().filter(p -> Objects.equals(p.itemId(), i.itemId()))
                            .map(p -> new Photo(String.valueOf(p.id()), links.link(p.fileId()))).toList(),
                    StudentHandoverService.label(i.condition()), i.note(), StudentHandoverService.label(i.verified()),
                    i.verifiedNote(), differs, i.preExisting(),
                    photos.stream().filter(p -> Objects.equals(p.itemId(), i.itemId()))
                            .map(p -> new Photo(String.valueOf(p.id()), links.link(p.fileId()))).toList(),
                    mm == null ? null : mm.code(), mStatusLabel, mCond, mRepairedAt,
                    mm == null || mm.assigneeId() == null ? null : String.valueOf(mm.assigneeId()),
                    mm == null || mm.assigneeId() == null ? null : assigneeNames.get(mm.assigneeId()),
                    recordCode, recordStatus, i.repairedAt(),
                    recAssigneeId == null ? null : String.valueOf(recAssigneeId),
                    recAssigneeId == null ? null : assigneeNames.get(recAssigneeId),
                    StudentHandoverService.label(i.recordAt(null)),
                    StudentHandoverService.label(recordAtFiling),
                    h.finalizedAt() == null ? null : StudentHandoverService.label(i.recordAt(h.finalizedAt())),
                    finalCond, replaced.get(i.itemId()));
        }).toList();
        List<Photo> baselineMeterPhotos = basePhotos.stream().filter(p -> p.itemId() == null)
                .map(p -> new Photo(String.valueOf(p.id()), links.link(p.fileId()))).toList();
        List<Photo> meterPhotos = photos.stream().filter(p -> p.itemId() == null)
                .map(p -> new Photo(String.valueOf(p.id()), links.link(p.fileId()))).toList();
        List<String> differences = h.comparisonNote() == null ? List.of() : List.of(h.comparisonNote().split("\n"));
        // The requests the items show (one per item found Damaged, Missing or Worn) and any other request this
        // inventory opened, so the side panel and the table never disagree.
        List<String> createdRequests = java.util.stream.Stream.concat(
                        items.stream().map(Item::maintenanceCode).filter(Objects::nonNull),
                        jdbc.sql("SELECT code FROM mnt_request WHERE room_id = :room AND description LIKE :tag ORDER BY id")
                                .param("room", h.roomId()).param("tag", tag).query(String.class).list().stream())
                .distinct().sorted().toList();
        return new Detail(row, differences,
                new Meter(h.baselineElectricity(), h.baselineAt(), h.electricity(), h.verifiedElectricity()),
                new Meter(h.baselineWater(), h.baselineAt(), h.water(), h.verifiedWater()), baselineMeterPhotos,
                meterPhotos, items,
                h.studentComment(), h.confirmReason(), h.source() == null ? null : switch (h.source()) {
                    case "AUTO" -> "Deadline passed";
                    case "VERIFIED" -> "Checked in the Room";
                    default -> "As filed";
                }, h.finalizedAt(), h.utilityFrom(), h.lateNote(), h.cancelledReason(), h.verifiedAt() != null,
                h.status().equals("SUBMITTED") ? visitWindow() : null, createdRequests, metersFromReportOne(h),
                // Report 1: the Staff member who inspected the Room for the record (null without an inspection).
                inspections.inspectorAt(h.roomId(), h.baselineAt()).map(u -> users.displayNames(List.of(u)).get(u))
                        .orElse(null));
    }

    private static String statusLabel(String status) {
        return switch (status) {
            case "SUBMITTED" -> "Submitted";
            case "ASSIGNED" -> "Assigned";
            case "IN_PROGRESS" -> "In progress";
            case "RESOLVED" -> "Resolved";
            case "CLOSED" -> "Closed";
            default -> status;
        };
    }

    /** The office hours and days a Room visit may be set in, and the next free hours (every 2 hours). */
    VisitWindow visitWindow() {
        int from = Math.clamp(parameters.intValue("handover.visit_from_hour"), 1, 23);
        int to = Math.clamp(parameters.intValue("handover.visit_to_hour"), from + 1, 24);
        int days = Math.max(0, parameters.intValue("handover.visit_within_days"));
        ZonedDateTime now = Instant.now(clock).atZone(TimeConfig.CAMPUS_ZONE);
        LocalDate last = now.toLocalDate().plusDays(days);
        List<Instant> suggestions = new ArrayList<>();
        ZonedDateTime slot = now.truncatedTo(ChronoUnit.HOURS).plusHours(1);
        while (suggestions.size() < 4 && !slot.toLocalDate().isAfter(last)) {
            if (slot.getHour() >= from && slot.getHour() < to) {
                suggestions.add(slot.toInstant());
                slot = slot.plusHours(2);
            } else {
                slot = slot.plusHours(1);
            }
        }
        return new VisitWindow(from, to, last, suggestions);
    }

    private boolean metersFromReportOne(HandoverCore.Row h) {
        return core.allocation(h.allocationId()).map(a -> core.metersFromReportOne(h, a, Instant.now(clock)))
                .orElse(false);
    }
}
