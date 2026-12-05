package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;

/** Publishing a round of the assignment (spec 2026-12-04 §7.3; TC-ASG-736…742, TC-APP-030). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RoundPublicationIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    ApplyFlow flow;
    long termId;

    @BeforeEach
    void setUp() {
        flow = new ApplyFlow(mvc, jdbc);
        termId = flow.openTerm();
        // Each test starts with no Allocation, run or Application of the test Term left by the one before.
        jdbc.sql("""
                UPDATE asg_allocation SET status = 'CANCELLED', ended_at = now(), end_reason = 'CANCELLED'
                WHERE term_id = :t AND status IN ('HELD', 'ACTIVE')
                """).param("t", termId).update();
        jdbc.sql("UPDATE asg_run SET status = 'DISCARDED' WHERE term_id = :t AND status <> 'COMMITTED'")
                .param("t", termId).update();
        jdbc.sql("UPDATE app_application SET status = 'CANCELLED' WHERE term_id = :t AND status NOT IN ('CANCELLED')")
                .param("t", termId).update();
    }

    private ResultActions postJson(String path, String auth, String body) throws Exception {
        return mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private String manager() throws Exception {
        return bearer(mvc, MANAGER_A);
    }

    /** Applies, pays and approves; returns each student's sign-in and Application code. */
    private List<String[]> approved(String roomType, String roomClass, int... students) throws Exception {
        List<String[]> result = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (int n : students) {
            String auth = bearer(mvc, StayFlow.student(n));
            ApplyFlow.Applied app = flow.apply(auth, roomType, roomClass, "{\"mode\":\"auto\"}");
            flow.pay(auth, app.depositInvoiceId());
            result.add(new String[] { auth, app.id(), app.depositInvoiceId() });
            ids.add("\"" + app.id() + "\"");
        }
        postJson("/applications/bulk-review", manager(),
                "{\"ids\":[" + String.join(",", ids) + "],\"decision\":\"Approved\"}").andExpect(status().isOk());
        return result;
    }

    private String run(int round) throws Exception {
        return JsonPath.read(postJson("/assignment-runs", manager(), "{\"termId\":\"%d\",\"round\":%d}"
                .formatted(termId, round)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                "$.id");
    }

    /** Commits every Block of the run. */
    private void commit(String run) throws Exception {
        List<String> blocks = jdbc.sql("""
                SELECT b.code FROM asg_run_block rb JOIN inv_building b ON b.id = rb.building_id
                WHERE rb.run_id = :run ORDER BY b.code
                """).param("run", Long.parseLong(run.substring(4))).query(String.class).list();
        for (String block : blocks) {
            postJson("/assignment-runs/" + run + "/commit", manager(), "{\"block\":\"" + block + "\"}")
                    .andExpect(status().isNoContent());
        }
    }

    private ResultActions publish(int round) throws Exception {
        return postJson("/assignment-rounds/%d/%d/publish".formatted(termId, round), manager(), "{}");
    }

    private String allocationStatus(String applicationCode) {
        return jdbc.sql("""
                SELECT a.status FROM asg_allocation a JOIN app_application p ON p.id = a.application_id
                WHERE p.code = :code ORDER BY a.id DESC LIMIT 1
                """).param("code", applicationCode).query(String.class).optional().orElse(null);
    }

    private long balances(String applicationCode) {
        return jdbc.sql("""
                SELECT count(*) FROM bil_invoice i JOIN app_application p ON p.id = i.application_id
                WHERE p.code = :code AND i.type = 'BALANCE'
                """).param("code", applicationCode).query(Long.class).single();
    }

    private String applicationStatus(String applicationCode) {
        return jdbc.sql("SELECT status FROM app_application WHERE code = :code").param("code", applicationCode)
                .query(String.class).single();
    }

    private long notifications(String applicationCode, String key) {
        return jdbc.sql("""
                SELECT count(*) FROM ntf_notification n JOIN app_application p ON p.student_id = n.user_id
                WHERE p.code = :code AND n.event_key = :k
                """).param("code", applicationCode).param("k", key).query(Long.class).single();
    }

    /** Round 1 of three students of a 2-bed kind, run, committed and published. */
    private List<String[]> publishedRoundOne(int... students) throws Exception {
        List<String[]> apps = approved("2-bed", "Standard", students);
        flow.closeRegistration(termId);
        commit(run(1));
        publish(1).andExpect(status().isOk());
        return apps;
    }

    /** TC-ASG-736: a round is published once every Block of its run is committed. */
    @Test
    void publishWaitsForEveryBlock() throws Exception {
        approved("2-bed", "Standard", 21, 22);
        flow.closeRegistration(termId);
        run(1);
        publish(1).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ROUND_NOT_COMMITTED"));
    }

    /** TC-ASG-737: publishing Round 1 shows the placed students their Rooms and tells the one left out. */
    @Test
    void publishingRoundOneShowsRoomsAndTellsTheRest() throws Exception {
        List<String[]> apps = publishedRoundOne(31, 32, 33);

        int allocated = 0;
        for (String[] app : apps) {
            if ("ACTIVE".equals(allocationStatus(app[1]))) {
                allocated++;
                assertThat(applicationStatus(app[1])).isEqualTo("ALLOCATED");
                assertThat(balances(app[1])).isEqualTo(1);
            } else {
                assertThat(applicationStatus(app[1])).isEqualTo("NOT_PLACED");
                assertThat(notifications(app[1], "NOT_PLACED")).isEqualTo(1);
            }
        }
        assertThat(allocated).isEqualTo(2);
        mvc.perform(get("/assignment-rounds?termId=" + termId).header(HttpHeaders.AUTHORIZATION, manager()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].round").value(1))
                .andExpect(jsonPath("$.items[0].publishedAt").isNotEmpty())
                .andExpect(jsonPath("$.items[1].publishedAt").doesNotExist());
    }

    /** TC-APP-030: a Not-placed student sees the status and why on their Application. */
    @Test
    void notPlacedStudentSeesTheChoiceDeadline() throws Exception {
        List<String[]> apps = publishedRoundOne(34, 35, 36);
        String[] left = apps.stream().filter(a -> applicationStatus(a[1]).equals("NOT_PLACED")).findFirst()
                .orElseThrow();
        String page = mvc.perform(get("/applications/" + left[1]).header(HttpHeaders.AUTHORIZATION, left[0]))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Not placed"))
                .andReturn().getResponse().getContentAsString();
        assertThat(page).contains("Not placed");
    }

    /** TC-ASG-738: publishing after the round's deadline still works and is audited as late. */
    @Test
    void latePublicationIsAudited() throws Exception {
        approved("2-bed", "Standard", 23, 24);
        jdbc.sql("""
                UPDATE cfg_term SET registration_opens_at = now() - interval '3 days',
                                    registration_closes_at = now() - interval '2 days',
                                    results_published_at = now() - interval '1 day' WHERE id = :t
                """).param("t", termId).update();
        commit(run(1));
        publish(1).andExpect(status().isOk()).andExpect(jsonPath("$.late").value(true));
        assertThat(jdbc.sql("""
                SELECT count(*) FROM shared_audit_log WHERE action = 'ROUND_PUBLISHED' AND tone = 'WARNING'
                  AND change ->> 'late' = 'true'
                """).query(Long.class).single()).isPositive();
    }

    /** TC-ASG-739: a Balance due too soon after publication gets the minimum time to pay (72 hours). */
    @Test
    void balanceGetsTheMinimumTimeToPay() throws Exception {
        List<String[]> apps = approved("2-bed", "Standard", 25, 26);
        flow.closeRegistration(termId);
        jdbc.sql("UPDATE cfg_term SET balance_due_at = now() + interval '2 hours' WHERE id = :t").param("t", termId)
                .update();
        commit(run(1));
        publish(1).andExpect(status().isOk());
        Instant due = jdbc.sql("""
                SELECT i.due_at FROM bil_invoice i JOIN app_application p ON p.id = i.application_id
                WHERE p.code = :code AND i.type = 'BALANCE'
                """).param("code", apps.get(0)[1]).query(Instant.class).single();
        assertThat(Duration.between(Instant.now().plus(Duration.ofHours(72)), due).abs())
                .isLessThan(Duration.ofMinutes(1));
    }

    /** TC-ASG-740: Round 2 cancels whoever is left and refunds the whole Deposit; it is published once. */
    @Test
    void roundTwoCancelsAndRefundsWhoIsLeft() throws Exception {
        List<String[]> apps = approved("6-bed", "Premium", 27);
        flow.closeRegistration(termId);
        commit(run(1));
        publish(1).andExpect(status().isOk());
        String code = apps.get(0)[1];
        assertThat(applicationStatus(code)).isEqualTo("NOT_PLACED");

        // The student chose Round 2 (PR 3 does it through the student's choice); no Bed of the kind is left.
        jdbc.sql("UPDATE app_application SET status = 'APPROVED', round = 2 WHERE code = :c").param("c", code).update();
        jdbc.sql("UPDATE cfg_term SET round2_closes_at = now() - interval '1 minute' WHERE id = :t")
                .param("t", termId).update();
        String premium6 = """
                UPDATE inv_bed SET status = :s WHERE room_id IN (
                  SELECT r.id FROM inv_room r JOIN cfg_room_type t ON t.id = r.room_type_id
                  JOIN cfg_room_class c ON c.id = r.room_class_id WHERE t.name = '6-bed' AND c.name = 'Premium')
                  AND status IN ('IN_SERVICE', 'OUT_OF_SERVICE')
                """;
        jdbc.sql(premium6).param("s", "OUT_OF_SERVICE").update();
        try {
            commit(run(2));
            publish(2).andExpect(status().isOk()).andExpect(jsonPath("$.cancelled").value(1));
        } finally {
            jdbc.sql(premium6).param("s", "IN_SERVICE").update();
        }
        assertThat(applicationStatus(code)).isEqualTo("CANCELLED");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM bil_refund r JOIN bil_invoice i ON i.id = r.invoice_id
                WHERE i.code = :inv AND r.amount = i.amount
                """).param("inv", apps.get(0)[2]).query(Long.class).single()).isEqualTo(1);
        assertThat(notifications(code, "NO_BED_LEFT")).isEqualTo(1);
        publish(2).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ROUND_PUBLISHED"));
    }

    /** TC-ASG-741: a round is published once; Balances are issued once. */
    @Test
    void roundIsPublishedOnce() throws Exception {
        List<String[]> apps = publishedRoundOne(37, 38, 39);
        publish(1).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ROUND_PUBLISHED"));
        for (String[] app : apps) {
            assertThat(balances(app[1])).isLessThanOrEqualTo(1);
        }
    }

    /** TC-ASG-742: a student who cancels between the commit and the publication loses the held Bed. */
    @Test
    void cancelledBeforePublicationLosesTheHeldBed() throws Exception {
        List<String[]> apps = approved("2-bed", "Standard", 28, 29);
        flow.closeRegistration(termId);
        commit(run(1));
        // The student can no longer cancel (registration closed); the office rejects them instead (not enrolled).
        mvc.perform(post("/applications/" + apps.get(0)[1] + "/cancel").header(HttpHeaders.AUTHORIZATION,
                apps.get(0)[0])).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CANNOT_CANCEL"));
        jdbc.sql("UPDATE app_application SET status = 'REJECTED', decision_note = 'Not enrolled' WHERE code = :c").param("c", apps.get(0)[1]).update();
        publish(1).andExpect(status().isOk());
        assertThat(allocationStatus(apps.get(0)[1])).isEqualTo("CANCELLED");
        assertThat(balances(apps.get(0)[1])).isZero();
        assertThat(allocationStatus(apps.get(1)[1])).isEqualTo("ACTIVE");
    }
}
