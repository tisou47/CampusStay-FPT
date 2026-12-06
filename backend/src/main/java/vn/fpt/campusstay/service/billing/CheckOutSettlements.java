package vn.fpt.campusstay.service.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.setting.UtilityPolicy;
import vn.fpt.campusstay.exception.FieldErrors;

/**
 * The Utility Deposit settlement at check-out: the unpaid Utility and damage Invoices are taken from it. One whose
 * claim waits for a Manager is not: it holds the refund, and the Manager's decision settles it (spec §6.7, R6). The final share covers the
 * Room's consumption since its last closed monthly reading, split like the monthly close ({@link UtilitySplit}: by
 * time lived, every resident whatever their Term, segments cut by the readings taken in between) and rounded by the
 * Admin rule.
 */
@Component
class CheckOutSettlements {

    record Computed(Billing.Settlement settlement, List<Long> unpaidIds) {
    }

    /** Invoice types settled from the Utility Deposit at check-out. */
    static final Set<String> SETTLED_TYPES = Set.of("UTILITY", "DAMAGE");

    private record Reading(LocalDate date, BigDecimal electricity, BigDecimal water) {
        Billing.MeterValue meter() {
            return new Billing.MeterValue(date, electricity, water);
        }
    }

    private record Unpaid(long id, long amount) {
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final Map<String, String> REFUND_STATUSES = Map.of("PENDING", "Pending", "APPROVED", "Approved",
            "REJECTED", "Rejected", "PAID", "Paid");

    private final JdbcClient jdbc;
    private final UtilityPolicy utility;
    private final Parameters parameters;
    private final Clock clock;
    private final RoomStays roomStays;

    CheckOutSettlements(JdbcClient jdbc, UtilityPolicy utility, Parameters parameters, Clock clock,
            RoomStays roomStays) {
        this.jdbc = jdbc;
        this.roomStays = roomStays;
        this.utility = utility;
        this.parameters = parameters;
        this.clock = clock;
    }

