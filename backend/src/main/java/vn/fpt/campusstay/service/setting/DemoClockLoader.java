package vn.fpt.campusstay.service.setting;

import java.time.Duration;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.config.DemoClock;

/** Reads the demo clock's offset ({@code sys_demo_clock}) when the server starts, so a restart keeps the demo time. */
@Component
public class DemoClockLoader {

    private final JdbcClient jdbc;
    private final DemoClock clock;

    DemoClockLoader(JdbcClient jdbc, DemoClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void load() {
        if (!clock.enabled()) {
            return;
        }
        long seconds = jdbc.sql("SELECT offset_seconds FROM sys_demo_clock WHERE id = 1").query(Long.class)
                .optional().orElse(0L);
        clock.apply(Duration.ofSeconds(seconds));
    }
}
