package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.ADMIN;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import vn.fpt.campusstay.config.DemoClock;
import vn.fpt.campusstay.service.setting.DemoClockLoader;

/** The demo clock on a demo server ({@code DEMO_TOOLS=true}): spec "demo clock". */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = "campusstay.demo.tools=true")
class DemoClockIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DemoClock demoClock;

    @Autowired
    DemoClockLoader loader;

    @AfterEach
    void backToRealTime() {
        jdbc.sql("UPDATE sys_demo_clock SET offset_seconds = 0").update();
        demoClock.apply(Duration.ZERO);
    }

    /** TC-CFG-601: a session opened before a 30-day jump still works (sessions keep real time). */
    @Test
    void sessionSurvivesThirtyDayOffset() throws Exception {
        String admin = bearer(mvc, ADMIN);
        demoClock.apply(Duration.ofDays(30));
        mvc.perform(get("/auth/me").header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk());
    }

    /** TC-CFG-602: the offset stored in sys_demo_clock is read again when the server starts. */
    @Test
    void offsetSurvivesRestart() {
        jdbc.sql("UPDATE sys_demo_clock SET offset_seconds = 86400").update();
        loader.load();
        assertThat(demoClock.offset()).isEqualTo(Duration.ofDays(1));
    }

    /** TC-CFG-603: rows written after a jump carry the demo time, also where the INSERT leaves the column to its default. */
    @Test
    void recordsTakeDemoTime() throws Exception {
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        flow.openTerm();
        jump(Duration.ofDays(5));
        ApplyFlow.Applied app = flow.apply(bearer(mvc, "se190031@student.campusstay.test"), "4-bed", "Basic", null);
        Instant expected = Instant.now().plus(Duration.ofDays(5));
        Instant created = jdbc.sql("SELECT created_at FROM app_application WHERE code = :c").param("c", app.id())
                .query(java.sql.Timestamp.class).single().toInstant();
        Instant issued = jdbc.sql("SELECT issued_at FROM bil_invoice WHERE code = :c").param("c", app.depositInvoiceId())
                .query(java.sql.Timestamp.class).single().toInstant();
        assertThat(Duration.between(created, expected).abs()).isLessThan(Duration.ofMinutes(5));
        assertThat(Duration.between(issued, expected).abs()).isLessThan(Duration.ofMinutes(5));
    }

    /** TC-CFG-604: business columns default to app_now(), which follows the demo clock; sessions and tokens keep now(). */
    @Test
    void businessDefaultsFollowDemoClock() {
        List<String> onDatabaseTime = jdbc.sql("""
                SELECT table_name || '.' || column_name FROM information_schema.columns
                WHERE table_schema = current_schema() AND column_default = 'now()'
                ORDER BY 1
                """).query(String.class).list();
        assertThat(onDatabaseTime).allMatch(c -> c.startsWith("auth_session.") || c.startsWith("auth_action_token.")
                || c.startsWith("auth_rate_event.") || c.startsWith("ntf_device.") || c.startsWith("flyway_schema_history.")
                || c.equals("auth_student.synced_at"));
        assertThat(onDatabaseTime).contains("auth_session.created_at");
        jump(Duration.ofDays(3));
        long ahead = jdbc.sql("SELECT extract(epoch FROM app_now() - now())::bigint").query(Long.class).single();
        assertThat(ahead).isEqualTo(Duration.ofDays(3).toSeconds());
    }

    private void jump(Duration offset) {
        jdbc.sql("UPDATE sys_demo_clock SET offset_seconds = :s").param("s", offset.toSeconds()).update();
        demoClock.apply(offset);
    }
}
