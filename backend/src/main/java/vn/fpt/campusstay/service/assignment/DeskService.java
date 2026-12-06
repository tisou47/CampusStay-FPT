package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.event.CheckOutCompleted;
import vn.fpt.campusstay.event.FurnitureDamaged;
import vn.fpt.campusstay.event.ResidentLeftRoom;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.security.BlockSelection;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.setting.Catalog;
import vn.fpt.campusstay.service.setting.Lookups;
import vn.fpt.campusstay.service.setting.TermCatalog;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.dto.PageQuery;
import vn.fpt.campusstay.service.assignment.DeskStore.OutRecord;
import vn.fpt.campusstay.service.assignment.DeskStore.Placed;

/**
 * The Check-in and Check-out desk. Since phase 5 the desk check-in only records the hand-over (D-19): residence
 * comes with the door code ({@link DoorCodeRelease}); a student whose Room has no code yet becomes a resident here.
 * Check-in needs the Balance (with its Utility Deposit) paid and today inside the Term's check-in window or an
 * approved late check-in. Check-out (every resident, with or without the desk check-in) records the final meter
 * reading and the Room's condition; Billing settles the Utility Deposit and the refund goes to its approver; a
 * terminated stay closes its termination. Allocations are addressed by id, never by student code (B-01).
 */
@Service
public class DeskService {

    // ---------------------------------------------------------------- check-in records

    /** A student of the desk's side lists; {@code studentCode} opens them at the desk. */
    public record Recent(String name, String studentCode, String bed, Instant at, String handoverId,
            String handoverStatus, String handoverComparison, boolean doorCodeReleased, Instant utilityFrom) {
    }

    /**
     * {@code expected} = every Allocation of the Term in the Blocks (not only today's arrivals). {@code window} is
     * {@code UPCOMING} before {@code checkInStart}, {@code OPEN} through {@code checkInEnd}, then {@code CLOSED}
     * (late check-ins are still recorded); null when the Term has no check-in days.
     */
    public record Today(LocalDate date, String block, long expected, long checkedIn, long waiting, long blocked,
            List<Recent> recent, String termId, String termName, LocalDate checkInStart, LocalDate checkInEnd,
            String window, List<Recent> waitingList, List<Recent> blockedList, long inProgress,
            List<Recent> inProgressList, List<Recent> checkedInList) {
    }

    /** {@code hint}: what to do while the check is not passed (null when nothing to add). */
    public record Check(String label, boolean passed, String hint) {

        public Check(String label, boolean passed) {
            this(label, passed, null);
        }
    }

    public record Owes(long balance, long utilityDeposit) {
    }

    /** {@code status}: ready, blocked, checked-in or not-allocated. */
    public record Person(String name, String studentCode, String room, String bed, String block, Integer floor,
            String status, List<Check> checks, Owes owes, Instant checkedInAt, List<String> handOverItems,
            String handoverId, String handoverStatus, String handoverComparison, String handoverSource,
            boolean doorCodeReleased, Instant doorCodeReleasedAt, Instant utilityFrom, BigDecimal electricity,
            BigDecimal water) {
    }

    public record Lookup(Person student) {
    }

    public record CheckedIn(Instant checkedInAt) {
    }

    // ---------------------------------------------------------------- check-out records

    /** @param overdue the Term's check-out date passed and the student has not checked out (spec §6.16) */
    /** @param declaredAt when the student submitted their check-out declaration (with the meter photos); null: not yet */
    public record CheckOutRow(String allocationId, String studentCode, String name, String room, String bed,
            String roomTypeName, String roomClassName, String reason, String status, Instant checkedOutAt,
            boolean overdue, Instant declaredAt) {
    }

    /** @param checkOutBy the day leavers of the Term must have checked out */
    public record CheckOutPage(LocalDate date, long pendingCount, List<String> reasons, List<CheckOutRow> items,
            long total, LocalDate checkOutBy, long overdueCount, Map<String, Long> statusCounts) {
    }

    /** Damage to one furniture item of the Room; {@code amount} VND. */
    public record Damage(String itemId, Long amount, String note) {
    }

    /**
     * A furniture item of the Room with the damage recorded for it (0 when none); {@code unitPrice} (VND, null when
     * not set) lets the desk price the damage from the condition level found: price × (100 % − the level's value).
     */
    public record DamageItem(String itemId, String assetCode, String type, String typeVi, Long unitPrice, long amount,
            String note) {
    }

    public record Reading(BigDecimal electricity, BigDecimal water) {
    }

    /** The Room's latest reading and date before check-out, shown to Staff as a reference note. */
    public record PreviousReading(BigDecimal electricity, BigDecimal water, LocalDate date) {
    }

