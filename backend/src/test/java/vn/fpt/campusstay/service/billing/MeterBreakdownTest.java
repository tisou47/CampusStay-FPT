package vn.fpt.campusstay.service.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.service.setting.UtilityPolicy;

/** The breakdown a Utility Invoice keeps: what the student used, the free allowance taken off and what is charged. */
class MeterBreakdownTest {

    private static Instant at(int month, int day) {
        return LocalDate.of(2026, month, day).atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant();
    }

    private static Map<String, Object> breakdownOf(UtilityPolicy.Prices prices) {
        List<UtilitySplit.Point> points = List.of(
                new UtilitySplit.Point(LocalDate.of(2026, 10, 1), at(10, 1), BigDecimal.ZERO, BigDecimal.ZERO),
                new UtilitySplit.Point(LocalDate.of(2026, 11, 1), at(11, 1), BigDecimal.valueOf(100), BigDecimal.TEN));
        List<UtilitySplit.Resident> residents = List.of(new UtilitySplit.Resident(1, 10, 7, at(9, 1), null, false),
                new UtilitySplit.Resident(2, 20, 7, at(9, 1), null, false));
        UtilitySplit.Result split = UtilitySplit.split(points, residents, prices, at(10, 1), at(11, 1));
        return MeterService.breakdown(split, split.shares().getFirst(), "A-101", prices);
    }

    /** TC-BIL-613: the breakdown shows the free allowance, the charged usage and a subtotal after the allowance. */
    @Test
    @SuppressWarnings("unchecked")
    void breakdownShowsTheAllowance() {
        Map<String, Object> b = breakdownOf(new UtilityPolicy.Prices(3500, 15000, "ROUND_UP_1000", 7, 30, 3));

        assertThat(b.get("subtotal")).isEqualTo(100_000L);
        Map<String, Object> allowance = (Map<String, Object>) b.get("allowance");
        assertThat(allowance.get("freeKwhPerPerson")).isEqualTo(30L);
        assertThat(allowance.get("freeM3PerPerson")).isEqualTo(3L);
        assertThat((BigDecimal) allowance.get("kwh")).isEqualByComparingTo("50");
        assertThat((BigDecimal) allowance.get("freeKwh")).isEqualByComparingTo("30");
        assertThat((BigDecimal) allowance.get("chargedKwh")).isEqualByComparingTo("20");
        assertThat((BigDecimal) allowance.get("chargedM3")).isEqualByComparingTo("2");
        assertThat(allowance.get("discount")).isEqualTo(150_000L);
    }

    /** TC-BIL-614: with no free allowance the breakdown has no allowance part and the subtotal is the full share. */
    @Test
    void noAllowanceNoAllowancePart() {
        Map<String, Object> b = breakdownOf(new UtilityPolicy.Prices(3500, 15000, "ROUND_UP_1000", 7, 0, 0));

        assertThat(b.get("subtotal")).isEqualTo(250_000L);
        assertThat(b).containsEntry("allowance", null);
    }
}
