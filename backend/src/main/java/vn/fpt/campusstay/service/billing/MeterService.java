package vn.fpt.campusstay.service.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.security.BlockSelection;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.billing.RoomStays;
import vn.fpt.campusstay.service.setting.Catalog;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.setting.UtilityPolicy;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.common.file.SheetFile;
import vn.fpt.campusstay.common.file.XlsxFile;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.dto.PageQuery;

/**
 * Meter readings and Utility Invoices per Block and calendar month. Staff enter
 * (or import) each occupied Room's readings; a reading far above the Room's
 * usual use is flagged "Check value" until confirmed. Closing the period
 * splits each Room's cost between its residents ({@link UtilitySplit}) and
 * issues one Utility Invoice per student; students who checked out during the
 * period were already settled from their Utility Deposit.
 */
@Service
public class MeterService {

    public record PeriodItem(String id, String label, boolean closed) {
    }

    public record Periods(List<PeriodItem> items) {
    }

    public record PeriodRef(String id, String label, boolean closed, Instant dueAt) {
    }

    public record Cut(LocalDate date, BigDecimal value) {
    }

    public record Meter(BigDecimal previous, LocalDate previousDate, BigDecimal current, Cut cut) {
    }

    public record ReadingItem(String room, String roomTypeName, String roomClassName, int residents, Meter electricity,
            Meter water, String status) {
    }

    public record Summary(long roomsDue, long entered, long missing, long segments) {
    }

    public record ReadingsPage(PeriodRef period, Summary summary, List<ReadingItem> items, long total) {
    }

    public record SegmentView(LocalDate from, LocalDate to, int residents, BigDecimal kwh, BigDecimal m3,
            long electricityCost, long waterCost) {
    }

    public record ShareView(String label, long amount) {
    }

    public record RoomReading(String room, String roomTypeName, String roomClassName, int residents, Meter electricity,
            Meter water, String status, long priceKwh, long priceM3, long freeKwhPerPerson, long freeM3PerPerson,
            String roundingNote, List<SegmentView> segments,
            List<ShareView> shares) {
    }

    /** @param skipped lines left blank (Rooms read later) */
    public record Imported(int imported, int skipped) {
    }

    public record Closed(int invoicesIssued) {
    }

    private record Period(long id, long buildingId, String label, LocalDate start, LocalDate end, Instant dueAt,
            Instant closedAt) {

        Instant from() {
            return start.atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant();
        }

        Instant to() {
            return end.plusDays(1).atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant();
        }
    }

    private record Reading(long id, long roomId, BigDecimal electricityPrev, BigDecimal electricityCurr,
            BigDecimal waterPrev, BigDecimal waterCurr, String status) {
    }

    private record CutRow(LocalDate day, Instant at, BigDecimal electricity, BigDecimal water) {
    }

    private record Room(long id, String code, long typeId, long classId) {
    }

    private static final Map<String, String> STATUSES = Map.of("MISSING", "Missing", "ENTERED", "Entered",
            "CHECK_VALUE", "Check value", "CONFIRMED", "Confirmed");
    private static final DateTimeFormatter LABEL = DateTimeFormatter.ofPattern("MM/yyyy");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM");
    /** A month's use more than this many times the Room's previous month is flagged for a second look. */
    private static final BigDecimal CHECK_FACTOR = BigDecimal.valueOf(3);

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final Inventory inventory;
    private final Catalog catalog;
    private final RoomStays stays;
    private final UserDirectory users;
    private final UtilityPolicy utility;
    private final JdbcBilling billing;
    private final AuditLog audit;
    private final Parameters parameters;
    private final Clock clock;

