package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.event.CheckInReportReminded;
import vn.fpt.campusstay.event.CheckOutCompleted;
import vn.fpt.campusstay.event.FurnitureDamaged;
import vn.fpt.campusstay.event.ResidentLeftRoom;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.service.auth.BlockDirectory;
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
import vn.fpt.campusstay.service.inventory.Buildings;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.common.file.SheetFile;
import vn.fpt.campusstay.common.file.XlsxFile;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.dto.PageQuery;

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
            String handoverStatus, String handoverComparison, boolean doorCodeReleased, Instant utilityFrom,
            String lateStatus, LocalDate lateDeadline, LocalDate lateRequestedFor, boolean unpaid,
            LocalDate lateArrivalOn) {
    }

    /**
     * {@code expected} = every Allocation of the Term in the Blocks (not only today's arrivals). {@code window} is
     * {@code UPCOMING} before {@code checkInStart}, {@code OPEN} through {@code checkInEnd}, then {@code CLOSED}
     * (late check-ins are still recorded); null when the Term has no check-in days.
     */
    public record Today(LocalDate date, String block, long expected, long checkedIn, long waiting, long blocked,
            List<Recent> recent, String termId, String termName, LocalDate checkInStart, LocalDate checkInEnd,
            String window, List<Recent> waitingList, List<Recent> blockedList, long inProgress,
            List<Recent> inProgressList, List<Recent> checkedInList, long lateCheckIn,
            List<Recent> lateCheckInList) {
    }

    /** How many students each side list of the check-in desk shows. */
    private static final int SIDE_LIST = 30;

    /** {@code hint}: what to do while the check is not passed (null when nothing to add). */
    public record Check(String label, boolean passed, String hint) {

        public Check(String label, boolean passed) {
            this(label, passed, null);
        }
    }

    public record Owes(long balance, long utilityDeposit) {
    }

    /**
     * {@code status}: ready, blocked, late (an approved late check-in whose arrival day has not come: the door code and
     * the check-in inventory wait for {@code lateArrivalOn}), checked-in or not-allocated.
     */
    public record Person(String name, String studentCode, String room, String bed, String block, Integer floor,
            String status, List<Check> checks, Owes owes, Instant checkedInAt, List<String> handOverItems,
            String handoverId, String handoverStatus, String handoverComparison, String handoverSource,
            boolean doorCodeReleased, Instant doorCodeReleasedAt, Instant utilityFrom, BigDecimal electricity,
            BigDecimal water, String lateStatus, LocalDate lateDeadline, LocalDate lateRequestedFor,
            String lateReason,
            LocalDate lateArrivalOn) {
    }

    public record Lookup(Person student) {
    }

    public record CheckedIn(Instant checkedInAt) {
    }

    // ---------------------------------------------------------------- check-out records

    /** @param overdue the Term's check-out date passed and the student has not checked out (spec §6.16) */
    public record CheckOutRow(String allocationId, String studentCode, String name, String room, String bed,
            String roomTypeName, String roomClassName, String reason, String status, Instant checkedOutAt,
            boolean overdue) {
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

    /** @param freeKwh free electricity per person taken off the share; null on a completed check-out (not kept) */
    public record SettlementView(long held, String periodLabel, long share, long unpaid, long damage, long refund,
            BigDecimal freeKwh, BigDecimal freeM3) {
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
            Long damageCharge, boolean draft, List<Damage> damages) {
    }

    public record CheckedOut(long refund, String refundStatus) {
    }

    // ---------------------------------------------------------------- internal rows

    private record Alloc(long id, long termId, long studentId, long bedId, String status, Instant checkedInAt,
            List<String> handOverItems, Instant residentAt, Instant codeReleasedAt, Instant utilityFrom) {
    }

    private record HandoverSummary(long id, long allocationId, String status, String source, String comparison,
            Instant openedAt, Instant submittedAt, Instant finalizedAt, Instant utilityFrom, BigDecimal electricity,
            BigDecimal water, Instant dueAt) {
    }

    private record LateInfo(long allocationId, String status, LocalDate requestedFor, LocalDate deadline,
            String reason, Instant arrivedAt) {

        /** The day the door code and the inventory open, while an approved late check-in still waits (V162). */
        Optional<LocalDate> heldUntil(LocalDate today) {
            if (!"APPROVED".equals(status) || arrivedAt != null || requestedFor == null) {
                return Optional.empty();
            }
            LocalDate day = deadline != null && deadline.isBefore(requestedFor) ? deadline : requestedFor;
            return day.isAfter(today) ? Optional.of(day) : Optional.empty();
        }
    }

    /** An Allocation with its Bed and, for check-out, its check-out record. */
    private record Placed(Alloc alloc, Inventory.BedSlot bed, String reason, String outStatus, Instant completedAt) {
    }

    private record OutRecord(String status, BigDecimal electricity, BigDecimal water, Long damage, Long held,
            Long share, Long unpaid, String period, Long settled) {
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter SHORT_DAY = DateTimeFormatter.ofPattern("dd/MM");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(TimeConfig.CAMPUS_ZONE);
    private static final String PASS_PREFIX = "CSTAY-PASS:";
    private static final String DEFAULT_REASON = "TERM_END";

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final BlockDirectory blocks;
    private final Buildings buildings;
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
    private final DoorCodeRelease doorCodes;

    private final CheckOutFurnitureService furnitureCharges;

    public DeskService(JdbcClient jdbc, CurrentUser currentUser, BlockScope blockScope, BlockDirectory blocks,
            Buildings buildings, TermCatalog terms, Inventory inventory, Catalog catalog, Lookups lookups,
            UserDirectory users, Billing billing, AuditLog audit, ApplicationEventPublisher events,
            TerminationService terminations, JdbcStays stays, Clock clock, DoorCodeRelease doorCodes,
            CheckOutFurnitureService furnitureCharges) {
        this.furnitureCharges = furnitureCharges;
        this.doorCodes = doorCodes;
        this.stays = stays;
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.blocks = blocks;
        this.buildings = buildings;
        this.terms = terms;
        this.inventory = inventory;
        this.catalog = catalog;
        this.lookups = lookups;
        this.users = users;
        this.billing = billing;
        this.audit = audit;
        this.events = events;
        this.terminations = terminations;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- check-in

    @Transactional(readOnly = true)
    public Today today(Long termId, String block) {
        currentUser.require(Permission.DESK);
        BlockSelection scope = blockScope.resolve(block);
        TermSummary term = term(termId);
        List<Placed> placed = active(term.id(), scope.ids());
        List<Long> allocIds = placed.stream().map(p -> p.alloc().id()).toList();
        Map<Long, Billing.CheckInDue> dues = billing.checkInDues(allocIds);
        Map<Long, HandoverSummary> handoverMap = handovers(allocIds);
        Map<Long, LateInfo> lateMap = lateInfos(allocIds);
        List<Placed> checkedInAll = placed.stream().filter(p -> p.alloc().checkedInAt() != null)
                .sorted(Comparator.comparing((Placed p) -> p.alloc().checkedInAt()).reversed()).toList();
        long checkedIn = checkedInAll.size();
        LocalDate today = today();
        Instant start = today.atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant();
        List<Placed> recentToday = checkedInAll.stream()
                .filter(p -> !p.alloc().checkedInAt().isBefore(start)).limit(8).toList();
        List<Placed> recent = recentToday.isEmpty() ? checkedInAll.stream().limit(8).toList() : recentToday;
        List<Placed> checkedInList = checkedInAll.stream().limit(SIDE_LIST).toList();
        // Not checked in yet: in room doing/awaiting inventory report, waiting at desk (paid), or blocked (still owing).
        Comparator<Placed> byBed = Comparator.comparing((Placed p) -> p.bed().code());
        List<Placed> inProgressAll = placed.stream()
                .filter(p -> p.alloc().checkedInAt() == null && !dues.containsKey(p.alloc().id())
                        && handoverMap.containsKey(p.alloc().id()))
                .sorted(byBed).toList();
        List<Placed> inProgressList = inProgressAll.stream().limit(SIDE_LIST).toList();
        List<Placed> waitingAll = placed.stream()
                .filter(p -> p.alloc().checkedInAt() == null && !dues.containsKey(p.alloc().id())
                        && !handoverMap.containsKey(p.alloc().id()) && p.alloc().codeReleasedAt() == null)
                .sorted(byBed).toList();
        List<Placed> waitingList = waitingAll.stream().limit(SIDE_LIST).toList();
        List<Placed> blockedAll = placed.stream()
                .filter(p -> p.alloc().checkedInAt() == null && dues.containsKey(p.alloc().id()))
                .sorted(byBed).toList();
        List<Placed> blockedList = blockedAll.stream().limit(SIDE_LIST).toList();
        List<Placed> lateAll = placed.stream()
                .filter(p -> lateMap.containsKey(p.alloc().id()))
                .sorted(byBed).toList();
        List<Placed> lateList = lateAll.stream().limit(SIDE_LIST).toList();
        Map<Long, UserDirectory.Student> students = users.students(java.util.stream.Stream
                .of(recent, checkedInList, inProgressList, waitingList, blockedList, lateList)
                .flatMap(List::stream).map(p -> p.alloc().studentId()).distinct().toList());
        java.util.function.Function<Placed, Recent> side = p -> {
            UserDirectory.Student s = students.get(p.alloc().studentId());
            HandoverSummary h = handoverMap.get(p.alloc().id());
            LateInfo l = lateMap.get(p.alloc().id());
            Instant at = p.alloc().checkedInAt() != null ? p.alloc().checkedInAt()
                    : h != null && h.submittedAt() != null ? h.submittedAt()
                    : h != null ? h.openedAt() : p.alloc().codeReleasedAt();
            String hStatus = h != null ? h.status() : p.alloc().checkedInAt() != null ? "Final" : null;
            Instant utilFrom = p.alloc().utilityFrom() != null ? p.alloc().utilityFrom()
                    : h == null ? null : h.utilityFrom();
            String lateStatusLabel = l == null ? null : switch (l.status()) {
                case "APPROVED" -> "Approved";
                case "PENDING" -> "Pending";
                case "REJECTED" -> "Rejected";
                default -> l.status();
            };
            return new Recent(s == null ? null : s.name(), s == null ? null : s.studentCode(), p.bed().code(),
                    at, h == null ? null : HandoverCore.code(h.id()), hStatus, h == null ? null : h.comparison(),
                    p.alloc().codeReleasedAt() != null || h != null, utilFrom,
                    lateStatusLabel, l == null ? null : l.deadline(), l == null ? null : l.requestedFor(),
                    dues.containsKey(p.alloc().id()),
                    l == null ? null : l.heldUntil(today).orElse(null));
        };
        String code = scope.single() ? blocks.codesByIds(scope.ids()).get(scope.singleId()) : null;
        String window = term.checkInStart() == null || term.checkInEnd() == null ? null
                : today.isBefore(term.checkInStart()) ? "UPCOMING"
                : today.isAfter(term.checkInEnd()) ? "CLOSED" : "OPEN";
        return new Today(today, code, placed.size(), checkedIn, waitingAll.size(), blockedAll.size(),
                recent.stream().map(side).toList(),
                String.valueOf(term.id()), term.name(), term.checkInStart(), term.checkInEnd(), window,
                waitingList.stream().map(side).toList(), blockedList.stream().map(side).toList(),
                inProgressAll.size(), inProgressList.stream().map(side).toList(),
                checkedInList.stream().map(side).toList(),
                lateAll.size(), lateList.stream().map(side).toList());
    }

    /** @param q a student code, a name or the pass payload {@code CSTAY-PASS:<allocationId>} */
    @Transactional(readOnly = true)
    public Lookup lookup(Long termId, String q) {
        currentUser.require(Permission.DESK);
        Set<Long> scope = blockScope.resolve(null).ids();
        if (q == null || q.isBlank()) {
            throw FieldErrors.single("q", "Type a student code or a name, or scan the pass.");
        }
        String value = q.trim();
        TermSummary term = term(termId);
        Optional<Alloc> alloc;
        UserDirectory.StudentProfile student = null;
        if (value.toUpperCase(Locale.ROOT).startsWith(PASS_PREFIX)) {
            alloc = passAllocation(value);
        } else {
            student = users.studentByCode(value).orElse(null);
            if (student != null) {
                alloc = activeOf(student.userId(), term.id(), false);
            } else {
                alloc = byName(term.id(), scope, value);
            }
        }
        if (alloc.isEmpty()) {
            if (student == null || !buildings.gendersOf(scope).contains(student.gender())) {
                return new Lookup(null);
            }
            return new Lookup(new Person(student.name(), student.studentCode(), null, null, null, null, "not-allocated",
                    List.of(), null, null, List.of(), null, null, null, null, false, null, null, null, null,
                    null, null, null, null, null));
        }
        Alloc a = alloc.get();
        Inventory.BedSlot bed = inventory.beds(a.termId(), List.of(a.bedId())).get(a.bedId());
        if (bed == null || !scope.contains(bed.buildingId())) {
            return new Lookup(null);
        }
        UserDirectory.StudentProfile profile = student != null ? student
                : users.studentProfile(a.studentId()).orElse(null);
        return new Lookup(person(a, bed, profile, terms.findPublished(a.termId()).orElse(term)));
    }

    /** {@code sent}: students reminded; {@code skipped}: codes asked for that have nothing to file now. */
    public record RemindersSent(int sent, int skipped) {
    }

    /**
     * The desk reminds students to file their check-in inventory before the Term's check-in period ends (user
     * decision 26/11/2026): Staff do not confirm a check-in, the student's inventory does (or report 1 once the period
     * is over). A student is reminded while paid, not checked in and with no inventory submitted (none yet, or a
     * draft). {@code studentCodes} empty = every such student of the Blocks of {@code block}; {@code message} blank =
     * the standard reminder with the period's dates, else the Staff's own text.
     */
    @Transactional
    public RemindersSent remindCheckInReport(Long termId, String block, List<String> studentCodes, String message) {
        currentUser.require(Permission.DESK);
        BlockSelection scope = blockScope.resolve(block);
        TermSummary term = term(termId);
        LocalDate today = today();
        Instant now = Instant.now(clock);
        boolean periodOver = term.checkInEnd() != null && today.isAfter(term.checkInEnd());
        String text = message == null || message.isBlank() ? null : message.strip();
        List<Placed> placed = active(term.id(), scope.ids());
        List<Long> allocIds = placed.stream().map(p -> p.alloc().id()).toList();
        Map<Long, Billing.CheckInDue> dues = billing.checkInDues(allocIds);
        Map<Long, HandoverSummary> handoverMap = handovers(allocIds);
        Map<Long, LateInfo> lateMap = lateInfos(allocIds);
        List<Placed> toFile = placed.stream()
                .filter(p -> p.alloc().checkedInAt() == null)
                .filter(p -> {
                    LateInfo late = lateMap.get(p.alloc().id());
                    boolean hasLateWindow = late != null && ("PENDING".equals(late.status())
                            || ("APPROVED".equals(late.status())
                                    && (late.deadline() == null || !today.isAfter(late.deadline()))));
                    HandoverSummary h = handoverMap.get(p.alloc().id());
                    // An inventory opened after the period (a place given during the Term) is still due: remind it.
                    boolean openDraft = h != null && "Draft".equals(h.status())
                            && (h.dueAt() == null || h.dueAt().isAfter(now));
                    if (periodOver && !hasLateWindow && !openDraft) {
                        return false;
                    }
                    boolean unpaid = dues.containsKey(p.alloc().id());
                    if (unpaid) {
                        // Blocked (unpaid) student: remind to pay balance / utility deposit to proceed with check-in.
                        return true;
                    }
                    if (h != null) {
                        // Draft (open, not submitted yet): remind to submit inventory.
                        return "Draft".equals(h.status());
                    }
                    // No handover record yet and no door code released yet (waiting to start check-in inventory),
                    // or late check-in student who has not filed an inventory yet.
                    return p.alloc().codeReleasedAt() == null || hasLateWindow;
                }).toList();
        if (periodOver && toFile.isEmpty()) {
            throw ApiException.conflict("CHECK_IN_PERIOD_OVER",
                    "The check-in period is over: students who did not file have report 1 as their final report.");
        }
        Map<Long, UserDirectory.Student> students = users.students(
                toFile.stream().map(p -> p.alloc().studentId()).distinct().toList());
        Set<String> asked = studentCodes == null ? Set.of() : studentCodes.stream().filter(Objects::nonNull)
                .map(c -> c.trim().toUpperCase(Locale.ROOT)).filter(c -> !c.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        List<Placed> chosen = asked.isEmpty() ? toFile : toFile.stream().filter(p -> {
            UserDirectory.Student s = students.get(p.alloc().studentId());
            return s != null && asked.contains(s.studentCode().toUpperCase(Locale.ROOT));
        }).toList();
        if (chosen.isEmpty()) {
            throw ApiException.conflict("CHECK_IN_NOTHING_TO_REMIND",
                    "Nobody to remind: the students chosen have already submitted or finalized their check-in inventory.");
        }
        String startDay = term.checkInStart() == null ? "—" : DAY.format(term.checkInStart());
        String endDay = term.checkInEnd() == null ? "—" : DAY.format(term.checkInEnd());
        for (Placed p : chosen) {
            boolean unpaid = dues.containsKey(p.alloc().id());
            HandoverSummary h = handoverMap.get(p.alloc().id());
            LateInfo late = lateMap.get(p.alloc().id());
            String customOrAuto = text;
            if (customOrAuto == null && late != null) {
                String lateDay = late.deadline() != null ? DAY.format(late.deadline())
                        : late.requestedFor() != null ? DAY.format(late.requestedFor()) : endDay;
                if (unpaid) {
                    customOrAuto = "Thông báo nhận phòng muộn " + term.name() + " (hạn đến ngày " + lateDay
                            + "): Bạn vui lòng hoàn tất thanh toán tiền phòng còn lại / cọc điện nước cho phòng "
                            + p.bed().roomCode() + " để nhận mã cửa và thực hiện biên bản kiểm kê nhận phòng khi đến KTX.";
                } else {
                    customOrAuto = "Thông báo nhận phòng muộn " + term.name() + " (hạn đến ngày " + lateDay
                            + "): Khi đến KTX, hãy mở Phòng của tôi › Kiểm kê nhận phòng của phòng "
                            + p.bed().roomCode()
                            + " để nhận mã cửa, kiểm tra đối chiếu biên bản kiểm kê phòng và nộp trước hạn " + lateDay + ".";
                }
            } else if (customOrAuto == null && unpaid) {
                customOrAuto = "Đợt nhận phòng " + term.name() + " từ ngày " + startDay + " đến hết ngày " + endDay
                        + ". Bạn vui lòng hoàn tất thanh toán tiền phòng còn lại / cọc điện nước cho phòng "
                        + p.bed().roomCode() + " để nhận mã cửa và tiến hành làm biên bản kiểm kê nhận phòng.";
            } else if (customOrAuto == null && h == null) {
                customOrAuto = "Đợt nhận phòng " + term.name() + " từ ngày " + startDay + " đến hết ngày " + endDay
                        + ". Hãy mở Phòng của tôi › Kiểm kê nhận phòng của phòng " + p.bed().roomCode()
                        + " để bắt đầu nhận mã cửa, khai tình trạng từng món và chỉ số công tơ rồi nộp trước hạn.";
            } else if (customOrAuto == null) {
                customOrAuto = "Đợt nhận phòng " + term.name() + " từ ngày " + startDay + " đến hết ngày " + endDay
                        + ". Hãy mở Phòng của tôi › Kiểm kê nhận phòng của phòng " + p.bed().roomCode()
                        + ", khai tình trạng từng món và chỉ số công tơ rồi nộp. Nếu đến hết ngày " + endDay
                        + " bạn chưa nộp, biên bản kiểm kê phòng trước khi bạn vào của nhân viên sẽ là biên bản final của bạn và điện nước được tính từ lúc bạn nhận mã cửa.";
            }
            events.publishEvent(new CheckInReportReminded(p.alloc().studentId(), p.bed().roomCode(), term.name(),
                    term.checkInStart(), late != null && late.deadline() != null ? late.deadline() : term.checkInEnd(),
                    customOrAuto));
        }
        audit.record("CHECK_IN_REPORT_REMINDED", AuditLog.Tone.INFO, "Term", term.id(), term.name(),
                Map.of("students", chosen.size(), "custom", text != null));
        return new RemindersSent(chosen.size(), asked.isEmpty() ? 0 : asked.size() - chosen.size());
    }

    /**
     * The student of an approved late check-in is at the desk before the day they asked for (user decision
     * 02/12/2026): the wait ends, so the door code is released (when paid and the Room's code is set) and their
     * check-in inventory opens as on their arrival day. @return the student as the desk shows them now
     */
    @Transactional
    public Lookup lateArrived(Long termId, String studentCode) {
        AuthenticatedUser user = currentUser.require(Permission.DESK);
        UserDirectory.StudentProfile student = users.studentByCode(studentCode == null ? "" : studentCode.trim())
                .orElseThrow(() -> ApiException.notFound("No Bed is allocated to this student."));
        Alloc a = activeOf(student.userId(), termId, true)
                .orElseThrow(() -> ApiException.notFound("No Bed is allocated to this student."));
        Inventory.BedSlot bed = inventory.beds(a.termId(), List.of(a.bedId())).get(a.bedId());
        blockScope.check(bed.buildingId());
        LateInfo late = lateInfoOf(a.id()).orElse(null);
        if (late == null || late.heldUntil(today()).isEmpty()) {
            throw ApiException.conflict("NOT_WAITING_FOR_ARRIVAL",
                    "This student has no late check-in waiting for their arrival.");
        }
        int released = doorCodes.lateArrived(a.id(), user.userId());
        audit.record("LATE_CHECK_IN_ARRIVED", AuditLog.Tone.INFO, "Allocation", a.id(),
                "Room " + bed.roomCode() + " · Bed " + bed.bedLabel(),
                Map.of("expected", DAY.format(late.heldUntil(today()).get()), "doorCodeReleased", released > 0));
        Alloc now = activeOf(student.userId(), termId, true).orElse(a);
        return new Lookup(person(now, bed, student, terms.findPublished(a.termId()).orElseThrow()));
    }

    @Transactional
    public CheckedIn checkIn(Long termId, String studentCode, List<String> items, String note) {
        AuthenticatedUser user = currentUser.require(Permission.DESK);
        UserDirectory.StudentProfile student = users.studentByCode(studentCode == null ? "" : studentCode.trim())
                .orElseThrow(() -> ApiException.notFound("No Bed is allocated to this student."));
        Alloc a = activeOf(student.userId(), termId, true)
                .orElseThrow(() -> ApiException.notFound("No Bed is allocated to this student."));
        Inventory.BedSlot bed = inventory.beds(a.termId(), List.of(a.bedId())).get(a.bedId());
        blockScope.check(bed.buildingId());
        if (a.checkedInAt() != null) {
            throw ApiException.conflict("ALREADY_CHECKED_IN",
                    student.name() + " checked in on " + WHEN.format(a.checkedInAt()) + ".");
        }
        TermSummary term = terms.findPublished(a.termId()).orElseThrow();
        Person person = person(a, bed, student, term);
        List<String> failed = person.checks().stream().filter(c -> !c.passed()).map(Check::label).toList();
        if (!failed.isEmpty()) {
            throw ApiException.conflict("CHECK_IN_BLOCKED", "Check-in is blocked: " + String.join("; ", failed) + ".");
        }
        Set<String> handed = new LinkedHashSet<>();
        for (String item : items == null ? List.<String>of() : items) {
            handed.add(lookups.find("HAND_OVER_ITEM", item == null ? "" : item.trim())
                    .orElseThrow(() -> FieldErrors.single("items", "Choose the hand-over items from the list."))
                    .label());
        }
        Instant now = Instant.now(clock);
        int updated = jdbc.sql("""
                UPDATE asg_allocation SET checked_in_at = :now, checked_in_by = :by, hand_over_items = :items,
                       check_in_note = :note, resident_at = coalesce(resident_at, :now), version = version + 1
                WHERE id = :id AND status = 'ACTIVE' AND checked_in_at IS NULL
                """)
                .param("now", Timestamp.from(now)).param("by", user.userId())
                .param("items", handed.toArray(String[]::new))
                .param("note", note == null || note.isBlank() ? null : note.trim()).param("id", a.id()).update();
        if (updated == 0) {
            throw ApiException.conflict("ALREADY_CHECKED_IN", student.name() + " is already checked in.");
        }
        stays.joinStay(a.id(), a.residentAt() == null ? now : a.residentAt());
        audit.record("CHECKED_IN", AuditLog.Tone.SUCCESS, "Allocation", a.id(), "Room " + bed.roomCode() + " · Bed "
                + bed.bedLabel(), Map.of("items", List.copyOf(handed)));
        return new CheckedIn(now);
    }

    private Person person(Alloc a, Inventory.BedSlot bed, UserDirectory.StudentProfile student, TermSummary term) {
        Optional<Billing.CheckInDue> due = billing.checkInDue(a.id());
        LocalDate today = today();
        List<Check> checks = new ArrayList<>();
        checks.add(new Check("Bed allocated for " + term.name(), true));
        checks.add(new Check("Balance paid", due.map(d -> d.balance() <= 0).orElse(true)));
        checks.add(new Check("Utility Deposit paid", due.map(d -> d.utilityDeposit() <= 0).orElse(true)));
        LateInfo lateRecord = lateInfoOf(a.id()).orElse(null);
        if (term.checkInStart() != null && term.checkInEnd() != null) {
            boolean inWindow = !today.isBefore(term.checkInStart()) && !today.isAfter(term.checkInEnd());
            Optional<LocalDate> held = lateRecord == null || a.checkedInAt() != null ? Optional.empty()
                    : lateRecord.heldUntil(today);
            Optional<LocalDate> late = lateDeadline(a.id(), today);
            if (held.isPresent()) {
                checks.add(new Check("Late check-in: arrives on " + DAY.format(held.get()), false,
                        "The door code and the check-in inventory open on that day. If the student is here already,"
                                + " press Student arrived."));
            } else if (late.isPresent()) {
                checks.add(new Check("Late check-in approved until " + DAY.format(late.get()), true));
            } else if (lateRecord != null && "PENDING".equals(lateRecord.status())) {
                checks.add(new Check("Late check-in requested for " + DAY.format(lateRecord.requestedFor())
                        + " (awaiting Manager approval)", inWindow));
            } else {
                checks.add(new Check("Within the check-in window (" + SHORT_DAY.format(term.checkInStart())
                        + " – " + DAY.format(term.checkInEnd()) + ")", inWindow));
            }
        }
        Optional<LocalDate> heldUntil = lateRecord == null || a.checkedInAt() != null ? Optional.empty()
                : lateRecord.heldUntil(today);
        inventoryCheck(a).map(c -> heldUntil.isPresent() && !c.passed() && a.codeReleasedAt() == null
                ? new Check(c.label(), false, "Opens on " + DAY.format(heldUntil.get()) + " (late check-in).")
                : c).ifPresent(checks::add);
        String status = a.checkedInAt() != null ? "checked-in"
                : heldUntil.isPresent() ? "late"
                : checks.stream().allMatch(Check::passed) ? "ready" : "blocked";
        List<String> items = a.checkedInAt() != null ? a.handOverItems()
                : lookups.list("HAND_OVER_ITEM").stream().map(Lookups.Lookup::label).toList();
        HandoverSummary h = handovers(List.of(a.id())).get(a.id());
        String handoverStatus = h != null ? h.status() : a.checkedInAt() != null ? "Final" : null;
        String handoverSource = h == null || h.source() == null ? null : switch (h.source()) {
            case "AUTO" -> "Deadline passed";
            case "VERIFIED" -> "Checked in the Room";
            default -> "As filed";
        };
        Instant doorCodeAt = a.codeReleasedAt() != null ? a.codeReleasedAt() : h == null ? null : h.openedAt();
        Instant utilFrom = a.utilityFrom() != null ? a.utilityFrom() : h == null ? null : h.utilityFrom();
        String lateStatusLabel = lateRecord == null ? null : switch (lateRecord.status()) {
            case "APPROVED" -> "Approved";
            case "PENDING" -> "Pending";
            case "REJECTED" -> "Rejected";
            default -> lateRecord.status();
        };
        return new Person(student == null ? null : student.name(), student == null ? null : student.studentCode(),
                bed.roomCode(), bed.bedLabel(), "Block " + bed.block(), bed.floor(), status, checks,
                due.map(d -> new Owes(d.balance(), d.utilityDeposit())).orElse(null), a.checkedInAt(), items,
                h == null ? null : HandoverCore.code(h.id()), handoverStatus, h == null ? null : h.comparison(),
                handoverSource, doorCodeAt != null, doorCodeAt, utilFrom,
                h == null ? null : h.electricity(), h == null ? null : h.water(),
                lateStatusLabel, lateRecord == null ? null : lateRecord.deadline(),
                lateRecord == null ? null : lateRecord.requestedFor(),
                lateRecord == null ? null : lateRecord.reason(), heldUntil.orElse(null));
    }

    private Optional<LateInfo> lateInfoOf(long allocationId) {
        return jdbc.sql("""
                SELECT allocation_id, status, requested_for, deadline, reason, arrived_at
                FROM asg_late_check_in WHERE allocation_id = :id ORDER BY created_at DESC, id DESC LIMIT 1
                """).param("id", allocationId)
                .query((rs, i) -> new LateInfo(rs.getLong("allocation_id"), rs.getString("status"),
                        rs.getObject("requested_for", LocalDate.class), rs.getObject("deadline", LocalDate.class),
                        rs.getString("reason"), rs.getTimestamp("arrived_at") == null ? null : rs.getTimestamp("arrived_at").toInstant()))
                .optional();
    }

    private Map<Long, LateInfo> lateInfos(List<Long> allocationIds) {
        if (allocationIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, LateInfo> map = new HashMap<>();
        jdbc.sql("""
                SELECT DISTINCT ON (allocation_id) allocation_id, status, requested_for, deadline, reason, arrived_at
                FROM asg_late_check_in
                WHERE allocation_id IN (:ids)
                ORDER BY allocation_id, created_at DESC, id DESC
                """).param("ids", allocationIds)
                .query((rs, i) -> new LateInfo(rs.getLong("allocation_id"), rs.getString("status"),
                        rs.getObject("requested_for", LocalDate.class), rs.getObject("deadline", LocalDate.class),
                        rs.getString("reason"), rs.getTimestamp("arrived_at") == null ? null : rs.getTimestamp("arrived_at").toInstant()))
                .list().forEach(l -> map.put(l.allocationId(), l));
        return map;
    }

    private Map<Long, HandoverSummary> handovers(List<Long> allocationIds) {
        if (allocationIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, HandoverSummary> map = new HashMap<>();
        jdbc.sql("""
                SELECT DISTINCT ON (allocation_id) id, allocation_id, status, source, comparison, opened_at,
                       submitted_at, finalized_at, utility_from, due_at,
                       coalesce(verified_electricity, electricity, baseline_electricity) AS electricity,
                       coalesce(verified_water, water, baseline_water) AS water
                FROM asg_handover
                WHERE allocation_id IN (:ids) AND status <> 'CANCELLED'
                ORDER BY allocation_id, id DESC
                """).param("ids", allocationIds)
                .query((rs, i) -> new HandoverSummary(rs.getLong("id"), rs.getLong("allocation_id"),
                        HandoverCore.STATUSES.getOrDefault(rs.getString("status"), rs.getString("status")),
                        rs.getString("source"),
                        rs.getString("comparison") == null ? null
                                : HandoverCore.COMPARISONS.getOrDefault(rs.getString("comparison"),
                                        rs.getString("comparison")),
                        instant(rs, "opened_at"), instant(rs, "submitted_at"), instant(rs, "finalized_at"),
                        instant(rs, "utility_from"), rs.getBigDecimal("electricity"), rs.getBigDecimal("water"),
                        instant(rs, "due_at")))
                .list().forEach(h -> map.put(h.allocationId(), h));
        return map;
    }

    /**
     * A new resident (Admin › System parameters › Room handover on) checks in by their check-in inventory: the desk
     * waits until it is final, so they never become a resident whose Room condition and meters are not recorded.
     * Empty when no inventory is needed (the setting is off, or they stay in the same Room).
     */
    private Optional<Check> inventoryCheck(Alloc a) {
        if (a.checkedInAt() != null) {
            return Optional.empty();
        }
        Optional<String> status = jdbc.sql("""
                SELECT status FROM asg_handover WHERE allocation_id = :id AND status <> 'CANCELLED'
                ORDER BY id DESC LIMIT 1
                """).param("id", a.id()).query(String.class).optional();
        if (status.isPresent()) {
            String hint = switch (status.get()) {
                case "DRAFT" -> "The student started it but has not submitted it yet.";
                case "SUBMITTED" -> "Waiting for Staff: confirm it or set a Room visit in Check-in inventories.";
                case "VERIFYING" -> "Staff check the Room with the student; it is final once the student agrees.";
                default -> null;
            };
            return Optional.of(new Check("Check-in inventory confirmed", "FINAL".equals(status.get()), hint));
        }
        Long previousBed = jdbc.sql("""
                SELECT p.bed_id FROM asg_allocation a JOIN asg_allocation p ON p.id = a.previous_allocation_id
                WHERE a.id = :id
                """).param("id", a.id()).query(Long.class).optional().orElse(null);
        return doorCodes.needsInventory(previousBed, a.bedId())
                ? Optional.of(new Check("Check-in inventory filed", false,
                        "At the Room the student starts it on the app (My room › Check-in inventory) and gets the door"
                                + " code; the check-in is recorded once it is final."))
                : Optional.empty();
    }

    private Optional<LocalDate> lateDeadline(long allocationId, LocalDate today) {
        return jdbc.sql("""
                SELECT deadline FROM asg_late_check_in
                WHERE allocation_id = :id AND status = 'APPROVED' AND deadline >= :today
                ORDER BY deadline DESC LIMIT 1
                """).param("id", allocationId).param("today", today).query(LocalDate.class).optional();
    }

    private Optional<Alloc> passAllocation(String value) {
        String id = value.substring(PASS_PREFIX.length()).trim();
        if (id.isEmpty() || id.length() > 18 || !id.chars().allMatch(Character::isDigit)) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT * FROM asg_allocation WHERE id = :id AND status = 'ACTIVE'")
                .param("id", Long.parseLong(id)).query(DeskService::alloc).optional();
    }

    /** The student's active Allocation in the Term; without a Term, the latest one not checked in yet. */
    private Optional<Alloc> activeOf(long studentId, Long termId, boolean lock) {
        return jdbc.sql("SELECT * FROM asg_allocation WHERE student_id = :student AND status = 'ACTIVE'"
                + (termId != null ? " AND term_id = :term" : "")
                + " ORDER BY checked_in_at IS NULL DESC, allocated_at DESC LIMIT 1" + (lock ? " FOR UPDATE" : ""))
                .params(termId != null ? Map.of("student", studentId, "term", termId) : Map.of("student", studentId))
                .query(DeskService::alloc).optional();
    }

    /** By name among the Term's Allocations in scope; several matches ask for the student code. */
    private Optional<Alloc> byName(long termId, Set<Long> scope, String name) {
        List<Placed> placed = active(termId, scope);
        Map<Long, String> names = users.displayNames(placed.stream().map(p -> p.alloc().studentId()).toList());
        String needle = fold(name);
        List<Alloc> matches = placed.stream().map(Placed::alloc)
                .filter(a -> names.get(a.studentId()) != null && fold(names.get(a.studentId())).contains(needle))
                .toList();
        if (matches.size() > 1) {
            throw ApiException.conflict("MANY_MATCHES", matches.size()
                    + " students match this name. Type the student code or scan the pass.");
        }
        return matches.stream().findFirst();
    }

    // ---------------------------------------------------------------- check-out

    @Transactional(readOnly = true)
    public CheckOutPage checkOutList(Long termId, String block, String q, String reason, String status, PageQuery page) {
        currentUser.require(Permission.DESK);
        BlockSelection scope = blockScope.resolve(block);
        TermSummary term = term(termId);
        // Continuing residents keep living here in the next Term: they leave the list unless a check-out started.
        Set<Long> continuing = Set.copyOf(jdbc.sql("""
                SELECT student_id FROM asg_allocation
                WHERE status = 'ACTIVE' AND renewal IS NOT NULL AND term_id <> :t
                """).param("t", term.id()).query(Long.class).list());
        List<Placed> rows = checkOutRows(term.id(), scope.ids(), null).stream()
                .filter(p -> p.outStatus() != null || !continuing.contains(p.alloc().studentId())).toList();
        Map<Long, UserDirectory.StudentProfile> students = users.studentProfiles(
                rows.stream().map(p -> p.alloc().studentId()).toList());
        Names names = names();
        long pending = rows.stream().filter(p -> !"COMPLETED".equals(p.outStatus())).count();
        LocalDate checkOutBy = checkOutBy(term);
        boolean late = today().isAfter(checkOutBy);
        String needle = q == null || q.isBlank() ? null : fold(q.trim());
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
                        || reasonCode.equals(p.reason() == null ? DEFAULT_REASON : p.reason()))
                .map(p -> row(p, students.get(p.alloc().studentId()), names, late))
                .filter(r -> needle == null || fold(r.name()).contains(needle) || fold(r.studentCode()).contains(needle)
                        || fold(r.room()).contains(needle))
                .sorted(byNaturalRoom)
                .toList();
        Map<String, Long> statusCounts = new LinkedHashMap<>();
        statusCounts.put("All", (long) filtered.size());
        statusCounts.put("Pending", filtered.stream().filter(r -> "Pending".equals(r.status())).count());
        statusCounts.put("Draft", filtered.stream().filter(r -> "Draft".equals(r.status())).count());
        statusCounts.put("Checked out", filtered.stream().filter(r -> "Checked out".equals(r.status())).count());
        statusCounts.put("Overdue", filtered.stream().filter(CheckOutRow::overdue).count());
        String state = status == null || status.isBlank() ? "ALL" : status.trim().toUpperCase(Locale.ROOT);
        List<CheckOutRow> items = switch (state) {
            case "PENDING" -> filtered.stream().filter(r -> "Pending".equals(r.status())).toList();
            case "DRAFT" -> filtered.stream().filter(r -> "Draft".equals(r.status())).toList();
            case "CHECKED OUT", "CHECKED_OUT" -> filtered.stream().filter(r -> "Checked out".equals(r.status())).toList();
            case "OVERDUE" -> filtered.stream().filter(CheckOutRow::overdue).toList();
            default -> filtered;
        };
        return new CheckOutPage(today(), pending,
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
        OutRecord record = outRecord(p.alloc().id()).orElse(null);
        CheckOutRow row = row(p, users.studentProfile(p.alloc().studentId()).orElse(null), names(),
                today().isAfter(checkOutBy(term(p.alloc().termId()))));
        Reading reading = electricity != null && water != null ? new Reading(electricity, water)
                : record == null || record.electricity() == null ? null
                : new Reading(record.electricity(), record.water());
        SettlementView settlement;
        String refundStatus = null;
        if (record != null && "COMPLETED".equals(record.status())) {
            settlement = new SettlementView(nz(record.held()), record.period(), nz(record.share()), nz(record.unpaid()),
                    nz(record.damage()), nz(record.settled()), null, null);
            refundStatus = billing.checkOutRefundStatus(p.alloc().id()).orElse("None");
        } else {
            long damage = record == null ? 0 : nz(record.damage());
            Billing.Settlement s;
            try {
                s = billing.estimateCheckOut(request(p, reading, damage));
            } catch (ApiException e) {
                s = billing.estimateCheckOut(request(p, null, damage)); // a draft reading below the last one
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
        PreviousReading previousReading = billing.lastReading(p.bed().roomId())
                .map(r -> new PreviousReading(r.electricity(), r.water(), r.date()))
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
                        instant(rs, "finalized_at"), instant(rs, "utility_from"),
                        rs.getBigDecimal("electricity"), rs.getBigDecimal("water"),
                        rs.getString("comparison"), rs.getString("comparison_note"),
                        rs.getObject("verify_requested_by", Long.class), instant(rs, "submitted_at")))
                .optional().orElse(null);
        if (ho == null) {
            return null;
        }
        String staffName = ho.staffId() == null ? null : users.displayNames(List.of(ho.staffId())).get(ho.staffId());
        Map<Long, Inventory.FurnitureLine> byId = new HashMap<>();
        inventory.furnitureLines(roomId).forEach(l -> byId.put(l.id(), l));
        List<HandoverReportItem> items = jdbc.sql("""
                SELECT furniture_item_id,
                       CASE WHEN verified_condition IS NULL AND baseline_repaired_at IS NOT NULL
                                 AND coalesce(condition, baseline_condition) = baseline_condition THEN 'GOOD'
                            ELSE coalesce(verified_condition, condition, baseline_condition) END AS cond,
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

    @Transactional
    public CheckedOut checkOut(String allocationId, CheckOutCommand cmd) {
        AuthenticatedUser user = currentUser.require(Permission.DESK);
        Placed p = checkOutTarget(allocationId, true);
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
        FurnitureRecord furniture = furnitureRecord(p.alloc().id());
        if (!cmd.draft() && cmd.damages() == null && furniture.recorded() && furniture.studentPresent()
                && furniture.agreedAt() == null) {
            throw ApiException.conflict("STUDENT_NOT_AGREED",
                    "The student has not agreed with the furniture charges yet. Ask them to agree on the app.");
        }
        // Furniture recorded by condition (CheckOutFurnitureService) sets the charge; lines a Manager reviews wait.
        long damage = cmd.damages() != null
                ? damages.values().stream().mapToLong(Damage::amount).sum()
                : furniture.recorded() ? furniture.total()
                : cmd.damageCharge() == null ? 0 : cmd.damageCharge();
        Reading reading = new Reading(cmd.electricity(), cmd.water());
        Billing.SettlementRequest request = request(p, reading, damage);
        Instant now = Instant.now(clock);
        String reason = p.reason() == null ? DEFAULT_REASON : p.reason();

        if (cmd.draft()) {
            Billing.Settlement estimate = billing.estimateCheckOut(request);
            upsert(p.alloc().id(), reason, "DRAFT", cmd, damage, null, null, user.userId(), now);
            saveDamages(p.alloc().id(), cmd.damages() == null ? null : damages);
            return new CheckedOut(estimate.refund(), null);
        }
        Billing.SettledCheckOut settled = billing.settleCheckOut(request, user.userId());
        upsert(p.alloc().id(), reason, "COMPLETED", cmd, damage, settled.settlement(),
                settled.refundId().isPresent() ? "PENDING" : "NONE", user.userId(), now);
        saveDamages(p.alloc().id(), cmd.damages() == null ? null : damages);
        String where = "Room " + p.bed().roomCode() + " · Bed " + p.bed().bedLabel();
        damages.forEach((itemId, d) -> events.publishEvent(new FurnitureDamaged(itemId,
                "Damaged at the check-out of " + where + (d.note() == null ? "" : ": " + d.note()), user.userId())));
        if (cmd.damages() == null) {
            furniture.worse().forEach(w -> events.publishEvent(new FurnitureDamaged(w.itemId(), w.condition(),
                    "Condition " + w.condition() + " at the check-out of " + where, user.userId())));
            // Shared items' damage split among the residents: the roommates' shares become their Invoices.
            if (furniture.recorded()) {
                furnitureCharges.chargeRoommates(p.alloc().id(), null);
            }
        }
        jdbc.sql("""
                UPDATE asg_allocation SET status = 'ENDED', ended_at = :now, end_reason = 'CHECK_OUT', version = version + 1
                WHERE id = :id AND status = 'ACTIVE'
                """).param("now", Timestamp.from(now)).param("id", p.alloc().id()).update();
        if (p.alloc().residentAt() != null) {
            events.publishEvent(new ResidentLeftRoom(p.bed().roomId(), "CHECK_OUT"));
        }
        boolean terminated = terminations.checkedOut(p.alloc().id(), user.userId());
        // A resident who leaves now does not continue: a Bed held for the next Term is released.
        jdbc.sql("""
                SELECT id FROM asg_allocation
                WHERE student_id = :s AND status = 'ACTIVE' AND renewal IS NOT NULL AND id <> :id
                """).param("s", p.alloc().studentId()).param("id", p.alloc().id()).query(Long.class).list()
                .forEach(id -> stays.cancel(id, terminated ? "TERMINATED" : "END_OF_STAY"));
        stays.endIfLeft(p.alloc().studentId(), terminated);
        long refund = settled.settlement().refund();
        events.publishEvent(new CheckOutCompleted(p.alloc().studentId(), p.bed().roomCode(), refund,
                settled.refundId().isPresent()));
        audit.record("CHECKED_OUT", AuditLog.Tone.SUCCESS, "Allocation", p.alloc().id(),
                "Room " + p.bed().roomCode() + " · Bed " + p.bed().bedLabel(),
                Map.of("refund", refund, "damage", damage, "conditionGood", cmd.conditionGood()));
        return new CheckedOut(refund, settled.refundId().isPresent() ? "Pending" : "None");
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
     * The Rooms whose leavers have not checked out yet, with the reading already saved on their drafts: the desk
     * enters the final meter readings Room by Room (or from a file) before the students come, and each check-out
     * then opens with it (spec §6.16).
     */
    @Transactional(readOnly = true)
    public RoomReadings roomReadings(Long termId, String block) {
        currentUser.require(Permission.DESK);
        Map<String, List<Placed>> rooms = waitingByRoom(term(termId).id(), blockScope.resolve(block).ids());
        List<RoomReading> items = new ArrayList<>();
        rooms.forEach((room, placed) -> {
            OutRecord saved = placed.stream().map(p -> outRecord(p.alloc().id()).orElse(null))
                    .filter(r -> r != null && r.electricity() != null).findFirst().orElse(null);
            PreviousReading previous = placed.isEmpty() ? null
                    : billing.lastReading(placed.getFirst().bed().roomId())
                            .map(r -> new PreviousReading(r.electricity(), r.water(), r.date())).orElse(null);
            items.add(new RoomReading(room, placed.size(), saved == null ? null : saved.electricity(),
                    saved == null ? null : saved.water(), previous));
        });
        return new RoomReadings(items);
    }

    /** The template to fill in Excel: one line per Room with leavers waiting, the readings saved so far filled in. */
    @Transactional(readOnly = true)
    public byte[] roomReadingsTemplate(Long termId, String block) {
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("room", "electricity", "water"));
        for (RoomReading r : roomReadings(termId, block).items()) {
            rows.add(List.of(r.room(), r.electricity() == null ? "" : r.electricity().toPlainString(),
                    r.water() == null ? "" : r.water().toPlainString()));
        }
        return XlsxFile.of("Readings", rows);
    }

    /** Reads the template back (CSV or XLSX; headers room/phòng, electricity/điện, water/nước). */
    @Transactional
    public ReadingsSaved saveRoomReadingsFile(Long termId, String block, String fileName, byte[] bytes) {
        currentUser.require(Permission.DESK);
        List<List<String>> table = SheetFile.rows(fileName, bytes);
        if (table.isEmpty()) {
            throw FieldErrors.single("file", "The file is empty.");
        }
        List<String> header = table.getFirst().stream().map(SheetFile::key).toList();
        int room = column(header, "room", "phong", "maphong");
        int electricity = column(header, "electricity", "dien", "sodien", "chisodien");
        int water = column(header, "water", "nuoc", "sonuoc", "chisonuoc");
        if (room < 0 || electricity < 0 || water < 0) {
            throw FieldErrors.single("file", "The file needs the columns room, electricity and water.");
        }
        List<ReadingLine> lines = new ArrayList<>();
        List<ReadingProblem> problems = new ArrayList<>();
        for (int i = 1; i < table.size(); i++) {
            List<String> row = table.get(i);
            String code = cell(row, room);
            String e = cell(row, electricity);
            String w = cell(row, water);
            if (code.isEmpty() || e.isEmpty() && w.isEmpty()) {
                continue; // a Room left blank is filled in later
            }
            BigDecimal ev = number(e);
            BigDecimal wv = number(w);
            if (ev == null || wv == null) {
                problems.add(new ReadingProblem(i + 1, code, "Enter both readings as numbers."));
                continue;
            }
            lines.add(new ReadingLine(i + 1, code, ev, wv));
        }
        ReadingsSaved saved = saveRoomReadings(termId, block, lines);
        problems.addAll(saved.problems());
        return new ReadingsSaved(saved.rooms(), saved.students(), problems);
    }

    /**
     * Saves each Room's final reading on the check-out drafts of all its leavers (their condition, key and damages
     * stay as they are). A Room without leavers or a reading below the Room's last one is reported, not saved.
     */
    @Transactional
    public ReadingsSaved saveRoomReadings(Long termId, String block, List<ReadingLine> lines) {
        AuthenticatedUser user = currentUser.require(Permission.DESK);
        Map<String, List<Placed>> rooms = waitingByRoom(term(termId).id(), blockScope.resolve(block).ids());
        Map<String, String> codes = new HashMap<>();
        rooms.keySet().forEach(r -> codes.put(r.toUpperCase(Locale.ROOT), r));
        List<ReadingProblem> problems = new ArrayList<>();
        int savedRooms = 0;
        int savedStudents = 0;
        Instant now = Instant.now(clock);
        for (ReadingLine l : lines == null ? List.<ReadingLine>of() : lines) {
            String room = l.room() == null ? null : codes.get(l.room().trim().toUpperCase(Locale.ROOT));
            if (room == null) {
                problems.add(new ReadingProblem(l.line(), l.room(), "No student is waiting to check out of this Room."));
                continue;
            }
            if (l.electricity() == null || l.water() == null || l.electricity().signum() < 0 || l.water().signum() < 0) {
                problems.add(new ReadingProblem(l.line(), room, "Enter both readings as numbers of 0 or more."));
                continue;
            }
            Reading reading = new Reading(l.electricity(), l.water());
            List<Placed> leavers = rooms.get(room);
            Optional<String> problem = billing.readingProblem(leavers.getFirst().bed().roomId(), reading.electricity(),
                    reading.water());
            if (problem.isPresent()) {
                problems.add(new ReadingProblem(l.line(), room, problem.get()));
                continue;
            }
            for (Placed p : leavers) {
                jdbc.sql("""
                        INSERT INTO asg_check_out (allocation_id, reason, status, electricity, water, draft_by, updated_at)
                        VALUES (:allocation, :reason, 'DRAFT', :electricity, :water, :by, :now)
                        ON CONFLICT (allocation_id) DO UPDATE SET
                            status = 'DRAFT', electricity = EXCLUDED.electricity, water = EXCLUDED.water,
                            draft_by = EXCLUDED.draft_by, updated_at = EXCLUDED.updated_at,
                            version = asg_check_out.version + 1
                        WHERE asg_check_out.status <> 'COMPLETED'
                        """).param("allocation", p.alloc().id())
                        .param("reason", p.reason() == null ? DEFAULT_REASON : p.reason())
                        .param("electricity", l.electricity()).param("water", l.water()).param("by", user.userId())
                        .param("now", Timestamp.from(now)).update();
            }
            savedRooms++;
            savedStudents += leavers.size();
        }
        if (savedRooms > 0) {
            audit.record("CHECK_OUT_READINGS", AuditLog.Tone.INFO, "Check-out", null, savedRooms + " Rooms",
                    Map.of("rooms", savedRooms, "students", savedStudents));
        }
        return new ReadingsSaved(savedRooms, savedStudents, problems);
    }

    /** Leavers not checked out yet, by Room code (continuing residents stay unless their check-out started). */
    private Map<String, List<Placed>> waitingByRoom(long termId, Set<Long> scope) {
        Set<Long> continuing = Set.copyOf(jdbc.sql("""
                SELECT student_id FROM asg_allocation
                WHERE status = 'ACTIVE' AND renewal IS NOT NULL AND term_id <> :t
                """).param("t", termId).query(Long.class).list());
        // Room codes in reading order: A-110 before A-1003.
        Map<String, List<Placed>> rooms = new TreeMap<>(Comparator.comparing((String r) -> r.replaceAll("\\d+", ""))
                .thenComparingLong(r -> Long.parseLong("0" + r.replaceAll("\\D+", ""))).thenComparing(r -> r));
        checkOutRows(termId, scope, null).stream()
                .filter(p -> !"COMPLETED".equals(p.outStatus()))
                .filter(p -> p.outStatus() != null || !continuing.contains(p.alloc().studentId()))
                .forEach(p -> rooms.computeIfAbsent(p.bed().roomCode(), k -> new ArrayList<>()).add(p));
        return rooms;
    }

    private static int column(List<String> header, String... names) {
        for (String n : names) {
            int i = header.indexOf(n);
            if (i >= 0) {
                return i;
            }
        }
        return -1;
    }

    private static String cell(List<String> row, int i) {
        return i < row.size() && row.get(i) != null ? row.get(i).trim() : "";
    }

    private static BigDecimal number(String s) {
        try {
            return new BigDecimal(s.replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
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

    /**
     * The furniture recorded by condition for the check-out: whether any, the charge (lines a Manager reviews or
     * dropped left out), whether the student is present and agreed, and the items that got worse.
     */
    private record WorseItem(long itemId, String condition) {
    }

    private record FurnitureRecord(boolean recorded, long total, boolean studentPresent, Instant agreedAt,
            List<WorseItem> worse) {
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
        record Meta(Boolean present, Timestamp agreed) {
        }
        Meta meta = jdbc.sql("SELECT student_present, student_agreed_at FROM asg_check_out WHERE allocation_id = :a")
                .param("a", allocationId).query((rs, i) -> new Meta(rs.getObject("student_present", Boolean.class),
                        rs.getTimestamp("student_agreed_at"))).optional().orElse(new Meta(null, null));
        long total = lines.stream().filter(l -> l.review() == null || l.review().equals("KEPT"))
                .mapToLong(Raw::amount).sum();
        List<WorseItem> worse = lines.stream()
                .filter(l -> (l.condition().equals("WORN") || l.condition().equals("DAMAGED")
                        || l.condition().equals("MISSING")) && !l.condition().equals(l.baseline()))
                .map(l -> new WorseItem(l.item(), l.condition())).toList();
        return new FurnitureRecord(!lines.isEmpty(), total, Boolean.TRUE.equals(meta.present()),
                meta.agreed() == null ? null : meta.agreed().toInstant(), worse);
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

    private Billing.SettlementRequest request(Placed p, Reading reading, long damage) {
        return new Billing.SettlementRequest(p.alloc().termId(), p.alloc().studentId(), p.alloc().id(),
                stays.allocationsOfStay(p.alloc().id()), p.bed().roomId(), p.bed().roomCode(), p.bed().buildingId(),
                reading == null ? null : reading.electricity(), reading == null ? null : reading.water(), damage,
                residents(p.bed().roomId(), p.alloc().termId()));
    }

    private int residents(long roomId, long termId) {
        List<Long> beds = inventory.bedsOfRoom(roomId).stream().map(Inventory.BedSlot::bedId).toList();
        return beds.isEmpty() ? 1 : Math.max(1, jdbc.sql("""
                SELECT count(*) FROM asg_allocation
                WHERE term_id = :term AND status = 'ACTIVE' AND resident_at IS NOT NULL AND bed_id IN (:beds)
                """).param("term", termId).param("beds", beds).query(Integer.class).single());
    }

    /** A resident's or a checked-out Allocation in the user's scope. */
    private Placed checkOutTarget(String allocationId, boolean lock) {
        long id = parseId(allocationId).orElseThrow(() -> ApiException.notFound("This Allocation does not exist."));
        if (lock) {
            // Scope first, without a lock: Staff of another Block must not hold the row they get a 403 for (M7).
            checkOutRows(null, null, id).stream().findFirst().ifPresent(p -> blockScope.check(p.bed().buildingId()));
            // Lock before reading the check-out state: a second submit then sees the first one completed (BE-2ND-02).
            jdbc.sql("SELECT id FROM asg_allocation WHERE id = :id FOR UPDATE").param("id", id).query(Long.class)
                    .optional();
        }
        Optional<Placed> found = checkOutRows(null, null, id).stream().findFirst();
        if (found.isEmpty()) {
            record Pending(long bedId, long termId, String status, Instant residentAt) {
            }
            Pending pending = jdbc.sql("SELECT bed_id, term_id, status, resident_at FROM asg_allocation WHERE id = :id")
                    .param("id", id).query((rs, i) -> new Pending(rs.getLong("bed_id"), rs.getLong("term_id"),
                            rs.getString("status"), instant(rs, "resident_at")))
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

    /** Residents' Allocations and the ones ended by check-out, with their check-out record. */
    private List<Placed> checkOutRows(Long termId, Set<Long> scope, Long allocationId) {
        String where = allocationId != null ? "a.id = :id" : "a.term_id = :term";
        List<Object[]> raw = jdbc.sql("""
                SELECT a.*, c.reason AS out_reason, c.status AS out_status, c.completed_at AS out_completed
                FROM asg_allocation a LEFT JOIN asg_check_out c ON c.allocation_id = a.id
                WHERE %s AND ((a.status = 'ACTIVE' AND a.resident_at IS NOT NULL)
                              OR (a.status = 'ENDED' AND a.end_reason = 'CHECK_OUT'))
                """.formatted(where))
                .params(allocationId != null ? Map.of("id", allocationId) : Map.of("term", termId))
                .query((rs, i) -> new Object[] { alloc(rs, i), rs.getString("out_reason"), rs.getString("out_status"),
                        instant(rs, "out_completed") })
                .list();
        Map<Long, Inventory.BedSlot> beds = beds(raw.stream().map(r -> (Alloc) r[0]).toList());
        List<Placed> result = new ArrayList<>();
        for (Object[] r : raw) {
            Alloc a = (Alloc) r[0];
            Inventory.BedSlot bed = beds.get(a.bedId());
            if (bed != null && (scope == null || scope.contains(bed.buildingId()))) {
                result.add(new Placed(a, bed, (String) r[1], (String) r[2], (Instant) r[3]));
            }
        }
        return result;
    }

    private Optional<OutRecord> outRecord(long allocationId) {
        return jdbc.sql("SELECT * FROM asg_check_out WHERE allocation_id = :id").param("id", allocationId)
                .query((rs, i) -> new OutRecord(rs.getString("status"), rs.getBigDecimal("electricity"),
                        rs.getBigDecimal("water"), rs.getObject("damage_charge", Long.class),
                        rs.getObject("deposit_held", Long.class), rs.getObject("utility_share", Long.class),
                        rs.getObject("unpaid_utility", Long.class), rs.getString("share_period"),
                        rs.getObject("settled_amount", Long.class)))
                .optional();
    }

    private CheckOutRow row(Placed p, UserDirectory.StudentProfile student, Names names, boolean late) {
        String reason = lookups.find("CHECK_OUT_REASON", p.reason() == null ? DEFAULT_REASON : p.reason())
                .map(Lookups.Lookup::label).orElse(p.reason());
        String status = "COMPLETED".equals(p.outStatus()) ? "Checked out"
                : "DRAFT".equals(p.outStatus()) ? "Draft" : "Pending";
        return new CheckOutRow(String.valueOf(p.alloc().id()), student == null ? null : student.studentCode(),
                student == null ? null : student.name(), p.bed().roomCode(), p.bed().bedLabel(),
                names.types().get(p.bed().roomTypeId()), names.classes().get(p.bed().roomClassId()), reason, status,
                p.completedAt(), late && !"COMPLETED".equals(p.outStatus()));
    }

    private static SettlementView view(Billing.Settlement s) {
        return new SettlementView(s.held(), s.periodLabel(), s.share(), s.unpaid(), s.damage(), s.refund(), s.freeKwh(),
                s.freeM3());
    }

    // ---------------------------------------------------------------- helpers

    /** The Beds of the Allocations, each with its Room's class in the Allocation's Term. */
    private Map<Long, Inventory.BedSlot> beds(List<Alloc> allocations) {
        Map<Long, Inventory.BedSlot> result = new HashMap<>();
        allocations.stream().collect(Collectors.groupingBy(Alloc::termId))
                .forEach((term, list) -> result.putAll(inventory.beds(term, list.stream().map(Alloc::bedId).toList())));
        return result;
    }

    /** Active Allocations of the Term with Beds in scope. */
    private List<Placed> active(long termId, Set<Long> scope) {
        List<Alloc> list = jdbc.sql("SELECT * FROM asg_allocation WHERE term_id = :term AND status = 'ACTIVE'")
                .param("term", termId).query(DeskService::alloc).list();
        Map<Long, Inventory.BedSlot> beds = inventory.beds(termId, list.stream().map(Alloc::bedId).toList());
        return list.stream().filter(a -> beds.get(a.bedId()) != null && scope.contains(beds.get(a.bedId()).buildingId()))
                .map(a -> new Placed(a, beds.get(a.bedId()), null, null, null)).toList();
    }

    private TermSummary term(Long termId) {
        if (termId != null) {
            return terms.findPublished(termId).orElseThrow(() -> ApiException.notFound("This Term does not exist."));
        }
        return terms.publishedTerms().stream().filter(TermSummary::current).findFirst()
                .or(terms::openForRegistration)
                .orElseThrow(() -> ApiException.notFound("No Term is published yet."));
    }

    private LocalDate today() {
        return LocalDate.ofInstant(Instant.now(clock), TimeConfig.CAMPUS_ZONE);
    }

    private record Names(Map<Long, String> types, Map<Long, String> classes) {
    }

    private Names names() {
        return new Names(
                catalog.roomTypes().stream().collect(Collectors.toMap(Catalog.RoomTypeInfo::id, Catalog.RoomTypeInfo::name)),
                catalog.roomClasses().stream()
                        .collect(Collectors.toMap(Catalog.RoomClassInfo::id, Catalog.RoomClassInfo::name)));
    }

    /** Lower case without Vietnamese diacritics, so "nguyen van" finds "Nguyễn Văn". */
    private static String fold(String s) {
        if (s == null) {
            return "";
        }
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replace('đ', 'd').replace('Đ', 'D')
                .toLowerCase(Locale.ROOT);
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

    private static Alloc alloc(ResultSet rs, int i) throws SQLException {
        Array items = rs.getArray("hand_over_items");
        List<String> list = items == null ? List.of() : Arrays.asList((String[]) items.getArray());
        return new Alloc(rs.getLong("id"), rs.getLong("term_id"), rs.getLong("student_id"), rs.getLong("bed_id"),
                rs.getString("status"), instant(rs, "checked_in_at"), List.copyOf(list.stream().filter(Objects::nonNull)
                        .toList()), instant(rs, "resident_at"), instant(rs, "code_released_at"),
                instant(rs, "utility_from"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
