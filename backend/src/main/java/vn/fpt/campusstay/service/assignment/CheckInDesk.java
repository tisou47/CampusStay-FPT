package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.event.CheckInReportReminded;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.service.auth.BlockDirectory;
import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.security.BlockSelection;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.setting.Lookups;
import vn.fpt.campusstay.service.setting.TermCatalog;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.service.inventory.Buildings;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.service.assignment.DeskService.Check;
import vn.fpt.campusstay.service.assignment.DeskService.CheckedIn;
import vn.fpt.campusstay.service.assignment.DeskService.Lookup;
import vn.fpt.campusstay.service.assignment.DeskService.Owes;
import vn.fpt.campusstay.service.assignment.DeskService.Person;
import vn.fpt.campusstay.service.assignment.DeskService.Recent;
import vn.fpt.campusstay.service.assignment.DeskService.RemindersSent;
import vn.fpt.campusstay.service.assignment.DeskService.Today;
import vn.fpt.campusstay.service.assignment.DeskStore.Alloc;
import vn.fpt.campusstay.service.assignment.DeskStore.Placed;

/** The Check-in desk: who arrives today, finding a student, and recording the hand-over (D-19). */
@Service
public class CheckInDesk {

    /** How many students each side list of the check-in desk shows. */
    private static final int SIDE_LIST = 30;

    private record HandoverSummary(long id, long allocationId, String status, String source, String comparison,
            Instant openedAt, Instant submittedAt, Instant finalizedAt, Instant utilityFrom, BigDecimal electricity,
            BigDecimal water) {
    }

    private record LateInfo(long allocationId, String status, LocalDate requestedFor, LocalDate deadline,
            String reason, Instant arrivedAt) {

        /** The day the door code and the inventory open, while an approved late check-in still waits (V182). */
        Optional<LocalDate> heldUntil(LocalDate today) {
            if (!"APPROVED".equals(status) || arrivedAt != null || requestedFor == null) {
                return Optional.empty();
            }
            LocalDate day = deadline != null && deadline.isBefore(requestedFor) ? deadline : requestedFor;
            return day.isAfter(today) ? Optional.of(day) : Optional.empty();
        }
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter SHORT_DAY = DateTimeFormatter.ofPattern("dd/MM");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(TimeConfig.CAMPUS_ZONE);
    private static final String PASS_PREFIX = "CSTAY-PASS:";

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final BlockDirectory blocks;
    private final Buildings buildings;
    private final TermCatalog terms;
    private final Inventory inventory;
    private final Lookups lookups;
    private final UserDirectory users;
    private final Billing billing;
    private final AuditLog audit;
    private final JdbcStays stays;
    private final Clock clock;
    private final DoorCodeRelease doorCodes;
    private final DeskStore store;
    private final ApplicationEventPublisher events;

    public CheckInDesk(JdbcClient jdbc, CurrentUser currentUser, BlockScope blockScope, BlockDirectory blocks,
            Buildings buildings, TermCatalog terms, Inventory inventory, Lookups lookups, UserDirectory users,
            Billing billing, AuditLog audit, JdbcStays stays, Clock clock, DoorCodeRelease doorCodes, DeskStore store,
            ApplicationEventPublisher events) {
        this.events = events;
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.blocks = blocks;
        this.buildings = buildings;
        this.terms = terms;
        this.inventory = inventory;
        this.lookups = lookups;
        this.users = users;
        this.billing = billing;
        this.audit = audit;
        this.stays = stays;
        this.clock = clock;
        this.doorCodes = doorCodes;
        this.store = store;
    }

    // ---------------------------------------------------------------- check-in

    @Transactional(readOnly = true)
    public Today today(Long termId, String block) {
        currentUser.require(Permission.DESK);
        BlockSelection scope = blockScope.resolve(block);
        TermSummary term = store.term(termId);
        List<Placed> placed = active(term.id(), scope.ids());
        List<Long> allocIds = placed.stream().map(p -> p.alloc().id()).toList();
        Map<Long, Billing.CheckInDue> dues = billing.checkInDues(allocIds);
        Map<Long, HandoverSummary> handoverMap = handovers(allocIds);
        Map<Long, LateInfo> lateMap = lateInfos(allocIds);
        List<Placed> checkedInAll = placed.stream().filter(p -> p.alloc().checkedInAt() != null)
                .sorted(Comparator.comparing((Placed p) -> p.alloc().checkedInAt()).reversed()).toList();
        long checkedIn = checkedInAll.size();
        LocalDate today = store.today();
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
            String lateStatusLabel = l == null ? null : lateLabel(l.status());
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
        TermSummary term = store.term(termId);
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
        TermSummary term = store.term(termId);
        LocalDate today = store.today();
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
                    if (periodOver && !hasLateWindow) {
                        return false;
                    }
                    HandoverSummary h = handoverMap.get(p.alloc().id());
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
        if (late == null || late.heldUntil(store.today()).isEmpty()) {
            throw ApiException.conflict("NOT_WAITING_FOR_ARRIVAL",
                    "This student has no late check-in waiting for their arrival.");
        }
        int released = doorCodes.lateArrived(a.id(), user.userId());
        audit.record("LATE_CHECK_IN_ARRIVED", AuditLog.Tone.INFO, "Allocation", a.id(),
                "Room " + bed.roomCode() + " · Bed " + bed.bedLabel(),
                Map.of("expected", DAY.format(late.heldUntil(store.today()).get()), "doorCodeReleased", released > 0));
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
        LocalDate today = store.today();
        List<Check> checks = new ArrayList<>();
        checks.add(new Check("Bed allocated for " + term.name(), true));
        if (a.residentAt() == null && jdbc.sql("SELECT " + DoorCodeRelease.BED_OCCUPIED
                + " FROM asg_allocation a WHERE a.id = :id").param("id", a.id()).query(Boolean.class).single()) {
            checks.add(new Check("Bed is free", false, "Check the student who lives in this Bed out first."));
        }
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
        return new Person(student == null ? null : student.name(), student == null ? null : student.studentCode(),
                bed.roomCode(), bed.bedLabel(), "Block " + bed.block(), bed.floor(), status, checks,
                due.map(d -> new Owes(d.balance(), d.utilityDeposit())).orElse(null), a.checkedInAt(), items,
                h == null ? null : HandoverCore.code(h.id()), handoverStatus, h == null ? null : h.comparison(),
                handoverSource, doorCodeAt != null, doorCodeAt, utilFrom,
                h == null ? null : h.electricity(), h == null ? null : h.water(),
                lateRecord == null ? null : lateLabel(lateRecord.status()),
                lateRecord == null ? null : lateRecord.deadline(),
                lateRecord == null ? null : lateRecord.requestedFor(),
                lateRecord == null ? null : lateRecord.reason(), heldUntil.orElse(null));
    }

    private static String lateLabel(String status) {
        return switch (status) {
            case "APPROVED" -> "Approved";
            case "PENDING" -> "Pending";
            case "REJECTED" -> "Rejected";
            default -> status;
        };
    }

    private static LateInfo lateRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new LateInfo(rs.getLong("allocation_id"), rs.getString("status"),
                rs.getObject("requested_for", LocalDate.class), rs.getObject("deadline", LocalDate.class),
                rs.getString("reason"), rs.getTimestamp("arrived_at") == null ? null : rs.getTimestamp("arrived_at").toInstant());
    }