    public MeterService(JdbcClient jdbc, CurrentUser currentUser, BlockScope blockScope, Inventory inventory,
            Catalog catalog, RoomStays stays, UserDirectory users, UtilityPolicy utility, JdbcBilling billing,
            AuditLog audit, Parameters parameters, Clock clock) {
        this.parameters = parameters;
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.inventory = inventory;
        this.catalog = catalog;
        this.stays = stays;
        this.users = users;
        this.utility = utility;
        this.billing = billing;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- periods

    /** The Block's periods, newest first; the current month's period is opened on first use. */
    @Transactional
    public Periods periods(String block) {
        long building = building(block);
        LocalDate today = LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE));
        LocalDate start = today.withDayOfMonth(1);
        LocalDate end = today.withDayOfMonth(today.lengthOfMonth());
        Instant due = end.plusDays(1 + utility.prices().paymentDueDays()).atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant();
        jdbc.sql("""
                INSERT INTO bil_meter_period (building_id, label, period_start, period_end, due_at)
                VALUES (:b, :label, :start, :end, :due) ON CONFLICT (building_id, period_start) DO NOTHING
                """).param("b", building).param("label", LABEL.format(start)).param("start", start).param("end", end)
                .param("due", Timestamp.from(due)).update();
        return new Periods(jdbc.sql("SELECT * FROM bil_meter_period WHERE building_id = :b ORDER BY period_start DESC")
                .param("b", building).query(MeterService::period).list().stream()
                .map(p -> new PeriodItem(String.valueOf(p.id()), p.label(), p.closedAt() != null)).toList());
    }

    // ---------------------------------------------------------------- readings

    /** @param status a status label (Missing, Entered, Check value, Confirmed) */
    @Transactional
    public ReadingsPage readings(String periodId, String status, PageQuery page) {
        Period p = period(periodId, false);
        Map<Long, Room> rooms = rooms(p.buildingId());
        if (p.closedAt() == null) {
            ensureRows(p, rooms);
        }
        List<Reading> rows = rows(p.id());
        Map<Long, List<CutRow>> cuts = cuts(rows.stream().map(Reading::roomId).toList(), p);
        Map<Long, Long> residents = stays.stays(rows.stream().map(Reading::roomId).toList(), p.from(), p.to()).stream()
                .collect(Collectors.groupingBy(RoomStays.Stay::roomId,
                        Collectors.collectingAndThen(Collectors.mapping(RoomStays.Stay::studentId, Collectors.toSet()),
                                s -> (long) s.size())));
        String code = status == null || status.isBlank() ? null : STATUSES.entrySet().stream()
                .filter(e -> e.getValue().equalsIgnoreCase(status.trim())).map(Map.Entry::getKey).findFirst()
                .orElseThrow(() -> FieldErrors.single("status", "Choose Missing, Entered, Check value or Confirmed."));
        Names names = names();
        List<ReadingItem> items = rows.stream().filter(r -> code == null || r.status().equals(code))
                .sorted(Comparator.comparing(r -> rooms.get(r.roomId()).code()))
                .map(r -> item(r, rooms.get(r.roomId()), residents.getOrDefault(r.roomId(), 0L).intValue(),
                        cuts.getOrDefault(r.roomId(), List.of()), names, p.start().minusDays(1)))
                .toList();
        long missing = rows.stream().filter(r -> r.status().equals("MISSING")).count();
        Summary summary = new Summary(rows.size(), rows.size() - missing, missing,
                cuts.values().stream().mapToLong(List::size).sum());
        return new ReadingsPage(ref(p), summary, items.stream().skip(page.offset()).limit(page.limit()).toList(),
                items.size());
    }

    @Transactional(readOnly = true)
    public RoomReading room(String periodId, String roomCode) {
        Period p = period(periodId, false);
        Map<Long, Room> rooms = rooms(p.buildingId());
        Reading r = reading(p, rooms, roomCode);
        Room room = rooms.get(r.roomId());
        List<CutRow> cuts = cuts(List.of(r.roomId()), p).getOrDefault(r.roomId(), List.of());
        List<RoomStays.Stay> residents = stays.stays(List.of(r.roomId()), p.from(), p.to());
        UtilityPolicy.Prices prices = utility.prices();
        ReadingItem item = item(r, room, (int) residents.stream().map(RoomStays.Stay::studentId).distinct().count(), cuts,
                names(), p.start().minusDays(1));
        UtilitySplit.Result split = UtilitySplit.split(points(p, r, cuts), residentsOf(residents), prices, p.from(),
                p.to());
        Map<Long, String> who = users.displayNames(split.shares().stream().map(UtilitySplit.Share::studentId).toList());
        return new RoomReading(item.room(), item.roomTypeName(), item.roomClassName(), item.residents(),
                item.electricity(), item.water(), item.status(), prices.priceKwh(), prices.priceM3(), prices.freeKwh(),
                prices.freeM3(),
                roundingNote(prices), split.segments().stream().map(MeterService::segment).toList(),
                split.shares().stream().map(s -> new ShareView(who.get(s.studentId())
                        + (s.settled() ? " (settled at check-out)" : ""), s.amount())).toList());
    }

    @Transactional
    public void save(String periodId, String roomCode, BigDecimal electricity, BigDecimal water) {
        AuthenticatedUser user = currentUser.require(Role.STAFF, Role.MANAGER);
        Period p = period(periodId, true);
        open(p);
        Map<Long, Room> rooms = rooms(p.buildingId());
        Reading r = reading(p, rooms, roomCode);
        apply(p, r, electricity, water, user.userId());
    }

    @Transactional
    public void confirm(String periodId, String roomCode) {
        AuthenticatedUser user = currentUser.require(Role.STAFF, Role.MANAGER);
        Period p = period(periodId, true);
        open(p);
        Reading r = reading(p, rooms(p.buildingId()), roomCode);
        if (r.status().equals("MISSING")) {
            throw ApiException.conflict("READING_MISSING", "Enter the reading before you confirm it.");
        }
        jdbc.sql("UPDATE bil_meter_reading SET status = 'CONFIRMED', confirmed_by = :by, confirmed_at = :now WHERE id = :id")
                .param("by", user.userId()).param("now", Timestamp.from(Instant.now(clock))).param("id", r.id()).update();
    }

    /**
     * The file to fill in (A-59): one line per Room due in the period with its previous values, the readings entered
     * so far filled in. Given as XLSX: Excel set to Vietnamese opens a comma CSV as one column.
     */
    @Transactional
    public byte[] template(String periodId) {
        currentUser.require(Role.STAFF, Role.MANAGER);
        Period p = period(periodId, false);
        Map<Long, Room> rooms = rooms(p.buildingId());
        if (p.closedAt() == null) {
            ensureRows(p, rooms);
        }
        List<List<String>> table = new ArrayList<>();
        table.add(List.of("room", "electricity", "water", "previous electricity", "previous water"));
        rows(p.id()).stream().sorted(Comparator.comparing(r -> rooms.get(r.roomId()).code())).forEach(r -> table.add(List.of(
                rooms.get(r.roomId()).code(), plain(r.electricityCurr()), plain(r.waterCurr()),
                plain(r.electricityPrev()), plain(r.waterPrev()))));
        return XlsxFile.of("Readings " + p.label().replace('/', '-'), table);
    }

    /**
     * The template filled in, as XLSX or CSV (comma, semicolon or tab): the columns room, electricity and water by
     * their header (also ph\u00F2ng, \u0111i\u1EC7n, n\u01B0\u1EDBc), or the first three columns of a file without a header. Lines whose two
     * readings are blank are skipped (Rooms read later); every other line is checked before any is saved.
     */
    @Transactional
    public Imported importCsv(String periodId, String fileName, byte[] file) {
        AuthenticatedUser user = currentUser.require(Role.STAFF, Role.MANAGER);
        Period p = period(periodId, true);
        open(p);
        if (file == null || file.length == 0) {
            throw FieldErrors.single("file", "Choose the filled template (XLSX or CSV).");
        }
        Map<Long, Room> rooms = rooms(p.buildingId());
        ensureRows(p, rooms);
        Map<String, Reading> byRoom = new HashMap<>();
        rows(p.id()).forEach(r -> byRoom.put(rooms.get(r.roomId()).code().toUpperCase(Locale.ROOT), r));
        List<List<String>> table = SheetFile.rows(fileName, file);
        List<String> header = table.isEmpty() ? List.of() : table.getFirst().stream().map(SheetFile::key).toList();
        int roomColumn = column(header, "room", "phong", "maphong");
        int electricityColumn = column(header, "electricity", "dien", "sodien", "chisodien");
        int waterColumn = column(header, "water", "nuoc", "sonuoc", "chisonuoc");
        boolean headed = roomColumn >= 0 && electricityColumn >= 0 && waterColumn >= 0;
        if (!headed) {
            roomColumn = 0;
            electricityColumn = 1;
            waterColumn = 2;
        }
        record Line(Reading reading, BigDecimal electricity, BigDecimal water) {
        }
        List<Line> lines = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        int skipped = 0;
        for (int i = headed ? 1 : 0; i < table.size(); i++) {
            List<String> row = table.get(i);
            String code = cell(row, roomColumn);
            String e = cell(row, electricityColumn);
            String w = cell(row, waterColumn);
            if (code.isEmpty() && e.isEmpty() && w.isEmpty()) {
                continue;
            }
            if (e.isEmpty() && w.isEmpty()) {
                skipped++;
                continue;
            }
            Reading r = byRoom.get(code.toUpperCase(Locale.ROOT));
            BigDecimal ev = number(e);
            BigDecimal wv = number(w);
            if (r == null) {
                problems.add("Line " + (i + 1) + ": the Room is not in this period.");
            } else if (ev == null || wv == null) {
                problems.add("Line " + (i + 1) + ": enter two readings.");
            } else {
                lines.add(new Line(r, ev, wv));
            }
        }
        if (!problems.isEmpty()) {
            throw FieldErrors.single("file", String.join(" ", problems.subList(0, Math.min(5, problems.size()))));
        }
        if (lines.isEmpty() && skipped == 0) {
            throw FieldErrors.single("file", "The file has no readings.");
        }
        for (Line l : lines) {
            apply(p, l.reading(), l.electricity(), l.water(), user.userId());
        }
        return new Imported(lines.size(), skipped);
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

    private static String plain(BigDecimal value) {
        return value == null ? "" : value.stripTrailingZeros().toPlainString();
    }

    /** Issues the period's Utility Invoices; every Room needs a reading and no value may wait for a check. */
    @Transactional
    public Closed close(String periodId) {
        AuthenticatedUser user = currentUser.require(Role.STAFF, Role.MANAGER);
        Period p = period(periodId, true);
        open(p);
        if (!LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE)).isAfter(p.end())
                && !parameters.boolValue("utility.close_before_month_end")) {
            throw ApiException.conflict("PERIOD_NOT_ENDED",
                    "This month has not ended yet. Close it from the first day of next month.");
        }
        Map<Long, Room> rooms = rooms(p.buildingId());
        ensureRows(p, rooms);
        List<Reading> rows = rows(p.id());
        long missing = rows.stream().filter(r -> r.status().equals("MISSING")).count();
        if (missing > 0) {
            throw ApiException.conflict("READINGS_MISSING", missing + (missing == 1 ? " Room has" : " Rooms have")
                    + " no reading yet.");
        }
        long check = rows.stream().filter(r -> r.status().equals("CHECK_VALUE")).count();
        if (check > 0) {
            throw ApiException.conflict("READINGS_TO_CHECK", "Confirm the " + check
                    + (check == 1 ? " reading" : " readings") + " marked Check value first.");
        }
        UtilityPolicy.Prices prices = utility.prices();
        Map<Long, List<CutRow>> cuts = cuts(rows.stream().map(Reading::roomId).toList(), p);
        List<RoomStays.Stay> all = stays.stays(rows.stream().map(Reading::roomId).toList(), p.from(), p.to());
        int issued = 0;
        for (Reading r : rows) {
            Room room = rooms.get(r.roomId());
            List<CutRow> roomCuts = cuts.getOrDefault(r.roomId(), List.of());
            List<RoomStays.Stay> roomStays = all.stream().filter(s -> s.roomId() == r.roomId()).toList();
            UtilitySplit.Result split = UtilitySplit.split(points(p, r, roomCuts), residentsOf(roomStays), prices,
                    p.from(), p.to());
            // Each student's latest stay in the Room decides, as for a check-out (UtilitySplit).
            Map<Long, RoomStays.Stay> latest = roomStays.stream().collect(Collectors.toMap(RoomStays.Stay::studentId,
                    s -> s, (a, b) -> a.from().isAfter(b.from()) ? a : b));
            for (UtilitySplit.Share share : split.shares()) {
                RoomStays.Stay last = latest.get(share.studentId());
                if (!share.settled() && last != null && last.noCheckOut() && share.amount() > 0) {
                    // Spec 2026-12-06 R2: no Utility Invoice; the share waits for the settlement below.
                    jdbc.sql("""
                            INSERT INTO bil_deferred_utility (allocation_id, student_id, period_id, room_id, amount)
                            VALUES (:a, :s, :p, :r, :amount) ON CONFLICT (allocation_id, period_id) DO NOTHING
                            """).param("a", last.allocationId()).param("s", share.studentId()).param("p", p.id())
                            .param("r", r.roomId()).param("amount", share.amount()).update();
                    continue;
                }
                if (share.settled() || (last != null && last.noCheckOut()) || share.amount() <= 0) {
                    continue;
                }
                billing.issueUtility(share.termId(), share.studentId(), share.allocationId(),
                        p.buildingId(), p.label(), share.amount(),
                        List.of(Map.of("label", "Electricity and water · Room " + room.code(), "amount", share.amount())),
                        breakdown(split, share, room.code(), prices), p.dueAt(),
                        "Room " + room.code() + " · " + p.label());
                issued++;
            }
            for (RoomStays.Stay s : latest.values()) {
                if (s.noCheckOut() && s.to() != null && !s.to().isAfter(p.to())) {
                    billing.settleNoCheckOut(s, stays.allocationsOfStay(s.allocationId()), p.buildingId(), room.code());
                }
            }
        }
        // A stay the job ended inside a month closed before it ran: this close settles it (once).
        for (RoomStays.Stay s : stays.endedWithoutCheckOut(rooms.keySet(), p.from().minus(Duration.ofDays(92)),
                p.from())) {
            billing.settleNoCheckOut(s, stays.allocationsOfStay(s.allocationId()), p.buildingId(),
                    rooms.get(s.roomId()).code());
        }
        jdbc.sql("UPDATE bil_meter_period SET closed_at = :now, closed_by = :by WHERE id = :id")
                .param("now", Timestamp.from(Instant.now(clock))).param("by", user.userId()).param("id", p.id()).update();
        audit.record("METER_PERIOD_CLOSED", AuditLog.Tone.SUCCESS, "Meter period", p.id(), p.label(),
                Map.of("invoices", issued));
        return new Closed(issued);
    }

    // ---------------------------------------------------------------- helpers

    private void apply(Period p, Reading r, BigDecimal electricity, BigDecimal water, long by) {
        FieldErrors errors = new FieldErrors();
        errors.check(electricity != null && electricity.signum() >= 0, "electricity", "Enter the electricity reading.");
        errors.check(water != null && water.signum() >= 0, "water", "Enter the water reading.");
        errors.throwIfAny();
        boolean baseline = previousValue(r.roomId(), p.start()).isEmpty();
        List<CutRow> roomCuts = cuts(List.of(r.roomId()), p).getOrDefault(r.roomId(), List.of());
        BigDecimal eFloor = roomCuts.isEmpty() ? r.electricityPrev() : roomCuts.getLast().electricity();
        BigDecimal wFloor = roomCuts.isEmpty() ? r.waterPrev() : roomCuts.getLast().water();
        if (!baseline || !roomCuts.isEmpty()) {
            NumberFormat number = NumberFormat.getNumberInstance(Locale.US);
            errors.check(electricity.compareTo(eFloor) >= 0, "electricity",
                    "The reading is lower than the last one (" + number.format(eFloor) + " kWh).");
            errors.check(water.compareTo(wFloor) >= 0, "water",
                    "The reading is lower than the last one (" + number.format(wFloor) + " m³).");
            errors.throwIfAny();
        }
        BigDecimal ePrev = baseline && roomCuts.isEmpty() ? electricity : r.electricityPrev();
        BigDecimal wPrev = baseline && roomCuts.isEmpty() ? water : r.waterPrev();
        // A cut taken after the period (a check-out on the 1st) caps the reading entered later (BE-APP-BIL-07).
        jdbc.sql("""
                SELECT cut_date, created_at, electricity, water FROM bil_meter_cut
                WHERE room_id = :room AND cut_date > :end ORDER BY cut_date, created_at LIMIT 1
                """).param("room", r.roomId()).param("end", p.end())
                .query((rs, i) -> new CutRow(rs.getObject("cut_date", LocalDate.class),
                        rs.getTimestamp("created_at").toInstant(), rs.getBigDecimal("electricity"), rs.getBigDecimal("water")))
                .optional().ifPresent(after -> {
                    NumberFormat number = NumberFormat.getNumberInstance(Locale.US);
                    errors.check(electricity.compareTo(after.electricity()) <= 0, "electricity",
                            "The reading is higher than the cut of " + DAY.format(after.day()) + " ("
                                    + number.format(after.electricity()) + " kWh).");
                    errors.check(water.compareTo(after.water()) <= 0, "water",
                            "The reading is higher than the cut of " + DAY.format(after.day()) + " ("
                                    + number.format(after.water()) + " m³).");
                    errors.throwIfAny();
                });
        Use last = lastUse(r.roomId(), p.start());
        BigDecimal use = electricity.subtract(ePrev);
        BigDecimal waterUse = water.subtract(wPrev);
        // water is checked like electricity: a leak or 4,500 typed for 45 needs a second look (BE-APP-BIL-16)
        boolean high = last != null && (exceeds(use, last.electricity()) || exceeds(waterUse, last.water()));
        String status = high ? "CHECK_VALUE" : "ENTERED";
        jdbc.sql("""
                UPDATE bil_meter_reading SET electricity_prev = :ePrev, electricity_curr = :e, water_prev = :wPrev,
                       water_curr = :w, status = :status, entered_by = :by, entered_at = :now, confirmed_by = NULL,
                       confirmed_at = NULL
                WHERE id = :id
                """).param("ePrev", ePrev).param("e", electricity).param("wPrev", wPrev).param("w", water)
                .param("status", status).param("by", by).param("now", Timestamp.from(Instant.now(clock)))
                .param("id", r.id()).update();
    }

    /** One reading row per Room someone lived in during the period, starting from the Room's last value. */
    private void ensureRows(Period p, Map<Long, Room> rooms) {
        Set<Long> occupied = stays.stays(rooms.keySet(), p.from(), p.to()).stream().map(RoomStays.Stay::roomId)
                .collect(Collectors.toSet());
        Set<Long> existing = Set.copyOf(jdbc.sql("SELECT room_id FROM bil_meter_reading WHERE period_id = :p")
                .param("p", p.id()).query(Long.class).list());
        for (long room : occupied) {
            if (existing.contains(room)) {
                continue;
            }
            BigDecimal[] prev = previousValue(room, p.start()).orElse(new BigDecimal[] { BigDecimal.ZERO, BigDecimal.ZERO });
            jdbc.sql("""
                    INSERT INTO bil_meter_reading (period_id, room_id, electricity_prev, water_prev)
                    VALUES (:p, :room, :e, :w) ON CONFLICT (period_id, room_id) DO NOTHING
                    """).param("p", p.id()).param("room", room).param("e", prev[0]).param("w", prev[1]).update();
        }
    }

    /** The Room's last value before the period: an earlier period's reading or a reading at a resident change. */
    private Optional<BigDecimal[]> previousValue(long roomId, LocalDate before) {
        return jdbc.sql("""
                SELECT electricity, water FROM (
                    SELECT p.period_end AS day, r.electricity_curr AS electricity, r.water_curr AS water, 0 AS rank
                    FROM bil_meter_reading r JOIN bil_meter_period p ON p.id = r.period_id
                    WHERE r.room_id = :room AND p.period_end < :before AND r.electricity_curr IS NOT NULL
                    UNION ALL
                    SELECT cut_date, electricity, water, 1 FROM bil_meter_cut WHERE room_id = :room AND cut_date < :before
                ) x ORDER BY day DESC, rank DESC LIMIT 1
                """).param("room", roomId).param("before", before)
                .query((rs, i) -> new BigDecimal[] { rs.getBigDecimal("electricity"), rs.getBigDecimal("water") })
                .optional();
    }

    /** kWh the Room used in the latest earlier period, or null. */
    private record Use(BigDecimal electricity, BigDecimal water) {
    }

    private static boolean exceeds(BigDecimal use, BigDecimal last) {
        return last != null && last.signum() > 0 && use.compareTo(last.multiply(CHECK_FACTOR)) > 0;
    }

    private Use lastUse(long roomId, LocalDate before) {
        return jdbc.sql("""
                SELECT r.electricity_curr - r.electricity_prev AS e, r.water_curr - r.water_prev AS w
                FROM bil_meter_reading r JOIN bil_meter_period p ON p.id = r.period_id
                WHERE r.room_id = :room AND p.period_end < :before AND r.electricity_curr IS NOT NULL
                ORDER BY p.period_end DESC LIMIT 1
                """).param("room", roomId).param("before", before)
                .query((rs, i) -> new Use(rs.getBigDecimal("e"), rs.getBigDecimal("w"))).optional().orElse(null);
    }

    private static List<UtilitySplit.Point> points(Period p, Reading r, List<CutRow> cuts) {
        List<UtilitySplit.Point> points = new ArrayList<>();
        points.add(new UtilitySplit.Point(p.start(), p.from(), r.electricityPrev(), r.waterPrev()));
        cuts.forEach(c -> points.add(new UtilitySplit.Point(c.day(), c.at(), c.electricity(), c.water())));
        if (r.electricityCurr() != null && r.waterCurr() != null) {
            points.add(new UtilitySplit.Point(p.end(), p.to(), r.electricityCurr(), r.waterCurr()));
        }
        return points;
    }

    private static List<UtilitySplit.Resident> residentsOf(List<RoomStays.Stay> stays) {
        return stays.stream().map(s -> new UtilitySplit.Resident(s.studentId(), s.allocationId(), s.termId(), s.from(),
                s.to(), s.checkedOut())).toList();
    }

    /** The breakdown kept on a Utility Invoice; package-private for its unit test. */
    static Map<String, Object> breakdown(UtilitySplit.Result split, UtilitySplit.Share mine, String room,
            UtilityPolicy.Prices prices) {
        long studentId = mine.studentId();
        List<Map<String, Object>> segments = new ArrayList<>();
        long subtotal = 0;
        for (UtilitySplit.Segment s : split.segments()) {
            long share = s.shares().getOrDefault(studentId, BigDecimal.ZERO).setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();
            subtotal += share;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("from", s.from().toString());
            m.put("to", s.to().toString());
            m.put("note", DAY.format(s.from()) + " – " + DAY.format(s.to()));
            m.put("residents", s.residents());
            m.put("kwh", s.kwh());
            m.put("m3", s.m3());
            m.put("electricityCost", s.electricityCost());
            m.put("waterCost", s.waterCost());
            m.put("share", share);
            segments.add(m);
        }
        long discount = mine.discount().setScale(0, RoundingMode.HALF_UP).longValueExact();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("room", room);
        result.put("segments", segments);
        result.put("subtotal", Math.max(0, subtotal - discount));
        result.put("allowance", allowance(mine, prices, discount));
        result.put("roundingNote", roundingNote(prices));
        result.put("priceKwh", prices.priceKwh());
        result.put("priceM3", prices.priceM3());
        return result;
    }

    /** What the student used, the free part taken off and what is charged; null when there is no free allowance. */
    private static Map<String, Object> allowance(UtilitySplit.Share mine, UtilityPolicy.Prices prices, long discount) {
        if (prices.freeKwh() == 0 && prices.freeM3() == 0) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("freeKwhPerPerson", prices.freeKwh());
        m.put("freeM3PerPerson", prices.freeM3());
        m.put("kwh", units(mine.kwh()));
        m.put("m3", units(mine.m3()));
        m.put("freeKwh", units(mine.freeKwh()));
        m.put("freeM3", units(mine.freeM3()));
        m.put("chargedKwh", units(mine.kwh().subtract(mine.freeKwh()).max(BigDecimal.ZERO)));
        m.put("chargedM3", units(mine.m3().subtract(mine.freeM3()).max(BigDecimal.ZERO)));
        m.put("discount", discount);
        return m;
    }

    private static BigDecimal units(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String roundingNote(UtilityPolicy.Prices prices) {
        long rounded = prices.round(1);
        return rounded <= 1 ? "Shares are not rounded."
                : "Each share is rounded up to " + NumberFormat.getIntegerInstance(Locale.US).format(rounded) + " VND.";
    }

    private static SegmentView segment(UtilitySplit.Segment s) {
        return new SegmentView(s.from(), s.to(), s.residents(), s.kwh(), s.m3(), s.electricityCost(), s.waterCost());
    }

    private ReadingItem item(Reading r, Room room, int residents, List<CutRow> cuts, Names names, LocalDate prevDate) {
        CutRow cut = cuts.isEmpty() ? null : cuts.getLast();
        return new ReadingItem(room.code(), names.types().get(room.typeId()), names.classes().get(room.classId()),
                residents,
                new Meter(r.electricityPrev(), prevDate, r.electricityCurr(), cut == null ? null : new Cut(cut.day(), cut.electricity())),
                new Meter(r.waterPrev(), prevDate, r.waterCurr(), cut == null ? null : new Cut(cut.day(), cut.water())),
                STATUSES.get(r.status()));
    }

    private Map<Long, List<CutRow>> cuts(List<Long> roomIds, Period p) {
        Map<Long, List<CutRow>> result = new HashMap<>();
        if (roomIds.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                SELECT mc.room_id, mc.cut_date,
                       coalesce(
                           CASE WHEN mc.reason = 'CHECK_IN' AND a.id IS NOT NULL
                                THEN greatest(coalesce(a.utility_from, a.resident_at), a.allocated_at)
                           END,
                           mc.created_at
                       ) AS cut_at,
                       mc.electricity, mc.water
                FROM bil_meter_cut mc
                LEFT JOIN asg_allocation a ON a.id = mc.allocation_id
                WHERE mc.room_id IN (:rooms) AND mc.cut_date >= :start AND mc.cut_date <= :end
                ORDER BY mc.cut_date, cut_at, mc.id
                """).param("rooms", roomIds).param("start", p.start()).param("end", p.end())
                .query((rs, i) -> Map.entry(rs.getLong("room_id"), new CutRow(rs.getObject("cut_date", LocalDate.class),
                        rs.getTimestamp("cut_at").toInstant(), rs.getBigDecimal("electricity"),
                        rs.getBigDecimal("water"))))
                .list().forEach(e -> result.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        return result;
    }

    private List<Reading> rows(long periodId) {
        return jdbc.sql("SELECT * FROM bil_meter_reading WHERE period_id = :p").param("p", periodId)
                .query((rs, i) -> new Reading(rs.getLong("id"), rs.getLong("room_id"), rs.getBigDecimal("electricity_prev"),
                        rs.getBigDecimal("electricity_curr"), rs.getBigDecimal("water_prev"),
                        rs.getBigDecimal("water_curr"), rs.getString("status")))
                .list();
    }

    private Reading reading(Period p, Map<Long, Room> rooms, String roomCode) {
        Room room = rooms.values().stream().filter(r -> r.code().equalsIgnoreCase(roomCode == null ? "" : roomCode.trim()))
                .findFirst().orElseThrow(() -> ApiException.notFound("Room " + roomCode + " is not in this Block."));
        return rows(p.id()).stream().filter(r -> r.roomId() == room.id()).findFirst()
                .orElseThrow(() -> ApiException.notFound("Room " + room.code() + " has no reading in this period."));
    }

    private Map<Long, Room> rooms(long buildingId) {
        Map<Long, Room> rooms = new LinkedHashMap<>();
        inventory.bedsOfBuilding(buildingId).forEach(b -> rooms.putIfAbsent(b.roomId(),
                new Room(b.roomId(), b.roomCode(), b.roomTypeId(), b.roomClassId())));
        return rooms;
    }

    private Period period(String id, boolean lock) {
        Period p = parse(id).flatMap(n -> jdbc.sql("SELECT * FROM bil_meter_period WHERE id = :id" + (lock ? " FOR UPDATE" : ""))
                .param("id", n).query(MeterService::period).optional())
                .orElseThrow(() -> ApiException.notFound("This period does not exist."));
        blockScope.check(p.buildingId());
        return p;
    }

    private static void open(Period p) {
        if (p.closedAt() != null) {
            throw ApiException.conflict("PERIOD_CLOSED", "This period is closed: its Invoices are issued.");
        }
    }

    private long building(String block) {
        BlockSelection selection = blockScope.resolve(block);
        if (!selection.single()) {
            throw FieldErrors.single("block", "Choose a Block.");
        }
        return selection.singleId();
    }

    private record Names(Map<Long, String> types, Map<Long, String> classes) {
    }

    private Names names() {
        return new Names(
                catalog.roomTypes().stream().collect(Collectors.toMap(Catalog.RoomTypeInfo::id, Catalog.RoomTypeInfo::name)),
                catalog.roomClasses().stream()
                        .collect(Collectors.toMap(Catalog.RoomClassInfo::id, Catalog.RoomClassInfo::name)));
    }

    private static PeriodRef ref(Period p) {
        return new PeriodRef(String.valueOf(p.id()), p.label(), p.closedAt() != null, p.dueAt());
    }

    private static BigDecimal number(String cell) {
        try {
            BigDecimal value = new BigDecimal(cell.trim());
            return value.signum() < 0 || value.stripTrailingZeros().scale() > 1 ? null : value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Optional<Long> parse(String value) {
        if (value == null || value.isBlank() || value.length() > 18 || !value.trim().chars().allMatch(Character::isDigit)) {
            return Optional.empty();
        }
        return Optional.of(Long.parseLong(value.trim()));
    }

    private static Period period(ResultSet rs, int i) throws SQLException {
        Timestamp closed = rs.getTimestamp("closed_at");
        return new Period(rs.getLong("id"), rs.getLong("building_id"), rs.getString("label"),
                rs.getObject("period_start", LocalDate.class), rs.getObject("period_end", LocalDate.class),
                rs.getTimestamp("due_at").toInstant(), closed == null ? null : closed.toInstant());
    }
}
