package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import vn.fpt.campusstay.service.application.ApplicationService;
import vn.fpt.campusstay.service.application.Applications;
import vn.fpt.campusstay.service.assignment.RoundPublication;
import vn.fpt.campusstay.service.setting.FeePolicy;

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

    @Autowired
    FeePolicy fees;

    @Autowired
    ApplicationService applicationService;

    @Autowired
    RoundPublication rounds;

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
        jdbc.sql("UPDATE cfg_term SET round1_warned_at = NULL, round2_warned_at = NULL WHERE id = :t")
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

    // ---------------------------------------------------------------- the Not-placed choice

    String choice(String roomType, String roomClass) {
        return "{\"roomTypeId\":\"%s\",\"roomClassId\":\"%s\"}".formatted(flow.roomTypeId(roomType),
                flow.roomClassId(roomClass));
    }

    ResultActions toRound2(String[] app, String roomType, String roomClass) throws Exception {
        return postJson("/applications/" + app[1] + "/round2", app[0], choice(roomType, roomClass));
    }

    ResultActions withdraw(String[] app) throws Exception {
        return postJson("/applications/" + app[1] + "/withdraw", app[0], "{}");
    }

    long refunds(String code) {
        return jdbc.sql("""
                SELECT count(*) FROM bil_refund r JOIN app_application a ON a.id = r.source_id
                WHERE r.source_type = 'APPLICATION_CANCEL' AND a.code = :c
                """).param("c", code).query(Long.class).single();
    }

    long depositAmount(String code) {
        return jdbc.sql("SELECT deposit_amount FROM app_application WHERE code = :c").param("c", code)
                .query(Long.class).single();
    }

    long termPrice(String code) {
        return jdbc.sql("SELECT term_price FROM app_application WHERE code = :c").param("c", code)
                .query(Long.class).single();
    }

    /** TC-APP-035: a Not-placed student moves to Round 2; the paid Deposit carries over. */
    @Test
    void notPlacedMovesToRound2() throws Exception {
        String[] app = notPlaced(45);
        inRoundTwoRegistration();
        toRound2(app, "2-bed", "Standard").andExpect(status().isOk())
                .andExpect(jsonPath("$.applicationId").value(app[1]))
                .andExpect(jsonPath("$.depositPaid").value(depositAmount(app[1])));
        assertThat(appStatus(app[1])).isEqualTo("APPROVED");
        assertThat(round(app[1])).isEqualTo(2);
        assertThat(applications.find(List.of(id(app[1]))).get(id(app[1])).fromRound1()).isTrue();
        assertThat(jdbc.sql("SELECT status FROM bil_invoice WHERE code = :c").param("c", app[2]).query(String.class)
                .single()).isEqualTo("PAID");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM app_application_event WHERE application_id = :id AND text = 'Moved to Round 2'
                """).param("id", id(app[1])).query(Long.class).single()).isEqualTo(1);
    }

    /** TC-APP-036: another Room Class in the Round-2 form changes the price, not the Deposit. */
    @Test
    void round2ChoiceChangesThePrice() throws Exception {
        String[] app = notPlaced(46);
        long deposit = depositAmount(app[1]);
        inRoundTwoRegistration();
        toRound2(app, "2-bed", "Basic").andExpect(status().isOk());
        long expected = fees.termPrice(termId, Long.parseLong(flow.roomTypeId("2-bed")),
                Long.parseLong(flow.roomClassId("Basic"))).orElseThrow();
        assertThat(termPrice(app[1])).isEqualTo(expected);
        assertThat(depositAmount(app[1])).isEqualTo(deposit);
    }

    /** TC-APP-037: a Not-placed student takes the whole Deposit back, once. */
    @Test
    void notPlacedTakesTheRefund() throws Exception {
        String[] app = notPlaced(47);
        inRoundTwoRegistration();
        withdraw(app).andExpect(status().isOk()).andExpect(jsonPath("$.refund").value(depositAmount(app[1])));
        assertThat(appStatus(app[1])).isEqualTo("CANCELLED");
        assertThat(refunds(app[1])).isEqualTo(1);
        withdraw(app).andExpect(status().isConflict());
        assertThat(refunds(app[1])).isEqualTo(1);
    }

    /** TC-APP-038: once Round-2 registration closed, neither choice is taken. */
    @Test
    void choiceClosedAfterRound2Registration() throws Exception {
        String[] app = notPlaced(48);
        inRoundTwoRegistration();
        jdbc.sql("""
                UPDATE cfg_term SET round2_closes_at = now() - interval '1 minute',
                                    round2_results_by = now() + interval '2 days' WHERE id = :t
                """).param("t", termId).update();
        toRound2(app, "2-bed", "Standard").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROUND2_CLOSED"));
        withdraw(app).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ROUND2_CLOSED"));
        assertThat(appStatus(app[1])).isEqualTo("NOT_PLACED");
    }

    /** TC-APP-039: one member of an invited pair moves to Round 2: the pair is broken for both. */
    @Test
    void movingBreaksThePair() throws Exception {
        String[] one = notPlaced(31);
        String[] two = notPlaced(32);
        jdbc.sql("""
                UPDATE app_application SET roommate_mode = 'INVITE',
                       partner_application_id = CASE WHEN id = :a THEN :b ELSE :a END
                WHERE id IN (:a, :b)
                """).param("a", id(one[1])).param("b", id(two[1])).update();
        inRoundTwoRegistration();
        toRound2(one, "2-bed", "Standard").andExpect(status().isOk());
        for (String code : List.of(one[1], two[1])) {
            assertThat(jdbc.sql("""
                    SELECT roommate_mode || '/' || coalesce(partner_application_id::text, '-')
                    FROM app_application WHERE code = :c
                    """).param("c", code).query(String.class).single()).isEqualTo("AUTO/-");
        }
        assertThat(appStatus(two[1])).isEqualTo("NOT_PLACED");
    }

    /** TC-APP-040: another student's Application is not found. */
    @Test
    void otherStudentsApplicationIs404() throws Exception {
        String[] app = notPlaced(33);
        inRoundTwoRegistration();
        String other = bearer(mvc, StayFlow.student(34));
        postJson("/applications/" + app[1] + "/round2", other, choice("2-bed", "Standard"))
                .andExpect(status().isNotFound());
        postJson("/applications/" + app[1] + "/withdraw", other, "{}").andExpect(status().isNotFound());
    }

    /** TC-APP-041: the student's Application shows the choice, its deadline and the Deposit that comes back. */
    @Test
    void detailShowsTheChoice() throws Exception {
        String[] app = notPlaced(35);
        inRoundTwoRegistration();
        mvc.perform(get("/applications/" + app[1]).header(HttpHeaders.AUTHORIZATION, app[0]))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notPlaced.reason").value("Not enough students chose this kind of Room to fill one"))
                .andExpect(jsonPath("$.notPlaced.chooseBy").isNotEmpty())
                .andExpect(jsonPath("$.notPlaced.depositPaid").value(depositAmount(app[1])));
    }

    // ---------------------------------------------------------------- jobs

    long notifications(String email, String key) {
        return jdbc.sql("""
                SELECT count(*) FROM ntf_notification n JOIN auth_user u ON u.id = n.user_id
                WHERE u.email = :e AND n.event_key = :k
                """).param("e", email).param("k", key).query(Long.class).single();
    }

    void round2ClosesIn(String interval) {
        jdbc.sql("UPDATE cfg_term SET round2_closes_at = now() + CAST(:i AS interval) WHERE id = :t")
                .param("i", interval).param("t", termId).update();
    }

    /** Round 1 closed yesterday, its results due in {@code hours}, not published. */
    void roundOneDueIn(int hours) {
        jdbc.sql("""
                UPDATE cfg_term SET registration_opens_at = now() - interval '5 days',
                                    registration_closes_at = now() - interval '1 day',
                                    results_published_at = now() + make_interval(hours => :h),
                                    round1_published_at = NULL
                WHERE id = :t
                """).param("h", hours).param("t", termId).update();
    }

    /** TC-APP-042: Round-2 registration closes without the student's choice: cancelled, Deposit refunded once. */
    @Test
    void notPlacedCancelledWhenRound2Closes() throws Exception {
        String[] app = notPlaced(36);
        inRoundTwoRegistration();
        round2ClosesIn("-1 minute");
        long before = notifications(StayFlow.student(36), "NOT_PLACED_EXPIRED");
        assertThat(applicationService.expireNotPlaced()).isGreaterThanOrEqualTo(1);
        assertThat(appStatus(app[1])).isEqualTo("CANCELLED");
        assertThat(refunds(app[1])).isEqualTo(1);
        assertThat(notifications(StayFlow.student(36), "NOT_PLACED_EXPIRED")).isEqualTo(before + 1);
        applicationService.expireNotPlaced();
        assertThat(refunds(app[1])).isEqualTo(1);
        assertThat(notifications(StayFlow.student(36), "NOT_PLACED_EXPIRED")).isEqualTo(before + 1);
    }

    /** TC-APP-043: a Not-placed student is reminded 3 days and 1 day before Round-2 registration closes, once each. */
    @Test
    void notPlacedRemindedTwice() throws Exception {
        String[] app = notPlaced(37);
        inRoundTwoRegistration();
        long before = notifications(StayFlow.student(37), "NOT_PLACED_REMINDER");
        round2ClosesIn("60 hours");
        applicationService.remindNotPlaced();
        applicationService.remindNotPlaced();
        assertThat(notifications(StayFlow.student(37), "NOT_PLACED_REMINDER")).isEqualTo(before + 1);
        round2ClosesIn("12 hours");
        applicationService.remindNotPlaced();
        applicationService.remindNotPlaced();
        assertThat(notifications(StayFlow.student(37), "NOT_PLACED_REMINDER")).isEqualTo(before + 2);
        assertThat(jdbc.sql("SELECT not_placed_reminders FROM app_application WHERE code = :c").param("c", app[1])
                .query(Integer.class).single()).isEqualTo(2);
    }

    /** TC-ASG-743: Managers are warned once when a round's results deadline is near and it is not published. */
    @Test
    void managersWarnedBeforePublicationDeadline() {
        roundOneDueIn(24);
        long before = notifications(MANAGER_A, "ROUND_RESULTS_DUE");
        rounds.warnDue();
        rounds.warnDue();
        assertThat(notifications(MANAGER_A, "ROUND_RESULTS_DUE")).isEqualTo(before + 1);
    }

    /** TC-ASG-744: a published round warns nobody. */
    @Test
    void noWarningOncePublished() {
        roundOneDueIn(24);
        jdbc.sql("UPDATE cfg_term SET round1_published_at = now() WHERE id = :t").param("t", termId).update();
        long before = notifications(MANAGER_A, "ROUND_RESULTS_DUE");
        rounds.warnDue();
        assertThat(notifications(MANAGER_A, "ROUND_RESULTS_DUE")).isEqualTo(before);
    }

    /** TC-ASG-745: the Manager dashboard lists an unpublished round close to its deadline. */
    @Test
    void dashboardShowsRoundResultsDue() throws Exception {
        roundOneDueIn(24);
        mvc.perform(get("/dashboards/manager?termId=" + termId).header(HttpHeaders.AUTHORIZATION,
                bearer(mvc, MANAGER_A))).andExpect(status().isOk())
                .andExpect(jsonPath("$.waiting[?(@.kind == 'round-results')].title").value("Round 1 results due"));
    }

    /** TC-APP-044: a Round-2 Application's timeline points at the Round-2 results, not Round 1's. */
    @Test
    void round2TimelineShowsRound2Results() throws Exception {
        inRoundTwoRegistration();
        String[] app = approved(38, "2-bed", "Standard");
        mvc.perform(get("/applications/" + app[1]).header(HttpHeaders.AUTHORIZATION, app[0]))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[?(@.title == 'Round 2 results')]").isNotEmpty())
                .andExpect(jsonPath("$.events[?(@.title == 'Assignment results')]").isEmpty());
    }

    /** TC-APP-045: a Round-2 Application's results date is Round 2's, not Round 1's (the "Approved" notice). */
    @Test
    void round2DetailShowsRound2ResultsDate() throws Exception {
        inRoundTwoRegistration();
        String[] app = approved(40, "2-bed", "Standard");
        java.time.Instant round2 = jdbc.sql("SELECT round2_results_by FROM cfg_term WHERE id = :t").param("t", termId)
                .query(java.time.OffsetDateTime.class).single().toInstant();
        String body = mvc.perform(get("/applications/" + app[1]).header(HttpHeaders.AUTHORIZATION, app[0]))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String given = com.jayway.jsonpath.JsonPath.read(body, "$.resultsPublishedAt");
        assertThat(java.time.Instant.parse(given)).isEqualTo(round2);
    }

    /** Whether the Application's Deposit (and its Invoice) is due exactly when the Term's {@code column} says. */
    boolean depositDueAt(ApplyFlow.Applied app, String column) {
        return jdbc.sql("""
                SELECT count(*) FROM app_application a JOIN cfg_term t ON t.id = a.term_id
                JOIN bil_invoice i ON i.code = :invoice
                WHERE a.code = :code AND a.deposit_due_at = t.%s AND i.due_at = t.%s
                """.formatted(column, column)).param("invoice", app.depositInvoiceId()).param("code", app.id())
                .query(Long.class).single() == 1;
    }

    /** TC-APP-046: a Deposit is due by the registration close of its round at the latest (Round 1 and Round 2). */
    @Test
    void depositDueByRegistrationClose() throws Exception {
        jdbc.sql("UPDATE cfg_term SET registration_closes_at = now() + interval '2 hours' WHERE id = :t")
                .param("t", termId).update();
        ApplyFlow.Applied one = flow.apply(bearer(mvc, StayFlow.student(41)), "2-bed", "Standard",
                "{\"mode\":\"auto\"}");
        assertThat(depositDueAt(one, "registration_closes_at")).isTrue();

        inRoundTwoRegistration();
        round2ClosesIn("2 hours");
        ApplyFlow.Applied two = flow.apply(bearer(mvc, StayFlow.student(42)), "2-bed", "Standard",
                "{\"mode\":\"auto\"}");
        assertThat(depositDueAt(two, "round2_closes_at")).isTrue();
    }

    /** TC-APP-047: a roommate invitation expires by registration close at the latest. */
    @Test
    void invitationEndsByRegistrationClose() throws Exception {
        jdbc.sql("UPDATE cfg_term SET registration_closes_at = now() + interval '2 hours' WHERE id = :t")
                .param("t", termId).update();
        ApplyFlow.Applied app = flow.apply(bearer(mvc, StayFlow.student(41)), "2-bed", "Standard",
                "{\"mode\":\"invite\",\"studentCode\":\"SE190043\"}");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM app_roommate_invitation v JOIN app_application a ON a.id = v.inviter_application_id
                JOIN cfg_term t ON t.id = a.term_id
                WHERE a.code = :code AND v.expires_at = t.registration_closes_at
                """).param("code", app.id()).query(Long.class).single()).isEqualTo(1);
    }

    ResultActions cancel(String[] app) throws Exception {
        return postJson("/applications/" + app[1] + "/cancel", app[0], "{}");
    }

    /** TC-APP-048: a Round-1 student cancels only while Round-1 registration is open, and the paid Deposit is kept. */
    @Test
    void cancelOnlyWhileRoundOneIsOpenAndKeepsTheDeposit() throws Exception {
        String[] open = approved(41, "2-bed", "Standard");
        mvc.perform(get("/applications/" + open[1]).header(HttpHeaders.AUTHORIZATION, open[0]))
                .andExpect(jsonPath("$.canCancel").value(true))
                .andExpect(jsonPath("$.cancelPolicy").value(org.hamcrest.Matchers.containsString("not refunded")));
        cancel(open).andExpect(status().isNoContent());
        assertThat(appStatus(open[1])).isEqualTo("CANCELLED");
        assertThat(refunds(open[1])).isZero();
        assertThat(jdbc.sql("SELECT status FROM bil_invoice WHERE code = :c").param("c", open[2]).query(String.class)
                .single()).isEqualTo("PAID");

        String[] closed = approved(42, "2-bed", "Standard");
        flow.closeRegistration(termId);
        cancel(closed).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CANNOT_CANCEL"));
    }

    /** TC-APP-049: a Round-2 Application (moved from Round 1) cancels while Round-2 registration is open, keeping nothing. */
    @Test
    void round2CancelFollowsRound2Registration() throws Exception {
        String[] moved = notPlaced(41);
        inRoundTwoRegistration();
        toRound2(moved, "2-bed", "Standard").andExpect(status().isOk());
        cancel(moved).andExpect(status().isNoContent());
        assertThat(appStatus(moved[1])).isEqualTo("CANCELLED");
        assertThat(refunds(moved[1])).isZero();

        String[] late = approved(42, "2-bed", "Standard");
        round2ClosesIn("-1 minute");
        cancel(late).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CANNOT_CANCEL"));
    }

    /** TC-RPT-022: the occupancy report counts Not-placed students with the waitlisted, and says what they do next. */
    @Test
    void occupancyCountsNotPlaced() throws Exception {
        notPlaced(39);
        mvc.perform(get("/reports/occupancy").param("termId", String.valueOf(termId))
                        .header(HttpHeaders.AUTHORIZATION, bearer(mvc, TestAuth.ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.waitlisted").value(1))
                .andExpect(jsonPath("$.summary.waitlistNote").value("Not-placed students choose Round 2 or a refund."));
    }
}