    /**
     * @param freeKwh   free electricity per person taken off the share; null on a completed check-out (not kept)
     * @param shareFrom the Room's reading the final share starts from (the last closed month), null without one
     */
    public record SettlementView(long held, String periodLabel, long share, long unpaid, long damage, long refund,
            BigDecimal freeKwh, BigDecimal freeM3, PreviousReading shareFrom) {
    }

    public record HandoverReportItem(String itemId, String assetCode, String type, String typeVi, String bed,
            String condition, String note, boolean preExisting) {
    }

    public record HandoverReport(String id, String source, String status, Instant finalizedAt, Instant utilityFrom,
            BigDecimal electricity, BigDecimal water, String comparison, String comparisonNote,
            String staffName, Instant studentSubmittedAt, List<HandoverReportItem> items) {
    }

    public record CheckOutDetail(String allocationId, String studentCode, String name, String room, String bed,
            String roomTypeName, String roomClassName, String reason, String status, Instant checkedOutAt,
            Reading reading, PreviousReading previousReading, SettlementView settlement, String refundStatus,
            List<DamageItem> furniture, List<Inventory.ConditionLevel> conditions, HandoverReport handoverReport) {
    }

    /** @param damages per furniture item; when sent, the damage charge is their sum */
    public record CheckOutCommand(BigDecimal electricity, BigDecimal water, Boolean conditionGood, Boolean keyReturned,
            Long damageCharge, List<Damage> damages) {
    }

    public record CheckedOut(long refund, String refundStatus) {
    }

    // ---------------------------------------------------------------- final meter readings, Room by Room

    /** A Room with leavers waiting: the reading saved on their drafts (null when none yet) and its previous reading. */
    public record RoomReading(String room, int students, BigDecimal electricity, BigDecimal water,
            PreviousReading previousReading) {
    }

    public record RoomReadings(List<RoomReading> items) {
    }

    /** @param line the file's line (1 = the header), 0 when typed on the page */
    public record ReadingLine(int line, String room, BigDecimal electricity, BigDecimal water) {
    }

    public record ReadingProblem(int line, String room, String message) {
    }

    public record ReadingsSaved(int rooms, int students, List<ReadingProblem> problems) {
    }

    /**
     * The furniture recorded by condition for the check-out: whether any, the charge (lines a Manager reviews or
     * dropped left out), whether the student is present and agreed, and the items that got worse.
     */
    private record WorseItem(long itemId, String condition) {
    }

    private record FurnitureRecord(boolean recorded, long total, List<WorseItem> worse) {
    }

    private record Names(Map<Long, String> types, Map<Long, String> classes) {
    }

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final TermCatalog terms;
    private final Inventory inventory;
    private final Catalog catalog;
    private final Lookups lookups;
    private final UserDirectory users;
    private final Billing billing;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;
    private final TerminationService terminations;
    private final JdbcStays stays;
    private final Clock clock;
    private final CheckOutFurnitureService furnitureCharges;
    private final DeskStore store;
    private final NextTermBeds nextBeds;

    public DeskService(JdbcClient jdbc, CurrentUser currentUser, BlockScope blockScope, TermCatalog terms,
            Inventory inventory, Catalog catalog, Lookups lookups, UserDirectory users, Billing billing, AuditLog audit,
            ApplicationEventPublisher events, TerminationService terminations, JdbcStays stays, Clock clock,
            CheckOutFurnitureService furnitureCharges, DeskStore store) {
        this.jdbc = jdbc;
        this.nextBeds = new NextTermBeds(jdbc, inventory);
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.terms = terms;
        this.inventory = inventory;
        this.catalog = catalog;
        this.lookups = lookups;
        this.users = users;
        this.billing = billing;
        this.audit = audit;
        this.events = events;
        this.terminations = terminations;
        this.stays = stays;
        this.clock = clock;
        this.furnitureCharges = furnitureCharges;
        this.store = store;
    }

    // ---------------------------------------------------------------- check-out