    Map<Long, Billing.CheckInDue> dues(Collection<Long> allocationIds) {
        Map<Long, Billing.CheckInDue> result = new HashMap<>();
        if (allocationIds.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                SELECT allocation_id, code, amount, utility_deposit, due_at FROM bil_invoice
                WHERE allocation_id IN (:allocations) AND type IN ('BALANCE', 'TERM_FEE')
                  AND status IN ('UNPAID', 'OVERDUE', 'AWAITING_CONFIRMATION')
                ORDER BY id
                """).param("allocations", List.copyOf(allocationIds))
                .query((rs, i) -> Map.entry(rs.getLong("allocation_id"), new Billing.CheckInDue(rs.getString("code"),
                        rs.getLong("amount") - rs.getLong("utility_deposit"), rs.getLong("utility_deposit"),
                        rs.getTimestamp("due_at") == null ? null : rs.getTimestamp("due_at").toInstant())))
                .list().forEach(e -> result.put(e.getKey(), e.getValue()));
        return result;
    }

    /**
     * The settlement of a stay that ended without a check-out (spec 2026-12-06 R2): its Utility shares kept by the
     * monthly closes ({@code share}) and the unpaid Invoices are taken from the Utility Deposit held.
     */
    Computed withoutReading(long termId, long studentId, List<Long> stay, long share, String periodLabel) {
        List<Unpaid> unpaid = unpaid(studentId, termId, stay);
        long unpaidTotal = unpaid.stream().mapToLong(Unpaid::amount).sum();
        long held = held(stay);
        return new Computed(new Billing.Settlement(held, periodLabel, share, unpaidTotal, 0, held - share - unpaidTotal,
                BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2), null), unpaid.stream().map(Unpaid::id).toList());
    }

    private long held(List<Long> stay) {
        return jdbc.sql("""
                SELECT coalesce(sum(utility_deposit), 0) FROM bil_invoice
                WHERE allocation_id IN (:allocations) AND status = 'PAID'
                """).param("allocations", stay).query(Long.class).single();
    }

    private List<Unpaid> unpaid(long studentId, long termId, List<Long> stay) {
        return jdbc.sql("""
                SELECT id, amount FROM bil_invoice
                WHERE student_id = :student AND type IN (:types) AND status IN ('UNPAID', 'OVERDUE')
                  AND (term_id = :term OR allocation_id IN (:allocations))
                """).param("student", studentId).param("types", SETTLED_TYPES).param("term", termId)
                .param("allocations", stay)
                .query((rs, i) -> new Unpaid(rs.getLong("id"), rs.getLong("amount"))).list();
    }

    Computed compute(Billing.SettlementRequest r) {
        // The Utility Deposit is held for the whole Stay and settles its Utility debt (spec §8).
        List<Long> stay = r.stayAllocationIds() == null || r.stayAllocationIds().isEmpty() ? List.of(r.allocationId())
                : r.stayAllocationIds();
        long held = held(stay);
        List<Unpaid> unpaid = unpaid(r.studentId(), r.termId(), stay);
        long unpaidTotal = unpaid.stream().mapToLong(Unpaid::amount).sum();

        long share = 0;
        String periodLabel = null;
        BigDecimal freeKwh = BigDecimal.ZERO;
        BigDecimal freeM3 = BigDecimal.ZERO;
        Billing.MeterValue shareFrom = null;
        Optional<Reading> last = lastReading(r.roomId());
        if (r.electricity() != null && r.water() != null && last.isPresent()) {
            Reading latest = last.get();
            // The share runs from the last closed month (spec R3): a month read but not closed yet skips this student
            // at its close (their stay is settled), so it belongs to this settlement. Split as the close does: by time
            // lived, every resident of the Room whatever their Term, segments cut by the readings taken in between.
            // shortcut: no closed month yet, the latest reading starts the period.
            Reading from = lastClosedReading(r.roomId()).orElse(latest);
            FieldErrors errors = new FieldErrors();
            NumberFormat number = NumberFormat.getNumberInstance(Locale.US);
            // spec R1: lower than a roommate's check-out reading is accepted (a wrong one is Staff's to verify, R6);
            // lower than the last closed month is not.
            errors.check(r.electricity().compareTo(from.electricity()) >= 0, "electricity",
                    "The reading is lower than the last one (" + number.format(from.electricity()) + " kWh on "
                            + DAY.format(from.date()) + ").");
            errors.check(r.water().compareTo(from.water()) >= 0, "water",
                    "The reading is lower than the last one (" + number.format(from.water()) + " m³ on "
                            + DAY.format(from.date()) + ").");
            checkFar(errors, latest, r.electricity(), r.water(), "electricity", "water");
            errors.throwIfAny();
            Optional<UtilitySplit.Share> mine = shareOf(r.roomId(), r.studentId(), from, r.electricity(), r.water(),
                    Instant.now(clock), null);
            share = mine.map(UtilitySplit.Share::amount).orElse(0L);
            freeKwh = mine.map(UtilitySplit.Share::freeKwh).orElse(BigDecimal.ZERO);
            freeM3 = mine.map(UtilitySplit.Share::freeM3).orElse(BigDecimal.ZERO);
            periodLabel = "since " + DAY.format(from.date());
            shareFrom = from.meter();
        }
        long refund = held - share - unpaidTotal - r.damageCharge();
        return new Computed(new Billing.Settlement(held, periodLabel, share, unpaidTotal, r.damageCharge(), refund,
                freeKwh.setScale(2, RoundingMode.HALF_UP), freeM3.setScale(2, RoundingMode.HALF_UP), shareFrom),
                unpaid.stream().map(Unpaid::id).toList());
    }

    /** Meter dials have at most this many digits; also what the readings' columns hold. */
    private static final BigDecimal DIAL_MAX = new BigDecimal("99999999");

    /** Refuses a reading no Room can have reached since the last one: a typo would be billed (0: no limit). */
    private void checkFar(FieldErrors errors, Reading from, BigDecimal electricity, BigDecimal water, String e, String w) {
        farAbove(from, electricity, true).ifPresent(message -> errors.add(e, message));
        farAbove(from, water, false).ifPresent(message -> errors.add(w, message));
    }

    private Optional<String> farAbove(Reading from, BigDecimal value, boolean electricity) {
        BigDecimal perDay = parameters.decimalValue(electricity ? "utility.max_kwh_per_day" : "utility.max_m3_per_day");
        long days = Math.max(7, ChronoUnit.DAYS.between(from.date(), LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE))));
        BigDecimal last = electricity ? from.electricity() : from.water();
        if (perDay.signum() <= 0 || value.subtract(last).compareTo(perDay.multiply(BigDecimal.valueOf(days))) <= 0) {
            return Optional.empty();
        }
        return Optional.of("The reading is far above the last one (" + NumberFormat.getNumberInstance(Locale.US).format(last)
                + (electricity ? " kWh on " : " m³ on ") + DAY.format(from.date()) + "). Check it for a typo.");
    }

    /**
     * Refuses a reading lower than the Room's latest one, or far above it ({@link #checkFar}).
     *
     * @param far whether to refuse a reading far above the last one (the check-in inventory has its own limits)
     *
     * @param prefix put before the field names ({@code from}: {@code fromElectricity}), empty for none
     */
    void checkReading(long roomId, String room, BigDecimal electricity, BigDecimal water, String prefix, boolean far) {
        String e = prefix.isEmpty() ? "electricity" : prefix + "Electricity";
        String w = prefix.isEmpty() ? "water" : prefix + "Water";
        FieldErrors errors = new FieldErrors();
        errors.check(electricity != null && electricity.signum() >= 0, e, "Enter the electricity reading of Room " + room
                + ".");
        errors.check(water != null && water.signum() >= 0, w, "Enter the water reading of Room " + room + ".");
        errors.throwIfAny();
        errors.check(electricity.compareTo(DIAL_MAX) <= 0, e, "Enter a valid reading.");
        errors.check(water.compareTo(DIAL_MAX) <= 0, w, "Enter a valid reading.");
        errors.throwIfAny();
        lastReading(roomId).ifPresent(from -> {
            NumberFormat number = NumberFormat.getNumberInstance(Locale.US);
            errors.check(electricity.compareTo(from.electricity()) >= 0, e,
                    "The reading is lower than the last one (" + number.format(from.electricity()) + " kWh on "
                            + DAY.format(from.date()) + ").");
            errors.check(water.compareTo(from.water()) >= 0, w,
                    "The reading is lower than the last one (" + number.format(from.water()) + " m³ on "
                            + DAY.format(from.date()) + ").");
            if (far) {
                checkFar(errors, from, electricity, water, e, w);
            }
            errors.throwIfAny();
        });
    }

    Optional<String> readingProblem(long roomId, BigDecimal electricity, BigDecimal water) {
        return lastReading(roomId).flatMap(from -> {
            NumberFormat number = NumberFormat.getNumberInstance(Locale.US);
            if (electricity.compareTo(from.electricity()) < 0) {
                return Optional.of("The reading is lower than the last one (" + number.format(from.electricity())
                        + " kWh on " + DAY.format(from.date()) + ").");
            }
            if (water.compareTo(from.water()) < 0) {
                return Optional.of("The reading is lower than the last one (" + number.format(from.water()) + " m³ on "
                        + DAY.format(from.date()) + ").");
            }
            return farAbove(from, electricity, true).or(() -> farAbove(from, water, false));
        });
    }

    /** A check-out refund waits while a claim of its student on a settled Invoice type waits for a Manager. */
    boolean onHold(long refundId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM bil_refund r JOIN bil_invoice i ON i.student_id = r.student_id
                               WHERE r.id = :id AND r.source_type = 'CHECK_OUT' AND i.type IN (:types)
                                 AND i.status = 'AWAITING_CONFIRMATION')
                """).param("id", refundId).param("types", SETTLED_TYPES).query(Boolean.class).single();
    }

