package vn.fpt.campusstay.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

/** The demo clock (spec §5.1): real time plus an offset, only while the demo tools are on. */
class DemoClockTest {

    @Test
    void offsetIsZeroWhenToolsOff() {
        DemoClock clock = new DemoClock(false);
        clock.apply(Duration.ofDays(5));
        assertThat(clock.offset()).isEqualTo(Duration.ZERO);
        assertThat(Duration.between(Instant.now(), clock.instant()).abs()).isLessThan(Duration.ofSeconds(1));
    }

    @Test
    void addsOffsetWhenOn() {
        DemoClock clock = new DemoClock(true);
        clock.apply(Duration.ofDays(25));
        Duration ahead = Duration.between(Instant.now(), clock.instant());
        assertThat(ahead.minus(Duration.ofDays(25)).abs()).isLessThan(Duration.ofSeconds(1));
        assertThat(clock.millis()).isCloseTo(clock.instant().toEpochMilli(), org.assertj.core.data.Offset.offset(1000L));
    }

    @Test
    void zoneIsUtc() {
        DemoClock clock = new DemoClock(true);
        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
        assertThat(clock.withZone(ZoneOffset.UTC)).isSameAs(clock);
    }
}