    @Transactional(readOnly = true)
    public CheckOutPage checkOutList(Long termId, String block, String q, String reason, String status, PageQuery page) {
        currentUser.require(Permission.DESK);
        BlockSelection scope = blockScope.resolve(block);
        TermSummary term = store.term(termId);
        // Continuing residents keep living here in the next Term: they leave the list unless a check-out started.
        Set<Long> continuing = Set.copyOf(jdbc.sql("""
                SELECT student_id FROM asg_allocation
                WHERE status = 'ACTIVE' AND renewal IS NOT NULL AND term_id <> :t
                """).param("t", term.id()).query(Long.class).list());
        List<Placed> rows = store.checkOutRows(term.id(), scope.ids(), null).stream()
                .filter(p -> p.outStatus() != null || !continuing.contains(p.alloc().studentId())).toList();
        Map<Long, UserDirectory.StudentProfile> students = users.studentProfiles(
                rows.stream().map(p -> p.alloc().studentId()).toList());
        Names names = names();
        Map<Long, Instant> declared = new HashMap<>();
        if (!rows.isEmpty()) {
            jdbc.sql("SELECT allocation_id, submitted_at FROM asg_check_out_declaration WHERE allocation_id IN (:ids)")
                    .param("ids", rows.stream().map(p -> p.alloc().id()).toList())
                    .query((rs, i) -> declared.put(rs.getLong(1), rs.getTimestamp(2).toInstant())).list();
        }
        long pending = rows.stream().filter(p -> !"COMPLETED".equals(p.outStatus())).count();
        LocalDate checkOutBy = checkOutBy(term);
        boolean late = store.today().isAfter(checkOutBy);
        String needle = q == null || q.isBlank() ? null : DeskStore.fold(q.trim());
        String reasonCode = reason == null || reason.isBlank() ? null
                : lookups.find("CHECK_OUT_REASON", reason.trim())
                        .orElseThrow(() -> FieldErrors.single("reason", "Choose a reason from the list.")).code();
        Comparator<CheckOutRow> byNaturalRoom = Comparator
                .comparing((CheckOutRow r) -> r.status().equals("Checked out"))
                .thenComparing((CheckOutRow r) -> !r.overdue())
                .thenComparing((CheckOutRow r) -> r.room().replaceAll("\\d+", ""))
                .thenComparingLong(r -> Long.parseLong("0" + r.room().replaceAll("\\D+", "")))
                .thenComparing(CheckOutRow::room)
                .thenComparing(CheckOutRow::bed)
                .thenComparing(CheckOutRow::studentCode, Comparator.nullsLast(Comparator.naturalOrder()));
        List<CheckOutRow> filtered = rows.stream()
                .filter(p -> reasonCode == null
                        || reasonCode.equals(p.reason() == null ? DeskStore.DEFAULT_REASON : p.reason()))
                .map(p -> row(p, students.get(p.alloc().studentId()), names, late, declared.get(p.alloc().id())))
                .filter(r -> needle == null || DeskStore.fold(r.name()).contains(needle) || DeskStore.fold(r.studentCode()).contains(needle)
                        || DeskStore.fold(r.room()).contains(needle))
                .sorted(byNaturalRoom)
                .toList();
        Map<String, Long> statusCounts = new LinkedHashMap<>();
        statusCounts.put("All", (long) filtered.size());
        statusCounts.put("Pending", filtered.stream().filter(r -> "Pending".equals(r.status())).count());
        statusCounts.put("Declared", filtered.stream().filter(r -> "Pending".equals(r.status()) && r.declaredAt() != null).count());
        statusCounts.put("Checked out", filtered.stream().filter(r -> "Checked out".equals(r.status())).count());
        statusCounts.put("Overdue", filtered.stream().filter(CheckOutRow::overdue).count());
        String state = status == null || status.isBlank() ? "ALL" : status.trim().toUpperCase(Locale.ROOT);
        List<CheckOutRow> items = switch (state) {
            case "PENDING" -> filtered.stream().filter(r -> "Pending".equals(r.status())).toList();
            case "DECLARED" -> filtered.stream().filter(r -> "Pending".equals(r.status()) && r.declaredAt() != null).toList();
            case "CHECKED OUT", "CHECKED_OUT" -> filtered.stream().filter(r -> "Checked out".equals(r.status())).toList();
            case "OVERDUE" -> filtered.stream().filter(CheckOutRow::overdue).toList();
            default -> filtered;
        };
        return new CheckOutPage(store.today(), pending,
                lookups.list("CHECK_OUT_REASON").stream().map(Lookups.Lookup::label).toList(),
                items.stream().skip(page.offset()).limit(page.limit()).toList(), items.size(), checkOutBy,
                filtered.stream().filter(CheckOutRow::overdue).count(), statusCounts);
    }

    @Transactional(readOnly = true)
    public CheckOutDetail checkOutDetail(String allocationId) {
        return checkOutDetail(allocationId, null, null);
    }

