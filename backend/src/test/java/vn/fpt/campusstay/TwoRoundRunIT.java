package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.bearer;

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

import vn.fpt.campusstay.service.inventory.BedOccupancy;

/** Two-round assignment, runs and commits (spec 2026-12-04 §7; TC-ASG-730…735). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TwoRoundRunIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    BedOccupancy occupancy;

    ApplyFlow flow;
    long termId;

    @BeforeEach
    void setUp() {
        flow = new ApplyFlow(mvc, jdbc);
        termId = flow.openTerm();
        // Each test starts from a Term with nobody placed or waiting (runs need every Application settled).
        jdbc.sql("""
                UPDATE asg_allocation SET status = 'CANCELLED', ended_at = now(), end_reason = 'CANCELLED'
                WHERE term_id = :t AND status IN ('HELD', 'ACTIVE')
                """).param("t", termId).update();
        jdbc.sql("UPDATE app_application SET status = 'CANCELLED' WHERE term_id = :t AND status <> 'CANCELLED'")
                .param("t", termId).update();
        jdbc.sql("UPDATE asg_run SET status = 'DISCARDED' WHERE term_id = :t AND status IN ('RUNNING', 'PROPOSED', 'IN_REVIEW')")
                .param("t", termId).update();
    }

    private ResultActions postJson(String path, String auth, String body) throws Exception {
        return mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** Applies, pays and approves; returns each student's sign-in and Application code. */
    private List<String[]> approved(String roomType, String roomClass, int... students) throws Exception {
        List<String[]> result = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (int n : students) {
            String auth = bearer(mvc, StayFlow.student(n));
            ApplyFlow.Applied app = flow.apply(auth, roomType, roomClass, "{\"mode\":\"auto\"}");
            flow.pay(auth, app.depositInvoiceId());
            result.add(new String[] { auth, app.id() });
            ids.add("\"" + app.id() + "\"");
        }
        postJson("/applications/bulk-review", bearer(mvc, MANAGER_A),
                "{\"ids\":[" + String.join(",", ids) + "],\"decision\":\"Approved\"}").andExpect(status().isOk());
        return result;
    }

    private ResultActions run(String extra) throws Exception {
        return postJson("/assignment-runs", bearer(mvc, MANAGER_A), "{\"termId\":\"%d\"%s}".formatted(termId, extra));
    }

    private String runAndCommit() throws Exception {
        String run = JsonPath.read(run(",\"round\":1").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(), "$.id");
        postJson("/assignment-runs/" + run + "/commit", bearer(mvc, MANAGER_A), "{\"block\":\"A\"}")
                .andExpect(status().isNoContent());
        return run;
    }

    private String allocationStatus(String applicationCode) {
        return jdbc.sql("""
                SELECT a.status FROM asg_allocation a JOIN app_application p ON p.id = a.application_id
                WHERE p.code = :code
                """).param("code", applicationCode).query(String.class).optional().orElse(null);
    }

    /** TC-ASG-730: Round 1 runs once its registration closed; a dry run may preview before. */
    @Test
    void roundOneRunWaitsForRegistrationToClose() throws Exception {
        approved("2-bed", "Standard", 1, 2);
        run(",\"round\":1").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ROUND_NOT_CLOSED"));
        run(",\"dryRun\":true").andExpect(status().isOk());
    }

    /** TC-ASG-746: a round runs only once every Application of the round is settled (Deposit, roommate, decision). */
    @Test
    void roundRunWaitsForEveryApplicationToBeSettled() throws Exception {
        approved("2-bed", "Standard", 13, 14);
        String auth = bearer(mvc, StayFlow.student(15));
        ApplyFlow.Applied waiting = flow.apply(auth, "2-bed", "Standard", "{\"mode\":\"auto\"}");
        flow.pay(auth, waiting.depositInvoiceId());
        flow.closeRegistration(termId);
        run(",\"round\":1").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPLICATIONS_OPEN"));
        run(",\"dryRun\":true").andExpect(status().isOk());
        postJson("/applications/bulk-review", bearer(mvc, MANAGER_A),
                "{\"ids\":[\"" + waiting.id() + "\"],\"decision\":\"Approved\"}").andExpect(status().isOk());
        run(",\"round\":1").andExpect(status().isOk());
    }

    /** TC-ASG-731: Round 2 waits for Round 1 to be published; a Term without Round-2 milestones has none. */
    @Test
    void roundTwoRunWaitsForRoundOnePublication() throws Exception {
        flow.closeRegistration(termId);
        run(",\"round\":2").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ROUND1_NOT_PUBLISHED"));
        jdbc.sql("UPDATE cfg_term SET round2_closes_at = NULL, round2_results_by = NULL WHERE id = :t")
                .param("t", termId).update();
        run(",\"round\":2").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NO_ROUND2"));
    }

    /** TC-ASG-732: a commit holds the Beds; the students see nothing and pay nothing until publication. */
    @Test
    void commitHoldsTheBedsUntilPublication() throws Exception {
        List<String[]> apps = approved("2-bed", "Standard", 5, 6);
        flow.closeRegistration(termId);
        runAndCommit();

        for (String[] app : apps) {
            assertThat(allocationStatus(app[1])).as("allocation of %s", app[1]).isEqualTo("HELD");
            assertThat(flow.statuses(app[0])).containsExactly("Approved");
            mvc.perform(get("/students/me/allocation?termId=" + termId).header(HttpHeaders.AUTHORIZATION, app[0]))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.allocation").doesNotExist());
            assertThat(jdbc.sql("""
                    SELECT count(*) FROM bil_invoice i JOIN app_application p ON p.id = i.application_id
                    WHERE p.code = :code AND i.type = 'BALANCE'
                    """).param("code", app[1]).query(Long.class).single()).as("Balance Invoices").isZero();
        }
    }

    /** TC-ASG-733: a held Allocation is in no list, yet its Bed is promised to nobody else. */
    @Test
    void heldAllocationsStayOutOfEveryList() throws Exception {
        List<String[]> apps = approved("2-bed", "Standard", 7, 8);
        flow.closeRegistration(termId);
        runAndCommit();
        record Held(long bedId, String room, String studentCode) {
        }
        Held held = jdbc.sql("""
                SELECT a.bed_id, r.code AS room, s.student_code FROM asg_allocation a
                JOIN app_application p ON p.id = a.application_id JOIN inv_bed b ON b.id = a.bed_id
                JOIN inv_room r ON r.id = b.room_id JOIN auth_student s ON s.user_id = a.student_id
                WHERE p.code = :code
                """).param("code", apps.get(0)[1])
                .query((rs, i) -> new Held(rs.getLong("bed_id"), rs.getString("room"), rs.getString("student_code")))
                .single();

        String hub = mvc.perform(get("/inventory/rooms/" + held.room() + "/hub").header(HttpHeaders.AUTHORIZATION,
                bearer(mvc, MANAGER_A))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(hub).doesNotContain(held.studentCode());
        assertThat(occupancy.bedsPromised(List.of(termId), List.of(held.bedId()))).containsExactly(held.bedId());
        assertThat(occupancy.bedsInUse(List.of(held.bedId()))).containsExactly(held.bedId());
    }

    /** TC-ASG-734: a student alone of a kind is left out in Round 1, and the Block commits without resolving it. */
    @Test
    void roundOneLeavesALoneStudentOut() throws Exception {
        List<String[]> apps = approved("2-bed", "Basic", 10);
        flow.closeRegistration(termId);
        String run = runAndCommit();

        assertThat(jdbc.sql("""
                SELECT i.issue_code FROM asg_proposal_item i JOIN app_application p ON p.id = i.application_id
                WHERE p.code = :code AND i.run_id = (SELECT id FROM asg_run WHERE kind = 'REAL' ORDER BY id DESC LIMIT 1)
                """).param("code", apps.get(0)[1]).query(String.class).single()).isEqualTo("NO_GROUP");
        assertThat(allocationStatus(apps.get(0)[1])).isNull();
        assertThat(run).startsWith("RUN-");
    }

    /** TC-ASG-735: Round 1 needs the Round-2 milestones: Not-placed students are told when Round 2 closes. */
    @Test
    void roundOneNeedsRoundTwoMilestones() throws Exception {
        approved("2-bed", "Standard", 11, 12);
        flow.closeRegistration(termId);
        jdbc.sql("UPDATE cfg_term SET round2_closes_at = NULL, round2_results_by = NULL WHERE id = :t")
                .param("t", termId).update();
        run(",\"round\":1").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROUND2_MILESTONES_MISSING"));
    }
}
