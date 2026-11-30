package vn.fpt.campusstay.service.setting;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** The progress of a stage load shown on Admin › Demo data (one load at a time). */
class DemoLoadProgressTest {

    private final DemoLoadProgress progress = new DemoLoadProgress(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

    @Test
    void oneLoadAtATime() {
        assertThat(progress.current()).isNull();
        assertThat(progress.start("A", 5)).isTrue();
        assertThat(progress.running()).isTrue();
        assertThat(progress.start("B", 5)).isFalse();
        progress.step(2, "Clearing Billing", "Xóa Hóa đơn");
        assertThat(progress.current().step()).isEqualTo(2);
        assertThat(progress.current().labelVi()).isEqualTo("Xóa Hóa đơn");
        progress.finish(Map.of("terms", 2L));
        assertThat(progress.running()).isFalse();
        assertThat(progress.current().ok()).isTrue();
        assertThat(progress.current().step()).isEqualTo(5);
        assertThat(progress.start("B", 3)).isTrue();
        progress.fail("Boom");
        assertThat(progress.current().ok()).isFalse();
        assertThat(progress.current().error()).isEqualTo("Boom");
        assertThat(progress.running()).isFalse();
    }
}