    /**
     * The check-out of an Allocation; with both readings given (typed at the desk, not saved yet) its settlement is
     * estimated from them, so the desk sees the final Utility share before saving.
     */
    @Transactional(readOnly = true)
    public CheckOutDetail checkOutDetail(String allocationId, BigDecimal electricity, BigDecimal water) {
        currentUser.require(Permission.DESK);
        Placed p = checkOutTarget(allocationId, false);
        OutRecord record = store.outRecord(p.alloc().id()).orElse(null);
        CheckOutRow row = row(p, users.studentProfile(p.alloc().studentId()).orElse(null), names(),
                store.today().isAfter(checkOutBy(store.term(p.alloc().termId()))),
                jdbc.sql("SELECT submitted_at FROM asg_check_out_declaration WHERE allocation_id = :a")
                        .param("a", p.alloc().id()).query(java.sql.Timestamp.class).optional()
                        .map(java.sql.Timestamp::toInstant).orElse(null));
        Reading reading = electricity != null && water != null ? new Reading(electricity, water)
                : record == null || record.electricity() == null ? null
                : new Reading(record.electricity(), record.water());
        SettlementView settlement;
        String refundStatus = null;
        if (record != null && "COMPLETED".equals(record.status())) {
            settlement = new SettlementView(nz(record.held()), record.period(), nz(record.share()), nz(record.unpaid()),
                    nz(record.damage()), nz(record.settled()), null, null,
                    billing.checkOutShareStart(p.bed().roomId(), p.alloc().id()).map(DeskService::previous).orElse(null));
            refundStatus = billing.checkOutRefundStatus(p.alloc().id()).orElse("None");
        } else {
            long damage = record == null ? 0 : nz(record.damage());
            Billing.Settlement s;
            try {
                s = billing.estimateCheckOut(request(p, reading, damage, nextBeds.movingTo(p.alloc().id()).isPresent()));
            } catch (ApiException e) {
                s = billing.estimateCheckOut(request(p, null, damage, nextBeds.movingTo(p.alloc().id()).isPresent())); // a draft reading below the last one
            }
            settlement = view(s);
        }
        Map<Long, Damage> damages = new HashMap<>();
        if (record != null) {
            jdbc.sql("""
                    SELECT d.furniture_item_id, d.amount, d.note FROM asg_check_out_damage d
                    JOIN asg_check_out c ON c.id = d.check_out_id WHERE c.allocation_id = :a
                    """).param("a", p.alloc().id())
                    .query((rs, i) -> Map.entry(rs.getLong("furniture_item_id"), new Damage(null, rs.getLong("amount"),
                            rs.getString("note")))).list()
                    .forEach(e -> damages.put(e.getKey(), e.getValue()));
        }
        List<DamageItem> furniture = inventory.furnitureOf(p.bed().roomId()).stream().map(f -> {
            Damage d = damages.get(f.id());
            return new DamageItem(String.valueOf(f.id()), f.assetCode(), f.type(), f.typeVi(), f.unitPrice(),
                    d == null ? 0 : d.amount(),
                    d == null ? null : d.note());
        }).toList();
        HandoverReport handoverReport = handoverReport(p.alloc().id(), p.bed().roomId());
        // A finished check-out compares with the reading before its own cut, not with that cut.
        PreviousReading previousReading = billing.readingBeforeCheckOut(p.bed().roomId(), p.alloc().id())
                .map(DeskService::previous)
                .orElseGet(() -> handoverReport != null && handoverReport.electricity() != null
                        && handoverReport.water() != null
                        ? new PreviousReading(handoverReport.electricity(), handoverReport.water(),
                                LocalDate.ofInstant(handoverReport.utilityFrom() != null
                                        ? handoverReport.utilityFrom()
                                        : handoverReport.finalizedAt(), TimeConfig.CAMPUS_ZONE))
                        : null);
        return new CheckOutDetail(row.allocationId(), row.studentCode(), row.name(), row.room(), row.bed(),
                row.roomTypeName(), row.roomClassName(), row.reason(), row.status(), row.checkedOutAt(), reading,
                previousReading, settlement, refundStatus, furniture, inventory.conditionLevels(), handoverReport);
    }

