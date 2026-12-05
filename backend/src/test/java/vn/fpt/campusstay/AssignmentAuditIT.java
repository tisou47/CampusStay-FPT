package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.MANAGER_B;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;

/**
 * Workflow audit of review, assignment runs and commits (plan 2026-12-04, TC-ASG-716…717, TC-APP-029): edges no
 * other test covers.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AssignmentAuditIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    vn.fpt.campusstay.service.application.Applications applications;

    @Autowired
    org.springframework.transaction.PlatformTransactionManager transactions;

    ApplyFlow flow;
    StayFlow stay;

    @BeforeEach
    void setUp() {
        flow = new ApplyFlow(mvc, jdbc);
        stay = new StayFlow(mvc, jdbc, flow, flow.openTerm());
    }

    private ResultActions postJson(String path, String auth, String body) throws Exception {
        return mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** Applies, pays and approves the students; returns the final run's code. */
    private String finalRun(String roomType, String roomClass, int... students) throws Exception {
        String manager = bearer(mvc, MANAGER_A);
        List<String> ids = new ArrayList<>();
        for (int n : students) {
            String auth = bearer(mvc, StayFlow.student(n));
            ApplyFlow.Applied app = flow.apply(auth, roomType, roomClass, "{\"mode\":\"auto\"}");
            flow.pay(auth, app.depositInvoiceId());
            ids.add("\"" + app.id() + "\"");
        }
        postJson("/applications/bulk-review", manager, "{\"ids\":[" + String.join(",", ids) + "],\"decision\":\"Approved\"}")
                .andExpect(status().isOk());
        flow.closeRegistration(stay.termId());
        return JsonPath.read(postJson("/assignment-runs", manager, "{\"termId\":\"%d\"}".formatted(stay.termId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    /**
     * TC-ASG-716: the Managers of Block A and Block B commit their Blocks at the same moment: the run ends Committed,
     * so Round 2 is not blocked by a run every Block of which is committed.
     */
    @Test
    void twoBlocksCommittedAtOnceCloseTheRun() throws Exception {
        String run = finalRun("2-bed", "Standard", 1, 2, 25, 26);
        String a = bearer(mvc, MANAGER_A);
        String b = bearer(mvc, MANAGER_B);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Callable<Integer> commitA = () -> postJson("/assignment-runs/" + run + "/commit", a,
                "{\"block\":\"A\",\"reason\":\"Test\"}").andReturn().getResponse().getStatus();
        Callable<Integer> commitB = () -> postJson("/assignment-runs/" + run + "/commit", b,
                "{\"block\":\"B\",\"reason\":\"Test\"}").andReturn().getResponse().getStatus();
        Future<Integer> fa = pool.submit(commitA);
        Future<Integer> fb = pool.submit(commitB);
        assertThat(List.of(fa.get(), fb.get())).containsOnly(204);
        pool.shutdown();
        assertThat(jdbc.sql("SELECT status FROM asg_run_block WHERE run_id = (SELECT id FROM asg_run "
                + "WHERE status <> 'DISCARDED' AND kind = 'REAL' ORDER BY id DESC LIMIT 1)").query(String.class).list())
                .as("Blocks").containsOnly("COMMITTED");
        assertThat(jdbc.sql("SELECT status FROM asg_run WHERE kind = 'REAL' ORDER BY id DESC LIMIT 1")
                .query(String.class).single()).as("run").isEqualTo("COMMITTED");
    }

    /**
     * TC-ASG-717: a Block committed two hours before the Term's "Balance due" milestone does not give its students two
     * hours to pay the Balance (then forfeit the Bed): they get at least the late-commit window.
     */
    @Test
    void commitJustBeforeTheBalanceMilestoneLeavesTimeToPay() throws Exception {
        jdbc.sql("UPDATE cfg_term SET balance_due_at = now() + interval '2 hours' WHERE id = :t")
                .param("t", stay.termId()).update();
        List<StayFlow.Applied> placed = stay.runRound1("2-bed", "Standard", 3);
        Timestamp due = jdbc.sql("""
                SELECT i.due_at FROM bil_invoice i JOIN app_application a ON a.id = i.application_id
                WHERE a.code = :app AND i.type = 'BALANCE'
                """).param("app", placed.get(0).applicationId()).query(Timestamp.class).single();
        assertThat(Duration.between(Instant.now(), due.toInstant())).as("time to pay the Balance")
                .isGreaterThan(Duration.ofHours(71));
    }

    /** Applied, paid, approved and Waitlisted, with an open Round-2 offer. */
    private StayFlow.Applied waitlistedWithOffer(int student) throws Exception {
        String auth = bearer(mvc, StayFlow.student(student));
        ApplyFlow.Applied app = flow.apply(auth, "6-bed", "Premium", "{\"mode\":\"auto\"}");
        flow.pay(auth, app.depositInvoiceId());
        postJson("/applications/bulk-review", bearer(mvc, MANAGER_A),
                "{\"ids\":[\"%s\"],\"decision\":\"Approved\"}".formatted(app.id())).andExpect(status().isOk());
        jdbc.sql("UPDATE app_application SET status = 'WAITLISTED' WHERE code = :code").param("code", app.id()).update();
        Rounds.offer(jdbc, applications, transactions, app.id(), "A-505");
        return new StayFlow.Applied(auth, app.id());
    }

    /**
     * TC-APP-029: a Waitlisted student with an open Round-2 offer is declared not enrolled: the offer closes and its
     * Beds go back to others at once, rather than being held until the offer expires.
     */
    @Test
    void notEnrolledWaitlistedStudentReleasesTheOffer() throws Exception {
        StayFlow.Applied app = waitlistedWithOffer(18);
        String manager = bearer(mvc, MANAGER_A);
        String detail = mvc.perform(multipart("/reconciliations").file(new MockMultipartFile("file", "list.csv",
                "text/csv", "student_code,reason\nSE190018,Withdrawn\n".getBytes(StandardCharsets.UTF_8)))
                .param("termId", String.valueOf(stay.termId())).param("kind", "leavers")
                .header(HttpHeaders.AUTHORIZATION, manager)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        String run = JsonPath.read(detail, "$.run.id");
        String item = JsonPath.<List<String>>read(detail,
                "$.items[?(@.group == 1 && @.studentCode == 'SE190018')].id").getFirst();
        postJson("/reconciliations/" + run + "/items/" + item + "/resolve", manager,
                "{\"outcome\":\"Not enrolled\",\"note\":\"On the leavers list.\"}").andExpect(status().isOk());
        assertThat(flow.statuses(app.auth())).containsExactly("Rejected");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM app_round2_option o JOIN app_round2_offer f ON f.id = o.offer_id
                JOIN app_application a ON a.id = f.application_id WHERE a.code = :code AND o.held
                """).param("code", app.applicationId()).query(Long.class).single()).as("held Beds").isZero();
        mvc.perform(get("/students/me/round2-offer").header(HttpHeaders.AUTHORIZATION, app.auth()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.offer")
                        .value((Object) null));
    }
}
