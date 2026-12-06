package vn.fpt.campusstay.service.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import vn.fpt.campusstay.service.setting.UtilityPolicy;
import vn.fpt.campusstay.config.TimeConfig;

/** How a Room's meter is split between its residents (TC-BIL-022, 029…031). */
class UtilitySplitTest {

    private static final UtilityPolicy.Prices PRICES = new UtilityPolicy.Prices(3500, 15000, "ROUND_UP_1000", 7, 0, 0);

    private static Instant at(int month, int day) {
        return LocalDate.of(2026, month, day).atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant();
    }

    private static UtilitySplit.Point point(int month, int day, int kwh, int m3) {
        return new UtilitySplit.Point(LocalDate.of(2026, month, day), at(month, day), BigDecimal.valueOf(kwh),
                BigDecimal.valueOf(m3));
    }

    private static UtilitySplit.Resident resident(long student, Instant from, Instant to, boolean settled) {
        return new UtilitySplit.Resident(student, student * 10, 7, from, to, settled);
    }

    /** TC-BIL-022: residents who lived in the Room the whole month pay equal shares. */
    @Test
    void equalSharesForTheWholeMonth() {
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0), point(11, 1, 100, 10)),
                List.of(resident(1, at(9, 1), null, false), resident(2, at(9, 1), null, false)), PRICES);

        assertThat(result.segments()).singleElement().satisfies(s -> {
            assertThat(s.electricityCost()).isEqualTo(350_000);
            assertThat(s.waterCost()).isEqualTo(150_000);
            assertThat(s.residents()).isEqualTo(2);
        });
        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(250_000L, 250_000L);
        assertThat(result.shares()).extracting(UtilitySplit.Share::allocationId).containsExactly(10L, 20L);
    }

    /** TC-BIL-029: a check-out cuts the meter; the leaver's share is marked settled (paid from the Utility Deposit). */
    @Test
    void aCheckOutSplitsTheMonthIntoSegments() {
        UtilitySplit.Result result = split(
                List.of(point(10, 1, 0, 0), point(10, 16, 60, 6), point(11, 1, 100, 10)),
                List.of(resident(1, at(9, 1), null, false), resident(2, at(9, 1), null, false),
                        resident(3, at(9, 1), at(10, 16), true)),
                PRICES);

        assertThat(result.segments()).hasSize(2);
        assertThat(result.segments().get(0).residents()).isEqualTo(3);
        assertThat(result.segments().get(1).residents()).isEqualTo(2);
        assertThat(result.shares()).extracting(UtilitySplit.Share::studentId).containsExactly(1L, 2L, 3L);
        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(200_000L, 200_000L, 100_000L);
        assertThat(result.shares()).extracting(UtilitySplit.Share::settled).containsExactly(false, false, true);
    }

    /** TC-BIL-030: within a segment, shares follow the time each resident lived in the Room; totals round up. */
    @Test
    void sharesFollowTimeInTheRoom() {
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0), point(10, 31, 100, 0)),
                List.of(resident(1, at(9, 1), null, false), resident(2, at(10, 16), null, false)), PRICES);

        // 350,000 VND over 30 + 15 resident-days: 233,333.33 and 116,666.67, rounded up to thousands.
        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(234_000L, 117_000L);
    }

    /** TC-BIL-031: without a reading at the end there is nothing to share yet. */
    @Test
    void noEndReadingNoShares() {
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0)),
                List.of(resident(1, at(9, 1), null, false)), PRICES);

        assertThat(result.segments()).isEmpty();
        assertThat(result.shares()).isEmpty();
    }

    private static final UtilityPolicy.Prices FREE = new UtilityPolicy.Prices(3500, 15000, "ROUND_UP_1000", 7, 30, 3);

    /** The October 2026 period: every test reads its meter from 1 October to 1 November. */
    private static UtilitySplit.Result split(List<UtilitySplit.Point> points, List<UtilitySplit.Resident> residents,
            UtilityPolicy.Prices prices) {
        return UtilitySplit.split(points, residents, prices, at(10, 1), at(11, 1));
    }

    private static BigDecimal kwhOf(UtilitySplit.Result result, int i) {
        return result.shares().get(i).kwh().stripTrailingZeros();
    }

    /** TC-BIL-607: with no free allowance the amounts are the same as before; the usage is still reported. */
    @Test
    void zeroAllowanceKeepsTodaysAmounts() {
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0), point(11, 1, 100, 10)),
                List.of(resident(1, at(9, 1), null, false), resident(2, at(9, 1), null, false)), PRICES);

        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(250_000L, 250_000L);
        assertThat(kwhOf(result, 0)).isEqualByComparingTo("50");
        assertThat(result.shares().get(0).freeKwh()).isEqualByComparingTo("0");
    }

    /** TC-BIL-608: a Room that stays under its residents' free allowance costs nothing. */
    @Test
    void usageUnderTheAllowanceCostsNothing() {
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0), point(11, 1, 50, 5)),
                List.of(resident(1, at(9, 1), null, false), resident(2, at(9, 1), null, false)), FREE);

        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(0L, 0L);
        assertThat(kwhOf(result, 0)).isEqualByComparingTo("25");
        assertThat(result.shares().get(0).freeKwh()).isEqualByComparingTo("30");
    }

    /** TC-BIL-609: only the usage above each resident's allowance is charged. */
    @Test
    void onlyTheExcessIsCharged() {
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0), point(11, 1, 100, 10)),
                List.of(resident(1, at(9, 1), null, false), resident(2, at(9, 1), null, false)), FREE);

        // 50 - 30 = 20 kWh × 3,500 + (5 - 3) m³ × 15,000 each.
        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(100_000L, 100_000L);
    }

    /** TC-BIL-610: a resident who moved in mid-month gets the allowance of the days they lived in the Room. */
    @Test
    void aLateArrivalGetsAProratedAllowance() {
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0), point(11, 1, 94, 0)),
                List.of(resident(1, at(9, 1), null, false), resident(2, at(10, 16), null, false)), FREE);

        // 94 kWh over 31 + 16 resident-days: 62 and 32 kWh; allowances 30 and 30 × 16/31.
        assertThat(kwhOf(result, 0)).isEqualByComparingTo("62");
        assertThat(kwhOf(result, 1)).isEqualByComparingTo("32");
        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(112_000L, 58_000L);
    }

    /** TC-BIL-611: water left under its allowance does not lower the electricity charge. */
    @Test
    void waterUnderDoesNotOffsetElectricityOver() {
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0), point(11, 1, 40, 1)),
                List.of(resident(1, at(9, 1), null, false)), FREE);

        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(35_000L);
    }

    /** TC-BIL-612: the allowance follows the time lived in the period, not the readings' span. */
    @Test
    void allowanceFollowsThePeriodNotThePoints() {
        UtilitySplit.Result result = split(List.of(point(10, 16, 0, 0), point(11, 1, 100, 0)),
                List.of(resident(1, at(10, 16), null, false)), FREE);

        // Allowance 30 × 16/31 = 15.4839 kWh; (100 - 15.4839) × 3,500 = 295,806.5, rounded up to 296,000.
        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(296_000L);
    }

    /** TC-BIL-617: three residents under the allowance owe nothing, although a third does not divide evenly. */
    @Test
    void underTheAllowanceWithThreeResidentsCostsNothing() {
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0), point(11, 1, 10, 1)),
                List.of(resident(1, at(9, 1), null, false), resident(2, at(9, 1), null, false),
                        resident(3, at(9, 1), null, false)), FREE);

        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(0L, 0L, 0L);
    }

    /** TC-BIL-618: a resident who moved in mid-month and stayed under their prorated allowance owes nothing. */
    @Test
    void aLateArrivalUnderTheAllowanceCostsNothing() {
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0), point(11, 1, 20, 2)),
                List.of(resident(1, at(9, 1), null, false), resident(2, at(10, 16), null, false)), FREE);

        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(0L, 0L);
    }

    /** TC-BIL-619: the free part never exceeds what the usage costs: cost × min(1, allowance ÷ usage). */
    @Test
    void discountIsTheFreeShareOfTheCost() {
        assertThat(UtilitySplit.discount(new BigDecimal("11666.6667"), new BigDecimal("3.3333"), BigDecimal.TEN))
                .isEqualByComparingTo("11666.6667");
        assertThat(UtilitySplit.discount(new BigDecimal("175000"), new BigDecimal("50"), new BigDecimal("30")))
                .isEqualByComparingTo("105000");
        assertThat(UtilitySplit.discount(new BigDecimal("175000"), new BigDecimal("50"), BigDecimal.ZERO))
                .isEqualByComparingTo("0");
        assertThat(UtilitySplit.discount(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.TEN)).isEqualByComparingTo("0");
    }

    /**
     * TC-BIL-631: a span longer than a month (a check-out settled from an older closed reading) gives the free allowance
     * of the days lived, not one month's worth.
     */
    @Test
    void allowanceFollowsDaysLivedOverMoreThanAMonth() {
        UtilitySplit.Result result = UtilitySplit.split(List.of(point(10, 1, 0, 0), point(11, 3, 200, 20)),
                List.of(resident(1, at(9, 1), null, false)), FREE, at(10, 1), at(11, 3));

        assertThat(result.shares().getFirst().freeKwh()).isEqualByComparingTo(
                new BigDecimal(30 * 33).divide(new BigDecimal(31), 4, java.math.RoundingMode.HALF_UP));
        assertThat(result.shares().getFirst().freeM3()).isEqualByComparingTo(
                new BigDecimal(3 * 33).divide(new BigDecimal(31), 4, java.math.RoundingMode.HALF_UP));
    }

    /**
     * TC-BIL-633: a reading taken a moment after another (two check-outs in the same second) still splits its usage
     * among the residents then living there: no usage is lost.
     */
    @Test
    void aSegmentOfNoTimeIsStillShared() {
        Instant cut = at(10, 16);
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0),
                new UtilitySplit.Point(LocalDate.of(2026, 10, 16), cut, BigDecimal.valueOf(50), BigDecimal.ZERO),
                new UtilitySplit.Point(LocalDate.of(2026, 10, 16), cut.plusMillis(300), BigDecimal.valueOf(100),
                        BigDecimal.ZERO)),
                List.of(resident(1, at(9, 1), null, false), resident(2, at(9, 1), null, false)), PRICES);

        // 100 kWh × 3,500 VND = 350,000 VND, half each.
        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(175_000L, 175_000L);
    }

    /**
     * TC-BIL-634: a leaver who lived in the Room on two Allocations in one month (a renewal on the same Bed, a Bed
     * change) is settled by their check-out for all of it: the close of that month does not bill them again.
     */
    @Test
    void aCheckOutSettlesEveryStayInTheRoom() {
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0), point(11, 1, 100, 10)),
                List.of(new UtilitySplit.Resident(1, 10, 7, at(9, 1), at(10, 10), false),
                        new UtilitySplit.Resident(1, 11, 8, at(10, 10), at(10, 20), true),
                        resident(2, at(9, 1), null, false)),
                PRICES);

        assertThat(result.shares()).filteredOn(s -> s.studentId() == 1).singleElement()
                .satisfies(s -> assertThat(s.settled()).isTrue());
    }

    /** TC-BIL-635: two readings at the same instant share their usage equally among the residents then. */
    @Test
    void twoReadingsAtOneInstantShareEqually() {
        Instant cut = at(10, 16);
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0),
                new UtilitySplit.Point(LocalDate.of(2026, 10, 16), cut, BigDecimal.valueOf(50), BigDecimal.ZERO),
                new UtilitySplit.Point(LocalDate.of(2026, 10, 16), cut, BigDecimal.valueOf(100), BigDecimal.ZERO)),
                List.of(resident(1, at(9, 1), null, false), resident(2, at(9, 1), null, false)), PRICES);

        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(175_000L, 175_000L);
    }

    /**
     * TC-BIL-636: a reading recorded after the next point (a check-in cut finalised days after its reading day) shares
     * the usage after it equally among the residents present, instead of dropping it.
     */
    @Test
    void aReadingRecordedLateStillSharesTheUsageAfterIt() {
        UtilitySplit.Result result = split(List.of(point(10, 1, 0, 0),
                new UtilitySplit.Point(LocalDate.of(2026, 10, 28), at(11, 3), BigDecimal.valueOf(60), BigDecimal.ZERO),
                point(11, 1, 100, 0)),
                List.of(resident(1, at(9, 1), null, false), resident(2, at(9, 1), null, false)), PRICES);

        // 60 kWh by time + 40 kWh equally: 350,000 VND, half each.
        assertThat(result.shares()).extracting(UtilitySplit.Share::amount).containsExactly(175_000L, 175_000L);
    }
}