    private HandoverReport handoverReport(long allocationId, long roomId) {
        record HoRow(long id, String source, String status, Instant finalizedAt, Instant utilityFrom,
                BigDecimal electricity, BigDecimal water, String comparison, String comparisonNote,
                Long staffId, Instant submittedAt) {
        }
        HoRow ho = jdbc.sql("""
                SELECT id, source, status, finalized_at, utility_from,
                       coalesce(verified_electricity, electricity, baseline_electricity) AS electricity,
                       coalesce(verified_water, water, baseline_water) AS water,
                       comparison, comparison_note, verify_requested_by, submitted_at
                FROM asg_handover
                WHERE allocation_id = :a AND status = 'FINAL'
                ORDER BY id DESC LIMIT 1
                """).param("a", allocationId)
                .query((rs, i) -> new HoRow(rs.getLong("id"), rs.getString("source"), rs.getString("status"),
                        DeskStore.instant(rs, "finalized_at"), DeskStore.instant(rs, "utility_from"),
                        rs.getBigDecimal("electricity"), rs.getBigDecimal("water"),
                        rs.getString("comparison"), rs.getString("comparison_note"),
                        rs.getObject("verify_requested_by", Long.class), DeskStore.instant(rs, "submitted_at")))
                .optional().orElse(null);
        if (ho == null) {
            return null;
        }
        String staffName = ho.staffId() == null ? null : users.displayNames(List.of(ho.staffId())).get(ho.staffId());
        Map<Long, Inventory.FurnitureLine> byId = new HashMap<>();
        inventory.furnitureLines(roomId).forEach(l -> byId.put(l.id(), l));
        List<HandoverReportItem> items = jdbc.sql("""
                SELECT furniture_item_id, coalesce(verified_condition, condition, baseline_condition) AS cond,
                       note, pre_existing
                FROM asg_handover_item
                WHERE handover_id = :h
                ORDER BY furniture_item_id
                """).param("h", ho.id())
                .query((rs, i) -> {
                    long itemId = rs.getLong("furniture_item_id");
                    Inventory.FurnitureLine line = byId.get(itemId);
                    String rawCond = rs.getString("cond");
                    String cond = switch (rawCond == null ? "GOOD" : rawCond) {
                        case "WORN" -> "Worn";
                        case "DAMAGED" -> "Damaged";
                        case "MISSING" -> "Missing";
                        default -> "Good";
                    };
                    return new HandoverReportItem(String.valueOf(itemId),
                            line == null ? String.valueOf(itemId) : line.assetCode(),
                            line == null ? "Item" : line.type(),
                            line == null ? null : line.typeVi(),
                            line != null && line.personal() ? line.bedLabel() : null,
                            cond, rs.getString("note"), rs.getBoolean("pre_existing"));
                }).list();
        return new HandoverReport(HandoverCore.code(ho.id()), ho.source(), ho.status(), ho.finalizedAt(), ho.utilityFrom(),
                ho.electricity(), ho.water(), ho.comparison(), ho.comparisonNote(), staffName, ho.submittedAt(), items);
    }

    /** Staff check a student out on their behalf (one who did not submit their own declaration). */
    @Transactional
    public CheckedOut checkOut(String allocationId, CheckOutCommand cmd) {
        AuthenticatedUser user = currentUser.require(Permission.DESK);
        return complete(checkOutTarget(allocationId, true), cmd, user.userId());
    }

    /**
     * The student's own check-out ({@link MyCheckOut}): the Allocation is theirs, so no Block scope. Locks the
     * Allocation first, so a second submit sees the first one completed.
     */
    CheckedOut checkOutOwn(long allocationId, CheckOutCommand cmd, long studentId) {
        jdbc.sql("SELECT id FROM asg_allocation WHERE id = :id FOR UPDATE").param("id", allocationId)
                .query(Long.class).optional();
        Placed p = store.checkOutRows(null, null, allocationId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("You do not hold a Bed this Term."));
        return complete(p, cmd, studentId);
    }

    /** The student's Bed of a later Term, if any (a mover's lies in another Room). */
    Optional<NextTermBeds.Next> nextTermBed(long allocationId) {
        return nextBeds.of(allocationId);
    }

