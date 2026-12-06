package vn.fpt.campusstay.service.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.service.setting.UtilityPolicy;

/**
 * Splits a Room's shared meter for one billing period. The readings that cut
 * the period (start, readings taken when residents changed, end) make
 * segments; each segment's cost is shared by the residents in proportion to
 * the time each lived in the Room during it, so a student who moved in or out
 * mid-segment pays only for their days. Totals are rounded by the Admin rule.
 * No database access: unit-tested alone.
 */
final class UtilitySplit {

    /** A meter reading at a moment: the period start, a cut, or the period end. */
    record Point(LocalDate day, Instant at, BigDecimal electricity, BigDecimal water) {
    }

    /** @param settled the stay ended with a check-out whose share was settled from the Utility Deposit */
    record Resident(long studentId, long allocationId, long termId, Instant from, Instant to, boolean settled) {
    }

    /** @param shares student id → exact share before rounding */
    record Segment(LocalDate from, LocalDate to, int residents, BigDecimal kwh, BigDecimal m3, long electricityCost,
            long waterCost, Map<Long, BigDecimal> shares) {
    }

    /**
     * @param kwh      the student's share of the Room's electricity over the period
     * @param freeKwh  their free electricity for the time they lived in the Room during the period
     * @param discount VND value of the free usage taken off: min(kwh, freeKwh) × price + the same for water
     */
    record Share(long studentId, long allocationId, long termId, long amount, boolean settled, BigDecimal kwh,
            BigDecimal m3, BigDecimal freeKwh, BigDecimal freeM3, BigDecimal discount) {
    }

    record Result(List<Segment> segments, List<Share> shares) {
    }

    private UtilitySplit() {
    }