    Optional<String> refundStatus(long allocationId) {
        return jdbc.sql("""
                SELECT status FROM bil_refund WHERE source_type = 'CHECK_OUT' AND source_id = :allocation
                ORDER BY id DESC LIMIT 1
                """).param("allocation", allocationId).query(String.class).optional().map(REFUND_STATUSES::get);
    }

    /** The Room's latest reading: a reading taken at a resident change, or a monthly reading. */
    /** The latest reading for other features ({@link Billing#lastReading}). */
    Optional<Billing.MeterValue> lastMeter(long roomId) {
        return lastReading(roomId).map(Reading::meter);
    }

    /** {@link #lastMeter} of many Rooms in one query (same ordering per Room). */
    Map<Long, Billing.MeterValue> lastMeters(Collection<Long> roomIds) {
        Map<Long, Billing.MeterValue> out = new HashMap<>();
        if (roomIds.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                SELECT DISTINCT ON (room_id) room_id, day, electricity, water FROM (
                    SELECT room_id, cut_date AS day, electricity, water, 1 AS rank, created_at AS at
                    FROM bil_meter_cut WHERE room_id IN (:rooms)
                    UNION ALL
                    SELECT r.room_id, p.period_end, r.electricity_curr, r.water_curr, 0, coalesce(r.confirmed_at, r.entered_at)
                    FROM bil_meter_reading r JOIN bil_meter_period p ON p.id = r.period_id
                    WHERE r.room_id IN (:rooms) AND r.electricity_curr IS NOT NULL AND r.water_curr IS NOT NULL
                ) readings
                ORDER BY room_id, day DESC, rank DESC, at DESC NULLS LAST
                """).param("rooms", List.copyOf(roomIds))
                .query((rs, i) -> Map.entry(rs.getLong("room_id"), new Billing.MeterValue(
                        rs.getObject("day", LocalDate.class), rs.getBigDecimal("electricity"), rs.getBigDecimal("water"))))
                .list().forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    /** The Room's reading at the end of its latest closed month. */
    /**
     * The student's share from the closed reading {@code from} to their reading at {@code end}, split as the close does
     * (by time lived, every resident of the Room, segments cut by the readings taken in between). {@code cut}: the
     * student's own check-out cut, at {@code end}, when the share is computed again after the check-out (only the cuts
     * before it count); null at the check-out itself.
     */
    private Optional<UtilitySplit.Share> shareOf(long roomId, long studentId, Reading from, BigDecimal electricity,
            BigDecimal water, Instant end, Long cut) {
        Instant start = from.date().plusDays(1).atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant();
        List<UtilitySplit.Point> points = new ArrayList<>();
        points.add(new UtilitySplit.Point(from.date(), start, from.electricity(), from.water()));
        jdbc.sql("""
                SELECT cut_date, created_at, electricity, water FROM bil_meter_cut
                WHERE room_id = :room AND cut_date > :day
                  AND (CAST(:cut AS BIGINT) IS NULL OR id <> :cut AND created_at < :end)
                ORDER BY cut_date, created_at
                """).param("room", roomId).param("day", from.date()).param("cut", cut)
                .param("end", java.sql.Timestamp.from(end))
                .query((rs, i) -> new UtilitySplit.Point(rs.getObject("cut_date", LocalDate.class),
                        rs.getTimestamp("created_at").toInstant(), rs.getBigDecimal("electricity"),
                        rs.getBigDecimal("water")))
                .list().forEach(points::add);
        // A cut stamped by the database clock may be a moment after this one: the reading closes the last segment.
        Instant now = points.getLast().at().isAfter(end) ? points.getLast().at().plusSeconds(1) : end;
        points.add(new UtilitySplit.Point(LocalDate.ofInstant(now, TimeConfig.CAMPUS_ZONE), now, electricity, water));
        List<UtilitySplit.Resident> residents = roomStays.stays(List.of(roomId), start, now).stream()
                .map(s -> new UtilitySplit.Resident(s.studentId(), s.allocationId(), s.termId(), s.from(), s.to(),
                        s.checkedOut()))
                .toList();
        return UtilitySplit.split(points, residents, utility.prices(), start, now).shares().stream()
                .filter(s -> s.studentId() == studentId).findFirst();
    }

    /**
     * The student's share at their check-out ({@code cut} recorded at {@code at}) with the reading {@code electricity},
     * {@code water}: from the last month closed before the check-out (spec R6, a correction by difference compares two
     * readings with every other input the same).
     */
    long shareAt(long roomId, long studentId, long cut, Instant at, BigDecimal electricity, BigDecimal water) {
        return lastClosedReading(roomId, at)
                .flatMap(from -> shareOf(roomId, studentId, from, electricity, water, at, cut))
                .map(UtilitySplit.Share::amount).orElse(0L);
    }

    private Optional<Reading> lastClosedReading(long roomId) {
        return lastClosedReading(roomId, null);
    }

    private Optional<Reading> lastClosedReading(long roomId, Instant before) {
        return jdbc.sql("""
                SELECT p.period_end AS day, r.electricity_curr AS electricity, r.water_curr AS water
                FROM bil_meter_reading r JOIN bil_meter_period p ON p.id = r.period_id
                WHERE r.room_id = :room AND p.closed_at IS NOT NULL AND r.electricity_curr IS NOT NULL
                  AND r.water_curr IS NOT NULL
                  AND (CAST(:before AS timestamptz) IS NULL OR p.closed_at < :before)
                ORDER BY p.period_end DESC LIMIT 1
                """).param("room", roomId).param("before", before == null ? null : java.sql.Timestamp.from(before))
                .query((rs, i) -> new Reading(rs.getObject("day", LocalDate.class), rs.getBigDecimal("electricity"),
                        rs.getBigDecimal("water")))
                .optional();
    }

    private Optional<Reading> lastReading(long roomId) {
        return lastReading(roomId, null);
    }

    /**
     * The Room's latest reading; with {@code checkedOut}, the latest before that Allocation's check-out cut (its own
     * cut and anything read after it left out), so a finished check-out still compares with the reading before it.
     */
    private Optional<Reading> lastReading(long roomId, Long checkedOut) {
        return jdbc.sql("""
                WITH own AS (
                    SELECT id, cut_date FROM bil_meter_cut
                    WHERE room_id = :room AND allocation_id = CAST(:allocation AS BIGINT) AND reason = 'CHECK_OUT'
                    ORDER BY id DESC LIMIT 1
                )
                SELECT day, electricity, water FROM (
                    SELECT c.cut_date AS day, c.electricity, c.water, 1 AS rank, c.created_at AS at
                    FROM bil_meter_cut c WHERE c.room_id = :room
                      AND NOT EXISTS (SELECT 1 FROM own WHERE c.id >= own.id)
                    UNION ALL
                    SELECT p.period_end, r.electricity_curr, r.water_curr, 0, coalesce(r.confirmed_at, r.entered_at)
                    FROM bil_meter_reading r JOIN bil_meter_period p ON p.id = r.period_id
                    WHERE r.room_id = :room AND r.electricity_curr IS NOT NULL AND r.water_curr IS NOT NULL
                      AND NOT EXISTS (SELECT 1 FROM own WHERE p.period_end > own.cut_date)
                ) readings
                ORDER BY day DESC, rank DESC, at DESC NULLS LAST
                LIMIT 1
                """).param("room", roomId).param("allocation", checkedOut)
                .query((rs, i) -> new Reading(rs.getObject("day", LocalDate.class), rs.getBigDecimal("electricity"),
                        rs.getBigDecimal("water")))
                .optional();
    }

    /** {@link Billing#readingBeforeCheckOut}. */
    Optional<Billing.MeterValue> meterBeforeCheckOut(long roomId, long allocationId) {
        return lastReading(roomId, allocationId).map(Reading::meter);
    }

    /** {@link Billing#checkOutShareStart}: the month closed before the Allocation's check-out cut, as {@link #shareAt}. */
    Optional<Billing.MeterValue> checkOutShareStart(long roomId, long allocationId) {
        return jdbc.sql("""
                SELECT created_at FROM bil_meter_cut
                WHERE room_id = :room AND allocation_id = :allocation AND reason = 'CHECK_OUT'
                ORDER BY id DESC LIMIT 1
                """).param("room", roomId).param("allocation", allocationId).query(java.sql.Timestamp.class)
                .optional().flatMap(at -> lastClosedReading(roomId, at.toInstant())).map(Reading::meter);
    }
}