    /** Completes a check-out and settles it; the caller checked who may. */
    private CheckedOut complete(Placed p, CheckOutCommand cmd, long actorId) {
        if ("COMPLETED".equals(p.outStatus())) {
            throw ApiException.conflict("ALREADY_CHECKED_OUT", "This student has already checked out.");
        }
        FieldErrors errors = new FieldErrors();
        errors.check(cmd.electricity() != null, "electricity", "Enter the electricity reading.");
        errors.check(cmd.water() != null, "water", "Enter the water reading.");
        errors.check(cmd.conditionGood() != null, "conditionGood", "Say whether the Room is in good condition.");
        // Rooms open with a door code (rotated when the student leaves, ResidentLeftRoom): there is no key to collect,
        // so keyReturned is no longer asked (left out = nothing to return, stored as true).
        Map<Long, Damage> damages = damages(cmd.damages(), p.bed().roomId(), errors);
        errors.throwIfAny();
        // The student is not asked to agree: Staff confirm after checking the Room, and the student is told.
        FurnitureRecord furniture = furnitureRecord(p.alloc().id());
        // Furniture recorded by condition (CheckOutFurnitureService) sets the charge; lines a Manager reviews wait.
        long damage = cmd.damages() != null
                ? damages.values().stream().mapToLong(Damage::amount).sum()
                : furniture.recorded() ? furniture.total()
                : cmd.damageCharge() == null ? 0 : cmd.damageCharge();
        Reading reading = new Reading(cmd.electricity(), cmd.water());
        // A mover (spec R4) leaves the old Room for a next-Term Bed in another one: damage only, the deposit stays.
        Optional<Long> movingTo = nextBeds.movingTo(p.alloc().id());
        Billing.SettlementRequest request = request(p, reading, damage, movingTo.isPresent());
        Instant now = Instant.now(clock);
        String reason = p.reason() == null ? DeskStore.DEFAULT_REASON : p.reason();

        Billing.SettledCheckOut settled = billing.settleCheckOut(request, actorId);
        upsert(p.alloc().id(), reason, "COMPLETED", cmd, damage, settled.settlement(),
                settled.refundId().isPresent() ? "PENDING" : "NONE", actorId, now);
        saveDamages(p.alloc().id(), cmd.damages() == null ? null : damages);
        String where = "Room " + p.bed().roomCode() + " · Bed " + p.bed().bedLabel();
        damages.forEach((itemId, d) -> events.publishEvent(new FurnitureDamaged(itemId,
                "Damaged at the check-out of " + where + (d.note() == null ? "" : ": " + d.note()), actorId)));
        if (cmd.damages() == null) {
            furniture.worse().forEach(w -> events.publishEvent(new FurnitureDamaged(w.itemId(), w.condition(),
                    "Condition " + w.condition() + " at the check-out of " + where, actorId)));
            // Shared items' damage split among the residents: the roommates' shares become their Invoices.
            if (furniture.recorded()) {
                furnitureCharges.chargeRoommates(p.alloc().id(), null);
            }
        }
        jdbc.sql("""
                UPDATE asg_allocation SET status = 'ENDED', ended_at = :now, end_reason = 'CHECK_OUT', moved_to = :to,
                       version = version + 1
                WHERE id = :id AND status = 'ACTIVE'
                """).param("now", Timestamp.from(now)).param("to", movingTo.orElse(null)).param("id", p.alloc().id())
                .update();
        if (p.alloc().residentAt() != null) {
            events.publishEvent(new ResidentLeftRoom(p.bed().roomId(), "CHECK_OUT"));
        }
        boolean terminated = terminations.checkedOut(p.alloc().id(), actorId);
        // A resident who leaves now does not continue: a Bed held for the next Term is released (a mover keeps it).
        if (movingTo.isEmpty()) {
            jdbc.sql("""
                    SELECT id FROM asg_allocation
                    WHERE student_id = :s AND status = 'ACTIVE' AND renewal IS NOT NULL AND id <> :id
                    """).param("s", p.alloc().studentId()).param("id", p.alloc().id()).query(Long.class).list()
                    .forEach(id -> stays.cancel(id, terminated ? "TERMINATED" : "END_OF_STAY"));
            stays.endIfLeft(p.alloc().studentId(), terminated);
        }
        long refund = settled.settlement().refund();
        Billing.Settlement s = settled.settlement();
        events.publishEvent(new CheckOutCompleted(p.alloc().studentId(), p.bed().roomCode(), refund,
                settled.refundId().isPresent(), s.held(), s.share(), s.unpaid(), s.damage()));
        audit.record("CHECKED_OUT", AuditLog.Tone.SUCCESS, "Allocation", p.alloc().id(),
                "Room " + p.bed().roomCode() + " · Bed " + p.bed().bedLabel(),
                Map.of("refund", refund, "damage", damage, "conditionGood", cmd.conditionGood()));
        return new CheckedOut(refund, settled.refundId().isPresent() ? "Pending" : "None");
    }

    /** The damages sent, by furniture item of the Room; an item may be listed once. */
    private Map<Long, Damage> damages(List<Damage> input, long roomId, FieldErrors errors) {
        Map<Long, Damage> damages = new LinkedHashMap<>();
        if (input == null) {
            return damages;
        }
        Set<Long> items = inventory.furnitureOf(roomId).stream().map(Inventory.RoomFurniture::id)
                .collect(Collectors.toSet());
        for (Damage d : input) {
            Long id = d == null ? null : parseId(d.itemId()).orElse(null);
            if (id == null || !items.contains(id) || damages.containsKey(id)) {
                errors.add("damages", "List each damaged item of this Room once.");
                return damages;
            }
            long amount = d.amount() == null ? 0 : d.amount();
            if (amount < 0 || amount > 1_000_000_000) {
                errors.add("damages", "Enter a damage amount of 0 or more.");
                return damages;
            }
            String note = d.note() == null || d.note().isBlank() ? null : d.note().trim();
            if (note != null && note.length() > 300) {
                errors.add("damages", "Keep each damage note under 300 characters.");
                return damages;
            }
            if (amount > 0 || note != null) {
                damages.put(id, new Damage(String.valueOf(id), amount, note));
            }
        }
        return damages;
    }