    static Result split(List<Point> points, List<Resident> residents, UtilityPolicy.Prices prices, Instant periodFrom,
            Instant periodTo) {
        List<Segment> segments = new ArrayList<>();
        Map<Long, BigDecimal> totals = new LinkedHashMap<>();
        Map<Long, BigDecimal> kwhs = new LinkedHashMap<>();
        Map<Long, BigDecimal> m3s = new LinkedHashMap<>();
        Map<Long, BigDecimal> electricityShares = new LinkedHashMap<>();
        Map<Long, BigDecimal> waterShares = new LinkedHashMap<>();
        for (int i = 0; i + 1 < points.size(); i++) {
            Point a = points.get(i);
            Point b = points.get(i + 1);
            BigDecimal kwh = b.electricity().subtract(a.electricity()).max(BigDecimal.ZERO);
            BigDecimal m3 = b.water().subtract(a.water()).max(BigDecimal.ZERO);
            long electricityCost = kwh.multiply(BigDecimal.valueOf(prices.priceKwh())).setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();
            long waterCost = m3.multiply(BigDecimal.valueOf(prices.priceM3())).setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();
            Map<Long, Long> lived = new LinkedHashMap<>();
            for (Resident r : residents) {
                Instant from = r.from().isAfter(a.at()) ? r.from() : a.at();
                Instant to = r.to() == null || r.to().isAfter(b.at()) ? b.at() : r.to();
                long overlap = Duration.between(from, to).toMillis();
                if (overlap > 0) {
                    lived.merge(r.studentId(), overlap, Long::sum);
                }
            }
            if (lived.isEmpty() && b.at().compareTo(a.at()) <= 0) {
                // Two readings at the same moment (two check-outs in one go): the usage between them is shared equally
                // by whoever lived in the Room then, never lost.
                for (Resident r : residents) {
                    if (!r.from().isAfter(b.at()) && (r.to() == null || !r.to().isBefore(a.at()))) {
                        lived.merge(r.studentId(), 1L, Long::sum);
                    }
                }
            }
            long all = lived.values().stream().mapToLong(Long::longValue).sum();
            Map<Long, BigDecimal> shares = new LinkedHashMap<>();
            if (all > 0) {
                BigDecimal cost = BigDecimal.valueOf(electricityCost + waterCost);
                lived.forEach((student, s) -> {
                    BigDecimal share = cost.multiply(BigDecimal.valueOf(s)).divide(BigDecimal.valueOf(all), 4,
                            RoundingMode.HALF_UP);
                    shares.put(student, share);
                    totals.merge(student, share, BigDecimal::add);
                    BigDecimal part = BigDecimal.valueOf(s);
                    electricityShares.merge(student, BigDecimal.valueOf(electricityCost).multiply(part)
                            .divide(BigDecimal.valueOf(all), 4, RoundingMode.HALF_UP), BigDecimal::add);
                    waterShares.merge(student, BigDecimal.valueOf(waterCost).multiply(part)
                            .divide(BigDecimal.valueOf(all), 4, RoundingMode.HALF_UP), BigDecimal::add);
                    kwhs.merge(student, kwh.multiply(part).divide(BigDecimal.valueOf(all), 4, RoundingMode.HALF_UP),
                            BigDecimal::add);
                    m3s.merge(student, m3.multiply(part).divide(BigDecimal.valueOf(all), 4, RoundingMode.HALF_UP),
                            BigDecimal::add);
                });
            }
            segments.add(new Segment(a.day(), b.day(), lived.size(), kwh, m3, electricityCost, waterCost, shares));
        }
        List<Share> result = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (int i = residents.size() - 1; i >= 0; i--) {
            Resident r = residents.get(i);
            BigDecimal total = totals.get(r.studentId());
            if (total != null && seen.add(r.studentId())) {
                // Each resident's free allowance follows the time they lived in the Room during the period (per person).
                long lived = residents.stream().filter(x -> x.studentId() == r.studentId())
                        .mapToLong(x -> overlap(x, periodFrom, periodTo)).sum();
                BigDecimal kwh = kwhs.get(r.studentId());
                BigDecimal m3 = m3s.get(r.studentId());
                BigDecimal freeKwh = prorate(prices.freeKwh(), lived, periodFrom);
                BigDecimal freeM3 = prorate(prices.freeM3(), lived, periodFrom);
                // Electricity and water are netted apart: one under its allowance never lowers the other.
                BigDecimal electricity = electricityShares.get(r.studentId());
                BigDecimal water = waterShares.get(r.studentId());
                BigDecimal discount = discount(electricity, kwh, freeKwh).add(discount(water, m3, freeM3));
                // Without an allowance the amount is exactly as before; with one, each utility's own VND share is netted,
                // so usage under the allowance gives exactly 0 (no rounding remainder turned into 1,000 VND).
                BigDecimal due = prices.freeKwh() == 0 && prices.freeM3() == 0 ? total
                        : electricity.add(water).subtract(discount);
                long amount = prices.round(due.max(BigDecimal.ZERO).setScale(0, RoundingMode.CEILING).longValueExact());
                // The check-out settles all their time in the Room since the last close, earlier stays (a renewal on
                // the same Bed, a Bed change) included: their latest stay decides.
                boolean settled = residents.stream().filter(x -> x.studentId() == r.studentId())
                        .max(Comparator.comparing(Resident::from)).map(Resident::settled).orElse(false);
                result.add(0, new Share(r.studentId(), r.allocationId(), r.termId(), amount, settled, kwh, m3, freeKwh,
                        freeM3, discount));
            }
        }
        return new Result(segments, result);
    }

    private static long overlap(Resident r, Instant from, Instant to) {
        Instant start = r.from().isAfter(from) ? r.from() : from;
        Instant end = r.to() == null || r.to().isAfter(to) ? to : r.to();
        return Math.max(0, Duration.between(start, end).getSeconds());
    }

    /**
     * The free part of a utility's cost: all of it when the usage is within the allowance, else cost × allowance ÷
     * usage.
     */
    static BigDecimal discount(BigDecimal cost, BigDecimal usage, BigDecimal free) {
        if (usage.signum() <= 0 || free.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return usage.compareTo(free) <= 0 ? cost : cost.multiply(free).divide(usage, 4, RoundingMode.HALF_UP);
    }

    /** The allowance is per month: lived time over the month of {@code from} (the monthly close: that month). */
    private static BigDecimal prorate(long free, long lived, Instant from) {
        // shortcut: a span over two months uses the first month's length; split per month if their lengths matter.
        ZonedDateTime start = from.atZone(TimeConfig.CAMPUS_ZONE).toLocalDate().withDayOfMonth(1)
                .atStartOfDay(TimeConfig.CAMPUS_ZONE);
        long period = Duration.between(start, start.plusMonths(1)).getSeconds();
        return period <= 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(free).multiply(BigDecimal.valueOf(lived)).divide(BigDecimal.valueOf(period), 4,
                        RoundingMode.HALF_UP);
    }
}
