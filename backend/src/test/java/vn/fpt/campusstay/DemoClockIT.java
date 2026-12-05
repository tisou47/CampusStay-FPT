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
import java.util.Map;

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
@Import({PostgresTestcontainer.class, DemoClockIT.SlowJob.class})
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
    javax.sql.DataSource dataSource;

    @Autowired
    org.springframework.context.ApplicationContext context;

    @Autowired
    vn.fpt.campusstay.service.setting.DemoResetService resetService;

    @Autowired
    org.springframework.transaction.PlatformTransactionManager txManager;

    org.springframework.transaction.support.TransactionTemplate tx;

    @org.junit.jupiter.api.BeforeEach
    void tx() {
        tx = new org.springframework.transaction.support.TransactionTemplate(txManager);
    }

    @Autowired
    DemoClockLoader loader;

    @Autowired
    vn.fpt.campusstay.service.setting.DemoClockService clockService;

    @AfterEach
    void backToRealTime() {
        jdbc.sql("UPDATE sys_demo_clock SET offset_seconds = 0").update();
        // As a stage reset does: going back to real time starts a new jump log.
        jdbc.sql("DELETE FROM sys_demo_jump WHERE status <> 'RUNNING'").update();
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
        Map<String, Object> jump = DemoJumps.run(mvc, admin, "{\"to\":\"+1d\",\"confirm\":\"TUA\"}");
        assertThat(DemoJumps.result(jump, "app.expiry")).containsEntry("processed", 1).containsEntry("ok", true);
        assertThat(flow.statuses(student)).containsExactly("Expired");
        mvc.perform(get("/admin/demo/clock").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(header().string("X-Demo-Offset", "86400"));
    }

    /** TC-CFG-609: the catch-up goes through the jobs' locks: every job records its run. */
    @Test
    void catchUpGoesThroughJobLocks() throws Exception {
        jdbc.sql("DELETE FROM sys_job_run").update();
        DemoJumps.run(mvc, bearer(mvc, ADMIN), "{\"to\":\"+1h\",\"confirm\":\"TUA\"}");
        assertThat(jdbc.sql("SELECT DISTINCT job FROM sys_job_run").query(String.class).list()).contains("asg.renewal",
                "req.swap-expiry", "app.expiry", "asg.forfeit", "asg.release", "bil.overdue", "bil.payment-reminder",
                "bil.meter-reminder", "req.escalation", "mnt.inspection", "auth.schedule-reminder",
                "bil.refund-account-retention");
    }

    /** TC-CFG-610: a second jump while one runs is refused; the first one ends as planned. */
    @Test
    void secondJumpWhileRunningIsRefused() throws Exception {
        long term = new ApplyFlow(mvc, jdbc).openTerm();
        String admin = bearer(mvc, ADMIN);
        SlowJob.on = true;
        try {
            post(admin, "{\"to\":\"" + term + ":registration_closes_at\",\"confirm\":\"TUA\"}").andExpect(status().isAccepted());
            post(admin, "{\"to\":\"+1h\",\"confirm\":\"TUA\"}").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("DEMO_JUMP_RUNNING"));
        } finally {
            SlowJob.on = false;
        }
        DemoJumps.awaitIdle(mvc, admin);
        assertThat(demoClock.offset()).isGreaterThan(Duration.ofDays(29));
    }

    /** TC-CFG-626: a jump answers at once and reports its progress while it runs, then ends Done. */
    @Test
    void jumpAnswersAtOnceAndReportsProgress() throws Exception {
        long term = new ApplyFlow(mvc, jdbc).openTerm();
        String admin = bearer(mvc, ADMIN);
        SlowJob.on = true;
        boolean sawProgress = false;
        String id;
        try {
            long start = System.currentTimeMillis();
            String started = post(admin, "{\"to\":\"" + term + ":registration_closes_at\",\"confirm\":\"TUA\"}")
                    .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
            assertThat(System.currentTimeMillis() - start).isLessThan(2000);
            id = com.jayway.jsonpath.JsonPath.read(started, "$.jumpId");
            for (int i = 0; i < 100 && !sawProgress; i++) {
                Map<String, Object> running = com.jayway.jsonpath.JsonPath.read(DemoJumps.clockStatus(mvc, admin), "$.running");
                if (running != null) {
                    int done = (Integer) running.get("stopsDone");
                    sawProgress = done > 0 && done < (Integer) running.get("stopsTotal");
                }
                Thread.sleep(100);
            }
        } finally {
            SlowJob.on = false;
        }
        Map<String, Object> jump = DemoJumps.await(mvc, admin, id);
        assertThat(sawProgress).isTrue();
        assertThat(jump).containsEntry("status", "Done");
        assertThat(jump.get("stopsDone")).isEqualTo(jump.get("stopsTotal"));
    }

    /** TC-CFG-627: the jump log keeps each job's result with a label for the audience. */
    @Test
    void jumpLogKeepsResultsWithLabels() throws Exception {
        Map<String, Object> jump = DemoJumps.run(mvc, bearer(mvc, ADMIN), "{\"to\":\"+1d\",\"confirm\":\"TUA\"}");
        assertThat(DemoJumps.result(jump, "app.expiry")).containsEntry("labelVi", "Đơn và lựa chọn Vòng 2 hết hạn")
                .containsEntry("labelEn", "Applications and Round-2 offers expired");
        assertThat(jump).containsEntry("labelVi", "+1 ngày");
    }

    /** TC-CFG-611: resetting a stage puts the clock back to real time. */
    @Test
    void resetPutsClockBack() throws Exception {
        DemoJumps.run(mvc, bearer(mvc, ADMIN), "{\"to\":\"+1d\",\"confirm\":\"TUA\"}");
        clockService.resetOffset();
        assertThat(demoClock.offset()).isEqualTo(Duration.ZERO);
        assertThat(jdbc.sql("SELECT offset_seconds FROM sys_demo_clock").query(Long.class).single()).isZero();
    }

    /** TC-CFG-615: the device takeover guard reads sessions in real time: a jump does not let a second account take a signed-in phone. */
    @Test
    void deviceGuardKeepsRealTime() throws Exception {
        String first = bearer(mvc, "se190033@student.campusstay.test");
        String second = bearer(mvc, "se190034@student.campusstay.test");
        device(first, "tok-demo-clock").andExpect(status().isNoContent());
        jump(Duration.ofDays(40));
        device(second, "tok-demo-clock").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DEVICE_IN_USE"));
    }

    /** TC-CFG-616: a stage reset during a long jump wins: the clock ends at real time, not at the jump's target. */
    @Test
    void resetDuringAJumpWins() throws Exception {
        long term = new ApplyFlow(mvc, jdbc).openTerm();
        String admin = bearer(mvc, ADMIN);
        SlowJob.on = true;
        try {
            post(admin, "{\"to\":\"" + term + ":registration_closes_at\",\"confirm\":\"TUA\"}").andExpect(status().isAccepted());
            Thread.sleep(1500);
            tx.executeWithoutResult(s -> clockService.resetOffset());
        } finally {
            SlowJob.on = false;
        }
        assertThat(demoClock.offset()).isEqualTo(Duration.ZERO);
        assertThat(jdbc.sql("SELECT offset_seconds FROM sys_demo_clock").query(Long.class).single()).isZero();
    }

    /** TC-CFG-617: a job the scheduler is running when the clock stops is waited for, not skipped. */
    @Test
    void catchUpWaitsForARunningJob() throws Exception {
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        flow.openTerm();
        String student = bearer(mvc, "se190035@student.campusstay.test");
        ApplyFlow.Applied app = flow.apply(student, "4-bed", "Basic", null);
        jdbc.sql("UPDATE app_application SET deposit_due_at = now() + interval '1 hour' WHERE code = :c").param("c", app.id()).update();
        java.util.concurrent.CountDownLatch locked = new java.util.concurrent.CountDownLatch(1);
        Thread holder = new Thread(() -> {
            try (java.sql.Connection c = dataSource.getConnection()) {
                c.setAutoCommit(false);
                try (var s = c.prepareStatement("SELECT pg_advisory_xact_lock(?, ?)")) {
                    s.setInt(1, 0x4A4F4253);
                    s.setInt(2, "app.expiry".hashCode());
                    s.execute();
                }
                locked.countDown();
                Thread.sleep(1500);
                c.rollback();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        holder.start();
        locked.await();
        Map<String, Object> jump = DemoJumps.run(mvc, bearer(mvc, ADMIN), "{\"to\":\"+1d\",\"confirm\":\"TUA\"}");
        assertThat(DemoJumps.result(jump, "app.expiry")).containsEntry("processed", 1);
        holder.join();
        assertThat(flow.statuses(student)).containsExactly("Expired");
    }

    /** TC-CFG-618: the record of job runs keeps real time, so System health stays right after a reset. */
    @Test
    void jobRunsKeepRealTime() throws Exception {
        DemoJumps.run(mvc, bearer(mvc, ADMIN), "{\"to\":\"+1d\",\"confirm\":\"TUA\"}");
        Instant latest = jdbc.sql("SELECT max(started_at) FROM sys_job_run").query(java.sql.Timestamp.class).single().toInstant();
        assertThat(Duration.between(latest, Instant.now()).abs()).isLessThan(Duration.ofMinutes(5));
    }

    /** TC-CFG-619: a request refused by Spring Security (401) still says how far the clock runs ahead. */
    @Test
    void refusedRequestsCarryTheOffset() throws Exception {
        jump(Duration.ofDays(1));
        mvc.perform(get("/admin/demo/clock")).andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Demo-Offset", "86400"));
    }

    /** TC-CFG-620: the Audit Log keeps real time: an action after a 5-day jump is recorded now, not 5 days ahead. */
    @Test
    void auditLogKeepsRealTime() throws Exception {
        jump(Duration.ofDays(5));
        DemoJumps.run(mvc, bearer(mvc, ADMIN), "{\"to\":\"+1h\",\"confirm\":\"TUA\"}");
        Instant at = jdbc.sql("SELECT max(at) FROM shared_audit_log WHERE action = 'DEMO_CLOCK_SET'")
                .query(java.sql.Timestamp.class).single().toInstant();
        assertThat(Duration.between(at, Instant.now()).abs()).isLessThan(Duration.ofMinutes(5));
    }

    /** TC-CFG-621: the offset is read again when the server is ready (the ApplicationReadyEvent listener). */
    @Test
    void offsetIsReadWhenTheServerIsReady() {
        jdbc.sql("UPDATE sys_demo_clock SET offset_seconds = 7200").update();
        context.publishEvent(new org.springframework.boot.context.event.ApplicationReadyEvent(
                new org.springframework.boot.SpringApplication(), new String[0],
                (org.springframework.context.ConfigurableApplicationContext) context, Duration.ZERO));
        assertThat(demoClock.offset()).isEqualTo(Duration.ofHours(2));
    }

    /** TC-CFG-622: two Admins jumping to the same milestone at once: the first moves the clock, the second is refused. */
    @Test
    void sameMilestoneTwiceAtOnce() throws Exception {
        long term = new ApplyFlow(mvc, jdbc).openTerm();
        String admin = bearer(mvc, ADMIN);
        String body = "{\"to\":\"" + term + ":registration_closes_at\",\"confirm\":\"TUA\"}";
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        List<java.util.concurrent.Future<Integer>> done = pool.invokeAll(List.of(
                () -> post(admin, body).andReturn().getResponse().getStatus(),
                () -> post(admin, body).andReturn().getResponse().getStatus()));
        pool.shutdown();
        List<Integer> statuses = new java.util.ArrayList<>();
        for (java.util.concurrent.Future<Integer> f : done) {
            statuses.add(f.get());
        }
        // The second is refused: 409 while the first still runs, or 400 once it reached the milestone (now passed).
        assertThat(statuses).containsOnlyOnce(202).hasSize(2);
        assertThat(statuses.stream().filter(s -> s != 202).findFirst().orElseThrow()).isIn(400, 409);
        DemoJumps.awaitIdle(mvc, admin);
        assertThat(demoClock.offset()).isGreaterThan(Duration.ofDays(29));
    }

    /** TC-CFG-623: a demo server always says how far the clock runs ahead, 0 at real time, so the apps show the clock. */
    @Test
    void headerAtRealTime() throws Exception {
        mvc.perform(get("/admin/demo/clock").header(HttpHeaders.AUTHORIZATION, bearer(mvc, ADMIN)))
                .andExpect(header().string("X-Demo-Offset", "0"));
    }

    /** TC-CFG-624: resetting a stage starts a new demo: the jump log is emptied. */
    @Test
    void resetClearsJumpLog() {
        jdbc.sql("INSERT INTO sys_demo_jump (target, label_vi, label_en, status, stops_total, stops_done, started_at) VALUES ('+1h', '+1 giờ', '+1 hour', 'DONE', 1, 1, now())").update();
        tx.executeWithoutResult(s -> resetService.clearJumpLog());
        assertThat(jdbc.sql("SELECT count(*) FROM sys_demo_jump").query(Long.class).single()).isZero();
    }

    /** TC-CFG-625: a jump left running by a stopped server is marked failed when the server is ready again. */
    @Test
    void restartMarksRunningJumpFailed() {
        jdbc.sql("DELETE FROM sys_demo_jump").update();
        jdbc.sql("INSERT INTO sys_demo_jump (target, label_vi, label_en, status, stops_total, stops_done, started_at) VALUES ('+1d', '+1 ngày', '+1 day', 'RUNNING', 2, 1, now())").update();
        loader.ready();
        assertThat(jdbc.sql("SELECT status || ':' || (finished_at IS NOT NULL) FROM sys_demo_jump").query(String.class).single())
                .isEqualTo("FAILED:true");
    }

    /** TC-CFG-628: without a Term in its requests window the route still shows its 17 steps; the next Term's steps have no milestone and none is reached. */
    @Test
    void routeWithoutTerms() throws Exception {
        String json = DemoJumps.clockStatus(mvc, bearer(mvc, ADMIN));
        List<Object> keys = com.jayway.jsonpath.JsonPath.read(json, "$.route[?(@.step in [3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 15, 16])].milestoneKey");
        List<Object> passed = com.jayway.jsonpath.JsonPath.read(json, "$.route[*].passed");
        assertThat((List<?>) com.jayway.jsonpath.JsonPath.read(json, "$.route")).hasSize(17);
        assertThat(keys).containsOnlyNulls();
        assertThat(passed).containsOnly(false);
    }

    /** TC-CFG-629: a +1 hour jump that passes M3 gives the route's M3 step its evidence; the timeline shows the Term. */
    @Test
    void evidenceFromAJumpPassingTheMilestone() throws Exception {
        new ApplyFlow(mvc, jdbc).openTerm();
        jdbc.sql("""
                UPDATE cfg_term SET publish_at = now() - interval '3 days', requests_open_at = now() - interval '2 days', requests_close_at = now() + interval '30 minutes',
                       decisions_due_at = now() + interval '2 days', reconciliation_due_at = now() + interval '3 days',
                       fees_issue_at = now() + interval '4 days', fees_due_at = now() + interval '5 days'
                WHERE code = :c
                """).param("c", ApplyFlow.TERM_CODE).update();
        try {
            String admin = bearer(mvc, ADMIN);
            DemoJumps.run(mvc, admin, "{\"to\":\"+1h\",\"confirm\":\"TUA\"}");
            String json = DemoJumps.clockStatus(mvc, admin);
            List<Boolean> passed = com.jayway.jsonpath.JsonPath.read(json, "$.route[?(@.step == 3)].passed");
            List<List<Object>> evidence = com.jayway.jsonpath.JsonPath.read(json, "$.route[?(@.step == 3)].evidence");
            assertThat(passed).containsExactly(true);
            assertThat(evidence.getFirst()).isNotEmpty();
            assertThat((List<Object>) com.jayway.jsonpath.JsonPath.read(json, "$.timeline[?(@.role == 'N1')].code"))
                    .containsExactly(ApplyFlow.TERM_CODE);
        } finally {
            jdbc.sql("""
                    UPDATE cfg_term SET publish_at = NULL, requests_open_at = NULL, requests_close_at = NULL, decisions_due_at = NULL,
                           reconciliation_due_at = NULL, fees_issue_at = NULL, fees_due_at = NULL WHERE code = :c
                    """).param("c", ApplyFlow.TERM_CODE).update();
        }
    }

    /** TC-CFG-630: one jump passing two milestones: its results show on the last step it reached; the step it passed says so. */
    @Test
    void evidenceOnTheLastStepAJumpReached() throws Exception {
        new ApplyFlow(mvc, jdbc).openTerm();
        jdbc.sql("""
                UPDATE cfg_term SET publish_at = now() - interval '3 days', requests_open_at = now() - interval '2 days',
                       requests_close_at = now() + interval '20 minutes', decisions_due_at = now() + interval '40 minutes',
                       reconciliation_due_at = now() + interval '3 days', fees_issue_at = now() + interval '4 days',
                       fees_due_at = now() + interval '5 days'
                WHERE code = :c
                """).param("c", ApplyFlow.TERM_CODE).update();
        try {
            String admin = bearer(mvc, ADMIN);
            DemoJumps.run(mvc, admin, "{\"to\":\"+1h\",\"confirm\":\"TUA\"}");
            String json = DemoJumps.clockStatus(mvc, admin);
            List<List<Object>> m3 = com.jayway.jsonpath.JsonPath.read(json, "$.route[?(@.step == 3)].evidence");
            List<List<Object>> m4 = com.jayway.jsonpath.JsonPath.read(json, "$.route[?(@.step == 5)].evidence");
            List<String> passedBy = com.jayway.jsonpath.JsonPath.read(json, "$.route[?(@.step == 3)].passedBy");
            assertThat(m3.getFirst()).isEmpty();
            assertThat(m4.getFirst()).isNotEmpty();
            assertThat(passedBy).containsExactly("+1 giờ");
        } finally {
            jdbc.sql("""
                    UPDATE cfg_term SET publish_at = NULL, requests_open_at = NULL, requests_close_at = NULL, decisions_due_at = NULL,
                           reconciliation_due_at = NULL, fees_issue_at = NULL, fees_due_at = NULL WHERE code = :c
                    """).param("c", ApplyFlow.TERM_CODE).update();
        }
    }

    /** TC-CFG-631: once Term N's check-out deadline passed, its steps keep their milestones (passed), not "load stage A". */
    @Test
    void termNStaysOnTheRouteAfterItsCheckOut() throws Exception {
        String admin = bearer(mvc, ADMIN);
        String key = com.jayway.jsonpath.JsonPath.<List<String>>read(DemoJumps.clockStatus(mvc, admin), "$.route[?(@.step == 13)].milestoneKey").getFirst();
        long term = Long.parseLong(key.split(":")[0]);
        var before = jdbc.sql("SELECT stay_end, check_out_by FROM cfg_term WHERE id = :id").param("id", term).query().singleRow();
        jdbc.sql("UPDATE cfg_term SET stay_end = current_date - 3, check_out_by = current_date - 2 WHERE id = :id").param("id", term).update();
        try {
            String json = DemoJumps.clockStatus(mvc, admin);
            List<String> keys = com.jayway.jsonpath.JsonPath.read(json, "$.route[?(@.step == 13)].milestoneKey");
            List<Boolean> passed = com.jayway.jsonpath.JsonPath.read(json, "$.route[?(@.step == 13)].passed");
            assertThat(keys).containsExactly(key);
            assertThat(passed).containsExactly(true);
        } finally {
            jdbc.sql("UPDATE cfg_term SET stay_end = :e, check_out_by = :c WHERE id = :id").param("e", before.get("stay_end"))
                    .param("c", before.get("check_out_by")).param("id", term).update();
        }
    }

    /** TC-CFG-632: a RUNNING row left by a jump whose end could not be written does not block the demo clock: it fails and the new jump starts. */
    @Test
    void staleRunningJumpDoesNotBlock() throws Exception {
        jdbc.sql("INSERT INTO sys_demo_jump (target, label_vi, label_en, status, stops_total, stops_done, started_at) VALUES ('+1d', '+1 ngày', '+1 day', 'RUNNING', 3, 1, now())").update();
        Map<String, Object> jump = DemoJumps.run(mvc, bearer(mvc, ADMIN), "{\"to\":\"+1h\",\"confirm\":\"TUA\"}");
        assertThat(jump).containsEntry("status", "Done");
        assertThat(jdbc.sql("SELECT count(*) FROM sys_demo_jump WHERE status = 'FAILED'").query(Long.class).single()).isEqualTo(1);
    }

    /** TC-CFG-633: a jump asked while a stage is being loaded is refused with its own reason, not "a jump is running". */
    @Test
    void jumpDuringAResetSaysSo() throws Exception {
        String admin = bearer(mvc, ADMIN);
        java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        Thread resetting = new Thread(() -> tx.executeWithoutResult(s -> {
            clockService.resetOffset();
            held.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        resetting.start();
        held.await();
        try {
            post(admin, "{\"to\":\"+1h\",\"confirm\":\"TUA\"}").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("DEMO_RESET_RUNNING"));
        } finally {
            release.countDown();
            resetting.join();
        }
    }

    private org.springframework.test.web.servlet.ResultActions device(String auth, String token) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/devices")
                .header(HttpHeaders.AUTHORIZATION, auth).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"platform\":\"android\"}"));
    }

    /** A job that takes 200 ms per stop while {@code on}, so a long jump lasts long enough to reset in the middle. */
    @org.springframework.boot.test.context.TestConfiguration
    static class SlowJob {
        static volatile boolean on;

        @org.springframework.context.annotation.Bean
        vn.fpt.campusstay.common.job.CatchUpJob.Source slowJob() {
            return () -> List.of(new vn.fpt.campusstay.common.job.CatchUpJob("test.slow", 999, "Tác vụ chậm (test)", "Slow job (test)", () -> {
                if (on) {
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return 0;
            }));
        }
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
