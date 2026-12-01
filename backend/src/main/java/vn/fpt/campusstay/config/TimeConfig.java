package vn.fpt.campusstay.config;

import java.time.Clock;
import java.time.ZoneId;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Time sources. Store and compute in UTC; business dates (stay dates, check-in
 * days, "today" on the desk screen) use the campus zone. The business clock is the {@link DemoClock} (real time on
 * a server without the demo tools); sessions and security use the {@link RealClock}.
 */
@Configuration(proxyBeanMethods = false)
public class TimeConfig {

    /** Campus time zone (Bình Dương). */
    public static final ZoneId CAMPUS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Bean
    @Primary
    DemoClock clock(DemoProperties demo) {
        DemoClock clock = new DemoClock(demo.tools());
        DemoClock.useForEntities(clock);
        return clock;
    }

    @Bean
    @RealClock
    Clock realClock() {
        return Clock.systemUTC();
    }
}