    private FurnitureRecord furnitureRecord(long allocationId) {
        record Raw(long item, long amount, String condition, String baseline, String review) {
        }
        List<Raw> lines = jdbc.sql("""
                SELECT d.furniture_item_id, d.amount, d.condition, d.baseline_condition, d.manager_review
                FROM asg_check_out_damage d JOIN asg_check_out c ON c.id = d.check_out_id
                WHERE c.allocation_id = :a AND d.condition IS NOT NULL
                """).param("a", allocationId)
                .query((rs, i) -> new Raw(rs.getLong("furniture_item_id"), rs.getLong("amount"),
                        rs.getString("condition"), rs.getString("baseline_condition"), rs.getString("manager_review")))
                .list();
        long total = lines.stream().filter(l -> l.review() == null || l.review().equals("KEPT"))
                .mapToLong(Raw::amount).sum();
        List<WorseItem> worse = lines.stream()
                .filter(l -> (l.condition().equals("WORN") || l.condition().equals("DAMAGED")
                        || l.condition().equals("MISSING")) && !l.condition().equals(l.baseline()))
                .map(l -> new WorseItem(l.item(), l.condition())).toList();
        return new FurnitureRecord(!lines.isEmpty(), total, worse);
    }

    /** Replaces the check-out's damage lines; null leaves them as they are (an older client). */
    private void saveDamages(long allocationId, Map<Long, Damage> damages) {
        if (damages == null) {
            return;
        }
        long checkOutId = jdbc.sql("SELECT id FROM asg_check_out WHERE allocation_id = :a").param("a", allocationId)
                .query(Long.class).single();
        jdbc.sql("DELETE FROM asg_check_out_damage WHERE check_out_id = :c").param("c", checkOutId).update();
        damages.forEach((itemId, d) -> jdbc.sql("""
                INSERT INTO asg_check_out_damage (check_out_id, furniture_item_id, amount, note)
                VALUES (:c, :item, :amount, :note)
                """).param("c", checkOutId).param("item", itemId).param("amount", d.amount()).param("note", d.note())
                .update());
    }

    /** The day leavers of the Term must have checked out: N's date in the next Term's renewal, else the day after the stay. */
    private LocalDate checkOutBy(TermSummary term) {
        return terms.renewals().stream().filter(r -> r.previousTermId() == term.id()).findFirst()
                .map(TermCatalog.Renewal::previousCheckOutBy).orElse(term.stayEnd().plusDays(1));
    }

    private void upsert(long allocationId, String reason, String status, CheckOutCommand cmd, long damage,
            Billing.Settlement s, String refundStatus, long by, Instant now) {
        boolean done = status.equals("COMPLETED");
        jdbc.sql("""
                INSERT INTO asg_check_out (allocation_id, reason, status, electricity, water, condition_good, key_returned,
                                           damage_charge, refund_amount, refund_status, completed_at, completed_by,
                                           deposit_held, utility_share, unpaid_utility, share_period, settled_amount,
                                           draft_by, updated_at)
                VALUES (:allocation, :reason, :status, :electricity, :water, :good, :key, :damage, :refundAmount,
                        :refundStatus, :completedAt, :completedBy, :held, :share, :unpaid, :period, :settled, :by, :now)
                ON CONFLICT (allocation_id) DO UPDATE SET
                    status = EXCLUDED.status, electricity = EXCLUDED.electricity, water = EXCLUDED.water,
                    condition_good = EXCLUDED.condition_good, key_returned = EXCLUDED.key_returned,
                    damage_charge = EXCLUDED.damage_charge, refund_amount = EXCLUDED.refund_amount,
                    refund_status = EXCLUDED.refund_status, completed_at = EXCLUDED.completed_at,
                    completed_by = EXCLUDED.completed_by, deposit_held = EXCLUDED.deposit_held,
                    utility_share = EXCLUDED.utility_share, unpaid_utility = EXCLUDED.unpaid_utility,
                    share_period = EXCLUDED.share_period, settled_amount = EXCLUDED.settled_amount,
                    draft_by = EXCLUDED.draft_by, updated_at = EXCLUDED.updated_at, version = asg_check_out.version + 1
                WHERE asg_check_out.status <> 'COMPLETED'
                """)
                .param("allocation", allocationId).param("reason", reason).param("status", status)
                .param("electricity", cmd.electricity()).param("water", cmd.water())
                .param("good", cmd.conditionGood()).param("key", cmd.keyReturned() == null || cmd.keyReturned()).param("damage", damage)
                .param("refundAmount", s == null ? null : Math.max(0, s.refund()))
                .param("refundStatus", refundStatus)
                .param("completedAt", done ? Timestamp.from(now) : null).param("completedBy", done ? by : null)
                .param("held", s == null ? null : s.held()).param("share", s == null ? null : s.share())
                .param("unpaid", s == null ? null : s.unpaid()).param("period", s == null ? null : s.periodLabel())
                .param("settled", s == null ? null : s.refund()).param("by", by)
                .param("now", Timestamp.from(now)).update();
    }

