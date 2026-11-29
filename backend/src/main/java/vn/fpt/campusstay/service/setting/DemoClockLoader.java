package vn.fpt.campusstay.service.setting;

import java.time.Duration;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.config.DemoClock;

/**
 * Copies the demo clock's offset ({@code sys_demo_clock}) into memory: when the server starts, and after every jump or
 * reset commits. Without the demo tools an offset left in the database is cleared, so {@code app_now()} matches the
 * application's clock (spec "demo clock", anti-goal A1).
 */
@Component
public class DemoClockLoader {

    private final JdbcClient jdbc;
    private final DemoClock clock;

    DemoClockLoader(JdbcClient jdbc, DemoClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Synchronized: the read and the copy happen together, so a slower thread never copies an older offset last. */
    @EventListener(ApplicationReadyEvent.class)
    public synchronized void load() {
        if (!clock.enabled()) {
            jdbc.sql("UPDATE sys_demo_clock SET offset_seconds = 0 WHERE offset_seconds <> 0").update();
            return;
        }
        long seconds = jdbc.sql("SELECT offset_seconds FROM sys_demo_clock WHERE id = 1").query(Long.class)
                .optional().orElse(0L);
        clock.apply(Duration.ofSeconds(seconds));
    }
}
