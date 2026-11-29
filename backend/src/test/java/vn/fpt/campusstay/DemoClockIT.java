package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.contains;
import static vn.fpt.campusstay.TestAuth.ADMIN;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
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

    @Autowired
    vn.fpt.campusstay.service.setting.DemoClockService clockService;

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

    /** TC-CFG-605: only the Admin reads the demo clock. */
    @Test
    void onlyAdmin() throws Exception {
        mvc.perform(get("/admin/demo/clock").header(HttpHeaders.AUTHORIZATION, bearer(mvc, MANAGER_A)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/admin/demo/clock").header(HttpHeaders.AUTHORIZATION, bearer(mvc, ADMIN)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.offsetSeconds").value(0));
    }

    /** TC-CFG-606: the milestones come from the published Terms' dates, with Vietnamese labels. */
    @Test
    void listsMilestonesOfPublishedTerms() throws Exception {
        new ApplyFlow(mvc, jdbc).openTerm();
        mvc.perform(get("/admin/demo/clock").header(HttpHeaders.AUTHORIZATION, bearer(mvc, ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.milestones[?(@.label == 'Balance due')].key", org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.endsWith(":balance_due_at"))))
                .andExpect(jsonPath("$.milestones[?(@.label == 'Registration closes')].passed", org.hamcrest.Matchers.hasItem(false)));
        String body = mvc.perform(get("/admin/demo/clock").header(HttpHeaders.AUTHORIZATION, bearer(mvc, ADMIN)))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(body).contains("\"labelVi\":\"Hạn tiền phòng còn lại\"");
    }

    /** TC-CFG-607: a jump needs TUA typed and a milestone that has not passed. */
    @Test
    void refusesPastMilestoneAndMissingConfirm() throws Exception {
        new ApplyFlow(mvc, jdbc).openTerm();
        String admin = bearer(mvc, ADMIN);
        long term = jdbc.sql("SELECT id FROM cfg_term WHERE code = :c").param("c", ApplyFlow.TERM_CODE).query(Long.class).single();
        post(admin, "{\"to\":\"" + term + ":registration_opens_at\",\"confirm\":\"TUA\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.to").isNotEmpty());
        post(admin, "{\"to\":\"+1h\"}").andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.fields.confirm").isNotEmpty());
        assertThat(demoClock.offset()).isEqualTo(Duration.ZERO);
    }

    /** TC-CFG-608: a jump runs the jobs: an unpaid Application whose Deposit window passed expires at once. */
    @Test
    void jumpExpiresUnpaidApplication() throws Exception {
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        flow.openTerm();
        String student = bearer(mvc, "se190032@student.campusstay.test");
        ApplyFlow.Applied app = flow.apply(student, "4-bed", "Basic", null);
        jdbc.sql("UPDATE app_application SET deposit_due_at = now() + interval '1 hour' WHERE code = :c").param("c", app.id()).update();
        String admin = bearer(mvc, ADMIN);
        post(admin, "{\"to\":\"+1d\",\"confirm\":\"TUA\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.jobs[?(@.job == 'app.expiry')].processed", contains(1)))
                .andExpect(jsonPath("$.jobs[?(@.job == 'app.expiry')].ok", contains(true)));
        assertThat(flow.statuses(student)).containsExactly("Expired");
        mvc.perform(get("/admin/demo/clock").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(header().string("X-Demo-Offset", "86400"));
    }

    /** TC-CFG-609: the catch-up goes through the jobs' locks: every job records its run. */
    @Test
    void catchUpGoesThroughJobLocks() throws Exception {
        jdbc.sql("DELETE FROM sys_job_run").update();
        post(bearer(mvc, ADMIN), "{\"to\":\"+1h\",\"confirm\":\"TUA\"}").andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT DISTINCT job FROM sys_job_run").query(String.class).list()).contains("asg.renewal",
                "req.swap-expiry", "app.expiry", "asg.forfeit", "asg.release", "bil.overdue", "bil.payment-reminder",
                "bil.meter-reminder", "req.escalation", "mnt.inspection", "auth.schedule-reminder",
                "bil.refund-account-retention");
    }

    /** TC-CFG-610: two Admins jumping at once: both jumps count, one after the other. */
    @Test
    void concurrentJumpsDoNotStack() throws Exception {
        String admin = bearer(mvc, ADMIN);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        List<java.util.concurrent.Future<Integer>> done = pool.invokeAll(List.of(
                () -> post(admin, "{\"to\":\"+1h\",\"confirm\":\"TUA\"}").andReturn().getResponse().getStatus(),
                () -> post(admin, "{\"to\":\"+1h\",\"confirm\":\"TUA\"}").andReturn().getResponse().getStatus()));
        pool.shutdown();
        for (java.util.concurrent.Future<Integer> f : done) {
            assertThat(f.get()).isEqualTo(200);
        }
        assertThat(demoClock.offset().toSeconds()).isBetween(7199L, 7201L);
        assertThat(jdbc.sql("SELECT offset_seconds FROM sys_demo_clock").query(Long.class).single()).isBetween(7199L, 7201L);
    }

    /** TC-CFG-611: resetting a stage puts the clock back to real time. */
    @Test
    void resetPutsClockBack() throws Exception {
        post(bearer(mvc, ADMIN), "{\"to\":\"+1d\",\"confirm\":\"TUA\"}").andExpect(status().isOk());
        clockService.resetOffset();
        assertThat(demoClock.offset()).isEqualTo(Duration.ZERO);
        assertThat(jdbc.sql("SELECT offset_seconds FROM sys_demo_clock").query(Long.class).single()).isZero();
    }

    private org.springframework.test.web.servlet.ResultActions post(String auth, String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/admin/demo/clock")
                .header(HttpHeaders.AUTHORIZATION, auth).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body));
    }

    private void jump(Duration offset) {
        jdbc.sql("UPDATE sys_demo_clock SET offset_seconds = :s").param("s", offset.toSeconds()).update();
        demoClock.apply(offset);
    }
}