    private Optional<LateInfo> lateInfoOf(long allocationId) {
        return jdbc.sql("""
                SELECT allocation_id, status, requested_for, deadline, reason, arrived_at
                FROM asg_late_check_in WHERE allocation_id = :id ORDER BY created_at DESC, id DESC LIMIT 1
                """).param("id", allocationId).query((rs, i) -> lateRow(rs)).optional();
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
                .query((rs, i) -> lateRow(rs)).list().forEach(l -> map.put(l.allocationId(), l));
        return map;
    }

    private Map<Long, HandoverSummary> handovers(List<Long> allocationIds) {
        if (allocationIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, HandoverSummary> map = new HashMap<>();
        jdbc.sql("""
                SELECT DISTINCT ON (allocation_id) id, allocation_id, status, source, comparison, opened_at,
                       submitted_at, finalized_at, utility_from,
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
                        DeskStore.instant(rs, "opened_at"), DeskStore.instant(rs, "submitted_at"), DeskStore.instant(rs, "finalized_at"),
                        DeskStore.instant(rs, "utility_from"), rs.getBigDecimal("electricity"), rs.getBigDecimal("water")))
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
                .param("id", Long.parseLong(id)).query(DeskStore::alloc).optional();
    }

    /** The student's active Allocation in the Term; without a Term, the latest one not checked in yet. */
    private Optional<Alloc> activeOf(long studentId, Long termId, boolean lock) {
        return jdbc.sql("SELECT * FROM asg_allocation WHERE student_id = :student AND status = 'ACTIVE'"
                + (termId != null ? " AND term_id = :term" : "")
                + " ORDER BY checked_in_at IS NULL DESC, allocated_at DESC LIMIT 1" + (lock ? " FOR UPDATE" : ""))
                .params(termId != null ? Map.of("student", studentId, "term", termId) : Map.of("student", studentId))
                .query(DeskStore::alloc).optional();
    }

    /** By name among the Term's Allocations in scope; several matches ask for the student code. */
    private Optional<Alloc> byName(long termId, Set<Long> scope, String name) {
        List<Placed> placed = active(termId, scope);
        Map<Long, String> names = users.displayNames(placed.stream().map(p -> p.alloc().studentId()).toList());
        String needle = DeskStore.fold(name);
        List<Alloc> matches = placed.stream().map(Placed::alloc)
                .filter(a -> names.get(a.studentId()) != null && DeskStore.fold(names.get(a.studentId())).contains(needle))
                .toList();
        if (matches.size() > 1) {
            throw ApiException.conflict("MANY_MATCHES", matches.size()
                    + " students match this name. Type the student code or scan the pass.");
        }
        return matches.stream().findFirst();
    }

    /** Active Allocations of the Term with Beds in scope. */
    private List<Placed> active(long termId, Set<Long> scope) {
        List<Alloc> list = jdbc.sql("SELECT * FROM asg_allocation WHERE term_id = :term AND status = 'ACTIVE'")
                .param("term", termId).query(DeskStore::alloc).list();
        Map<Long, Inventory.BedSlot> beds = inventory.beds(termId, list.stream().map(Alloc::bedId).toList());
        return list.stream().filter(a -> beds.get(a.bedId()) != null && scope.contains(beds.get(a.bedId()).buildingId()))
                .map(a -> new Placed(a, beds.get(a.bedId()), null, null, null)).toList();
    }
}