    private Billing.SettlementRequest request(Placed p, Reading reading, long damage, boolean mover) {
        return new Billing.SettlementRequest(p.alloc().termId(), p.alloc().studentId(), p.alloc().id(),
                stays.allocationsOfStay(p.alloc().id()), p.bed().roomId(), p.bed().roomCode(), p.bed().buildingId(),
                reading == null ? null : reading.electricity(), reading == null ? null : reading.water(), damage, mover);
    }

    /** A resident's or a checked-out Allocation in the user's scope. */
    private Placed checkOutTarget(String allocationId, boolean lock) {
        long id = parseId(allocationId).orElseThrow(() -> ApiException.notFound("This Allocation does not exist."));
        if (lock) {
            // Scope first, without a lock: Staff of another Block must not hold the row they get a 403 for (M7).
            store.checkOutRows(null, null, id).stream().findFirst().ifPresent(p -> blockScope.check(p.bed().buildingId()));
            // Lock before reading the check-out state: a second submit then sees the first one completed (BE-2ND-02).
            jdbc.sql("SELECT id FROM asg_allocation WHERE id = :id FOR UPDATE").param("id", id).query(Long.class)
                    .optional();
        }
        Optional<Placed> found = store.checkOutRows(null, null, id).stream().findFirst();
        if (found.isEmpty()) {
            record Pending(long bedId, long termId, String status, Instant residentAt) {
            }
            Pending pending = jdbc.sql("SELECT bed_id, term_id, status, resident_at FROM asg_allocation WHERE id = :id")
                    .param("id", id).query((rs, i) -> new Pending(rs.getLong("bed_id"), rs.getLong("term_id"),
                            rs.getString("status"), DeskStore.instant(rs, "resident_at")))
                    .optional().orElse(null);
            if (pending != null && "ACTIVE".equals(pending.status()) && pending.residentAt() == null) {
                Inventory.BedSlot bed = inventory.beds(pending.termId(), List.of(pending.bedId())).get(pending.bedId());
                if (bed != null && blockScope.resolve(null).ids().contains(bed.buildingId())) {
                    throw ApiException.badRequest("NOT_CHECKED_IN",
                            "This student has not checked in yet and cannot check out.");
                }
            }
            throw ApiException.notFound("This student does not live in the Room.");
        }
        Placed p = found.get();
        blockScope.check(p.bed().buildingId());
        return p;
    }

    private CheckOutRow row(Placed p, UserDirectory.StudentProfile student, Names names, boolean late,
            Instant declaredAt) {
        String reason = lookups.find("CHECK_OUT_REASON", p.reason() == null ? DeskStore.DEFAULT_REASON : p.reason())
                .map(Lookups.Lookup::label).orElse(p.reason());
        // Furniture recorded before the confirmation (a DRAFT record) is still waiting: no drafts are shown.
        String status = "COMPLETED".equals(p.outStatus()) ? "Checked out" : "Pending";
        return new CheckOutRow(String.valueOf(p.alloc().id()), student == null ? null : student.studentCode(),
                student == null ? null : student.name(), p.bed().roomCode(), p.bed().bedLabel(),
                names.types().get(p.bed().roomTypeId()), names.classes().get(p.bed().roomClassId()), reason, status,
                p.completedAt(), late && !"COMPLETED".equals(p.outStatus()), declaredAt);
    }

    private static SettlementView view(Billing.Settlement s) {
        return new SettlementView(s.held(), s.periodLabel(), s.share(), s.unpaid(), s.damage(), s.refund(), s.freeKwh(),
                s.freeM3(), s.shareFrom() == null ? null : previous(s.shareFrom()));
    }

    private static PreviousReading previous(Billing.MeterValue m) {
        return new PreviousReading(m.electricity(), m.water(), m.date());
    }

    private Names names() {
        return new Names(
                catalog.roomTypes().stream().collect(Collectors.toMap(Catalog.RoomTypeInfo::id, Catalog.RoomTypeInfo::name)),
                catalog.roomClasses().stream()
                        .collect(Collectors.toMap(Catalog.RoomClassInfo::id, Catalog.RoomClassInfo::name)));
    }

    private static Optional<Long> parseId(String value) {
        if (value == null || value.isBlank() || value.length() > 18 || !value.trim().chars().allMatch(Character::isDigit)) {
            return Optional.empty();
        }
        return Optional.of(Long.parseLong(value.trim()));
    }

    private static long nz(Long value) {
        return value == null ? 0 : value;
    }
}
