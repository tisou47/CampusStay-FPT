package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.fpt.campusstay.event.StudentNotEnrolled;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.application.Applications;

/**
 * The student's side of the two-round assignment (spec 2026-12-04 §5, §8): Round-2 registration, the Not-placed
 * choice and the jobs around Round-2 registration close (TC-APP-031…043, TC-ASG-743…745).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TwoRoundStudentIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Applications applications;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    ApplicationEventPublisher events;

    ApplyFlow flow;
    long termId;

    @BeforeEach
    void setUp() {
        flow = new ApplyFlow(mvc, jdbc);
        termId = flow.openTerm();
        jdbc.sql("""
                UPDATE asg_allocation SET status = 'CANCELLED', ended_at = now(), end_reason = 'CANCELLED'
                WHERE term_id = :t AND status IN ('HELD', 'ACTIVE')
                """).param("t", termId).update();
        jdbc.sql("UPDATE app_application SET status = 'CANCELLED' WHERE term_id = :t AND status <> 'CANCELLED'")
                .param("t", termId).update();
    }

    ResultActions postJson(String path, String auth, String body) throws Exception {
        return mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** Round 1 published a minute ago and Round-2 registration open for four more days. */
    void inRoundTwoRegistration() {
        jdbc.sql("""
                UPDATE cfg_term SET registration_opens_at = now() - interval '5 days',
                                    registration_closes_at = now() - interval '2 days',
                                    results_published_at = now() - interval '1 minute',
                                    round1_published_at = now() - interval '1 minute',
                                    round2_closes_at = now() + interval '4 days',
                                    round2_results_by = now() + interval '6 days'
                WHERE id = :t
                """).param("t", termId).update();
    }

    /** Applies, pays and has a Manager approve. @return { sign-in, Application code, Deposit Invoice } */
    String[] approved(int student, String roomType, String roomClass) throws Exception {
        String auth = bearer(mvc, StayFlow.student(student));
        ApplyFlow.Applied app = flow.apply(auth, roomType, roomClass, "{\"mode\":\"auto\"}");
        flow.pay(auth, app.depositInvoiceId());
        postJson("/applications/bulk-review", bearer(mvc, MANAGER_A),
                "{\"ids\":[\"" + app.id() + "\"],\"decision\":\"Approved\"}").andExpect(status().isOk());
        return new String[] { auth, app.id(), app.depositInvoiceId() };
    }

    /** An approved Round-1 Application that Round 1's publication left Not placed. */
    String[] notPlaced(int student) throws Exception {
        String[] app = approved(student, "2-bed", "Standard");
        long id = id(app[1]);
        new TransactionTemplate(transactions).executeWithoutResult(s ->
                applications.notPlaced(id, "Not enough students chose this kind of Room to fill one"));
        return app;
    }

    long id(String code) {
        return jdbc.sql("SELECT id FROM app_application WHERE code = :c").param("c", code).query(Long.class).single();
    }

    String appStatus(String code) {
        return jdbc.sql("SELECT status FROM app_application WHERE code = :c").param("c", code).query(String.class)
                .single();
    }

    int round(String code) {
        return jdbc.sql("SELECT round FROM app_application WHERE code = :c").param("c", code).query(Integer.class)
                .single();
    }

    // ---------------------------------------------------------------- Round-2 registration

    /** TC-APP-031: a new student applies during Round-2 registration; the Application belongs to Round 2. */
    @Test
    void newStudentAppliesInRound2() throws Exception {
        inRoundTwoRegistration();
        String[] app = approved(41, "2-bed", "Standard");
        assertThat(appStatus(app[1])).isEqualTo("APPROVED");
        assertThat(round(app[1])).isEqualTo(2);
    }

    /** TC-APP-032: between Round-1 close and the Round-1 results deadline nobody applies. */
    @Test
    void noApplicationBetweenTheRounds() throws Exception {
        flow.closeRegistration(termId);
        String auth = bearer(mvc, StayFlow.student(42));
        flow.submit(auth, flow.body("2-bed", "Standard", "{\"mode\":\"auto\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REGISTRATION_CLOSED"));
    }

    /** TC-APP-033: a Not-placed student already has a live Application and cannot apply again in Round 2. */
    @Test
    void notPlacedStudentCannotApplyAgain() throws Exception {
        String[] app = notPlaced(43);
        inRoundTwoRegistration();
        flow.submit(app[0], flow.body("2-bed", "Standard", "{\"mode\":\"auto\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_ELIGIBLE"));
    }

    /** TC-APP-034: a Not-placed student found not enrolled is rejected. */
    @Test
    void notEnrolledRejectsNotPlaced() throws Exception {
        String[] app = notPlaced(44);
        long student = jdbc.sql("SELECT id FROM auth_user WHERE email = :e").param("e", StayFlow.student(44))
                .query(Long.class).single();
        long manager = jdbc.sql("SELECT id FROM auth_user WHERE email = :e").param("e", MANAGER_A)
                .query(Long.class).single();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthenticatedUser(manager, MANAGER_A, "Manager", Role.MANAGER, null, null, "en", true, null,
                        Set.of(), 0L), null, List.of()));
        try {
            new TransactionTemplate(transactions).executeWithoutResult(s ->
                    events.publishEvent(new StudentNotEnrolled(student, termId, "Not on the list")));
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(appStatus(app[1])).isEqualTo("REJECTED");
    }
}
