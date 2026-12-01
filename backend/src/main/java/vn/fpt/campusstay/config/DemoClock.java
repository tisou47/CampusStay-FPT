package vn.fpt.campusstay.config;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The application's clock (spec "demo clock" §5.1): real UTC time plus an offset the Admin sets on a demo server
 * ({@code DEMO_TOOLS=true}). With the demo tools off the offset is always zero. Sessions and security checks use the
 * {@link RealClock} instead, so a jump neither signs anybody out nor keeps a session alive.
 */
public final class DemoClock extends Clock {

    /** The clock JPA entities stamp {@code updatedAt} with (they cannot inject a bean); real time until a DemoClock exists. */
    private static volatile Clock current = Clock.systemUTC();

    private final boolean enabled;
    private final AtomicLong offsetMillis = new AtomicLong();

    public DemoClock(boolean enabled) {
        this.enabled = enabled;
    }

    public static Clock current() {
        return current;
    }

    /** Makes {@code clock} the one entities use (the application's bean, {@link TimeConfig}). */
    static void useForEntities(DemoClock clock) {
        current = clock;
    }

    public boolean enabled() {
        return enabled;
    }

    public Duration offset() {
        return Duration.ofMillis(offsetMillis.get());
    }

    /** Sets the offset in memory only (the caller stores it in {@code sys_demo_clock}); ignored when the tools are off. */
    public void apply(Duration offset) {
        if (enabled) {
            offsetMillis.set(offset.toMillis());
        }
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return ZoneOffset.UTC.equals(zone) ? this : new Zoned(this, zone);
    }

    /** The same moving clock seen in another zone (a stored {@code withZone} keeps following later jumps). */
    private static final class Zoned extends Clock {
        private final DemoClock base;
        private final ZoneId zone;

        Zoned(DemoClock base, ZoneId zone) {
            this.base = base;
            this.zone = zone;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId other) {
            return base.withZone(other);
        }

        @Override
        public Instant instant() {
            return base.instant();
        }

        @Override
        public long millis() {
            return base.millis();
        }
    }

    @Override
    public long millis() {
        return System.currentTimeMillis() + offsetMillis.get();
    }

    @Override
    public Instant instant() {
        return Instant.now().plusMillis(offsetMillis.get());
    }
}
