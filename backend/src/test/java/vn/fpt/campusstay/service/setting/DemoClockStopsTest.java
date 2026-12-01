package vn.fpt.campusstay.service.setting;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Where a jump of the demo clock stops to run the jobs: once a day, at most 60 times, always at the target. */
class DemoClockStopsTest {

    private static final Instant FROM = Instant.parse("2026-12-01T02:00:00Z");

    @Test
    void shortJumpStopsOnlyAtTheTarget() {
        Instant to = FROM.plus(Duration.ofHours(1));
        assertThat(DemoClockService.stops(FROM, to)).containsExactly(to);
    }

    @Test
    void stopsOnceADayThenAtTheTarget() {
        Instant to = FROM.plus(Duration.ofDays(3).plusHours(5));
        List<Instant> stops = DemoClockService.stops(FROM, to);
        assertThat(stops).containsExactly(FROM.plus(Duration.ofDays(1)), FROM.plus(Duration.ofDays(2)),
                FROM.plus(Duration.ofDays(3)), to);
    }

    @Test
    void longJumpStopsAtMostSixtyTimes() {
        Instant to = FROM.plus(Duration.ofDays(200));
        List<Instant> stops = DemoClockService.stops(FROM, to);
        assertThat(stops).hasSizeLessThanOrEqualTo(DemoClockService.MAX_STOPS + 1).last().isEqualTo(to);
    }
}
