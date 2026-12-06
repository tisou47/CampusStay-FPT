package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.STAFF_A;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.util.List;

import com.jayway.jsonpath.JsonPath;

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

import vn.fpt.campusstay.service.assignment.DoorCodeRelease;
import vn.fpt.campusstay.service.assignment.RenewalService;
import vn.fpt.campusstay.service.assignment.TerminationService;
import vn.fpt.campusstay.service.application.ApplicationService;
import vn.fpt.campusstay.service.application.Round2Service;

/**
 * Money and Beds at the edges of the Term milestones (plan 2026-12, rules R1–R7, R10, R11, R16; TC-REG-700…719): late
 * fees, terminations of continued residents, claims confirmed or rejected after the Bed was released, debt that is only
 * claimed, Applications nobody decided.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MoneyAndBedIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RenewalService renewals;

    @Autowired
    DoorCodeRelease release;

    ApplyFlow flow;
    StayFlow stay;
    RenewalFlow renewal;
    long next;

    @BeforeEach
    void setUp() {
        flow = new ApplyFlow(mvc, jdbc);
        stay = new StayFlow(mvc, jdbc, flow, flow.openTerm());
        renewal = new RenewalFlow(jdbc, stay);
        next = renewal.openNextTerm();
        renewal.reset();
    }

    private ResultActions postJson(String path, String auth, String body) throws Exception {
        return mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions getAs(String path, String auth) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, auth));
    }

    private ResultActions reconcile(String auth, byte[] csv) throws Exception {
        return mvc.perform(multipart("/reconciliations").file(new MockMultipartFile("file", "enrolled.csv", "text/csv",
                csv)).param("termId", String.valueOf(next)).param("kind", "enrolled")
                .header(HttpHeaders.AUTHORIZATION, auth));
    }

    @Autowired
    TerminationService terminations;

    @Autowired
    ApplicationService applications;

    @Autowired
    Round2Service round2;

    private void closeAndReconcile(String manager, String... codes) throws Exception {
        renewal.milestone("requests_close_at", "-1 minute");
        renewals.closeDue();
        reconcile(manager, RenewalFlow.enrolled(codes)).andExpect(status().isOk());
    }

    private long active(int n, long term) {
        return jdbc.sql("""
                SELECT count(*) FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id
                WHERE u.email = :e AND a.term_id = :t AND a.status = 'ACTIVE'
                """).param("e", StayFlow.student(n)).param("t", term).query(Long.class).single();
    }

    private String terminate(String manager, int n) throws Exception {
        return JsonPath.read(postJson("/terminations", manager,
                "{\"studentCode\":\"SE19%04d\",\"reason\":\"Manager decision\",\"note\":\"Broke the rules.\"}".formatted(n))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private void overdue(String id) {
        jdbc.sql("UPDATE asg_termination SET move_out_by = current_date - 1 WHERE id = CAST(:id AS BIGINT)")
                .param("id", id).update();
        terminations.markOverdue();
    }

    private ResultActions issueFees(String manager) throws Exception {
        return postJson("/next-term-fees/issue", manager, "{\"termId\":\"%d\"}".formatted(next));
    }

    private ResultActions checkOut(String alloc, String staff) throws Exception {
        return postJson("/check-out/" + alloc, staff,
                "{\"electricity\":10,\"water\":1,\"conditionGood\":true,\"keyReturned\":true}");
    }

    private ResultActions rejectClaim(String manager, String invoice) throws Exception {
        return postJson("/payment-claims/reject", manager,
                "{\"invoiceIds\":[\"" + invoice + "\"],\"reason\":\"No transfer found\"}").andExpect(status().isOk());
    }

    private String invoiceStatus(String code) {
        return jdbc.sql("SELECT status FROM bil_invoice WHERE code = :c").param("c", code).query(String.class).single();
    }

    private List<Long> refundsOf(String invoice) {
        return jdbc.sql("""
                SELECT r.amount FROM bil_refund r JOIN bil_invoice i ON i.id = r.invoice_id WHERE i.code = :c
                """).param("c", invoice).query(Long.class).list();
    }

    private long amountOf(String invoice) {
        return jdbc.sql("SELECT amount FROM bil_invoice WHERE code = :c").param("c", invoice).query(Long.class).single();
    }

    /** TC-REG-700 (R11): "Not enrolled" for a student placed but not living here yet releases the Bed and refunds. */
    @Test
    void notEnrolledBeforeMovingIn() throws Exception {
        var a = stay.runRound1("2-bed", "Standard", 20).getFirst();
        String manager = bearer(mvc, MANAGER_A);
        String detail = mvc.perform(multipart("/reconciliations").file(new MockMultipartFile("file", "list.csv",
                "text/csv", "student_code,reason\nSE190020,Withdrawn\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .param("termId", String.valueOf(stay.termId())).param("kind", "leavers")
                .header(HttpHeaders.AUTHORIZATION, manager)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        String item = JsonPath.<List<String>>read(detail, "$.items[?(@.studentCode == 'SE190020')].id").getFirst();
        postJson("/reconciliations/" + JsonPath.read(detail, "$.run.id") + "/items/" + item + "/resolve", manager,
                "{\"outcome\":\"Not enrolled\",\"note\":\"Withdrew in October.\"}").andExpect(status().isOk());
        assertThat(active(20, stay.termId())).isZero();
        assertThat(jdbc.sql("SELECT status || ': ' || decision_note FROM app_application WHERE code = :c")
                .param("c", a.applicationId()).query(String.class).single()).isEqualTo("REJECTED: Not enrolled: Withdrew in October.");
    }

    /** TC-REG-701 (R1): fees issued late get a full payment window, also after check-in opened: paid, the door code
     * follows; unpaid, the Bed is free. */
    @Test
    void feesIssuedAfterTheirDeadline() throws Exception {
        renewal.resident(21, "A-105", "A");
        renewal.resident(34, "A-105", "B");
        renewals.openDue();
        String manager = bearer(mvc, MANAGER_A);
        String staff = bearer(mvc, STAFF_A);
        closeAndReconcile(manager, "SE190021", "SE190034");
        renewal.milestone("decisions_due_at", "-50 seconds");
        renewal.milestone("reconciliation_due_at", "-40 seconds");
        renewal.milestone("fees_issue_at", "-30 seconds");
        renewal.milestone("fees_due_at", "-1 second");
        jdbc.sql("UPDATE cfg_term SET check_in_start = CURRENT_DATE WHERE id = :t").param("t", next).update();
        issueFees(manager).andExpect(status().isOk());
        renewals.cancelUnpaidFees();
        assertThat(active(21, next)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT due_at > now() + interval '71 hours' FROM bil_invoice WHERE code = :c")
                .param("c", renewal.feeOf(21)).query(Boolean.class).single()).isTrue();

        String fee = renewal.feeOf(34);
        jdbc.sql("UPDATE bil_invoice SET due_at = now() - interval '1 minute' WHERE code = :c").param("c", fee).update();
        renewals.cancelUnpaidFees();
        assertThat(active(34, next)).isZero();

        flow.pay(bearer(mvc, StayFlow.student(21)), renewal.feeOf(21));
        postJson("/door-codes/A-105", staff, "{\"code\":\"135790\"}");
        mvc.perform(post("/door-codes/A-105/confirm").header(HttpHeaders.AUTHORIZATION, staff));
        release.releaseDue();
        assertThat(jdbc.sql("SELECT resident_at IS NOT NULL FROM asg_allocation WHERE id = CAST(:a AS BIGINT)")
                .param("a", renewal.allocationOf(21, next)).query(Boolean.class).single()).isTrue();
    }

    /** TC-REG-702 (R2): a continued resident, terminated and overdue, keeps the current Bed until the desk. */
    @Test
    void overdueTerminationOfAContinuedResident() throws Exception {
        renewal.resident(22, "A-110", "A");
        renewals.openDue();
        String manager = bearer(mvc, MANAGER_A);
        String staff = bearer(mvc, STAFF_A);
        closeAndReconcile(manager, "SE190022");
        issueFees(manager).andExpect(status().isOk());
        flow.pay(bearer(mvc, StayFlow.student(22)), renewal.feeOf(22));
        postJson("/door-codes/A-110", staff, "{\"code\":\"135792\"}");
        mvc.perform(post("/door-codes/A-110/confirm").header(HttpHeaders.AUTHORIZATION, staff));
        jdbc.sql("UPDATE cfg_term SET check_in_start = CURRENT_DATE WHERE id = :t").param("t", next).update();
        release.releaseDue();
        String alloc = renewal.allocationOf(22, next);
        overdue(terminate(manager, 22));
        assertThat(active(22, next)).isEqualTo(1);
        checkOut(alloc, staff).andExpect(status().isOk());
    }

    /**
     * TC-REG-703: an overdue Utility Invoice blocks the next-Term fee; once claimed as transferred it does not
     * (user decision 04/12/2026, replaces R3), and a rejected claim blocks it again.
     */
    @Test
    void claimedDebtNoLongerBlocksTheFee() throws Exception {
        renewal.resident(23, "A-108", "A");
        renewals.openDue();
        String manager = bearer(mvc, MANAGER_A);
        closeAndReconcile(manager, "SE190023");
        issueFees(manager).andExpect(status().isOk());
        renewal.overdueUtility(23, 250_000);
        String s = bearer(mvc, StayFlow.student(23));
        String fee = renewal.feeOf(23);
        String debt = "INV-TU-" + renewal.allocationOf(23, stay.termId());
        flow.claim(s, fee).andExpect(status().isConflict());
        flow.claim(s, debt).andExpect(status().isOk());
        rejectClaim(manager, debt);
        flow.claim(s, fee).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("UTILITY_OVERDUE"));
        flow.claim(s, debt).andExpect(status().isOk());
        flow.claim(s, fee).andExpect(status().isOk());
    }

    /** TC-REG-704 (R3): a claim made before the deadline is not a debt while Managers are slow. */
    @Test
    void claimMadeInTimeIsNoDebt() throws Exception {
        renewal.resident(30, "A-301", "A");
        renewals.openDue();
        String manager = bearer(mvc, MANAGER_A);
        closeAndReconcile(manager, "SE190030");
        issueFees(manager).andExpect(status().isOk());
        renewal.overdueUtility(30, 250_000);
        String debt = "INV-TU-" + renewal.allocationOf(30, stay.termId());
        jdbc.sql("UPDATE bil_invoice SET status = 'UNPAID', due_at = now() + interval '1 day' WHERE code = :c")
                .param("c", debt).update();
        String s = bearer(mvc, StayFlow.student(30));
        flow.claim(s, debt).andExpect(status().isOk());
        jdbc.sql("UPDATE bil_invoice SET due_at = now() - interval '1 hour' WHERE code = :c").param("c", debt).update();
        flow.claim(s, renewal.feeOf(30)).andExpect(status().isOk());
    }

    /** TC-REG-705 (R3): after too many rejected claims only a Manager records the payment. */
    @Test
    void falseClaimsAreLimited() throws Exception {
        renewal.resident(35, "A-208", "A");
        renewal.overdueUtility(35, 250_000);
        String debt = "INV-TU-" + renewal.allocationOf(35, stay.termId());
        String s = bearer(mvc, StayFlow.student(35));
        String manager = bearer(mvc, MANAGER_A);
        int limit = jdbc.sql("SELECT value::int FROM cfg_parameter WHERE key = 'payment.rejections_to_office'")
                .query(Integer.class).single();
        for (int i = 0; i < limit; i++) {
            flow.claim(s, debt).andExpect(status().isOk());
            rejectClaim(manager, debt);
        }
        flow.claim(s, debt).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CLAIMS_EXHAUSTED"));
        mvc.perform(multipart("/payments/" + debt + "/confirm")
                .file(new MockMultipartFile("receipt", "r.png", "image/png", ApplyFlow.PNG))
                .header(HttpHeaders.AUTHORIZATION, manager)).andExpect(status().is2xxSuccessful());
        assertThat(invoiceStatus(debt)).isEqualTo("PAID");
    }

    private ResultActions transfer(String action, String invoice, long received, String reference) throws Exception {
        return mvc.perform(multipart("/payments/" + invoice + "/" + action)
                .file(new MockMultipartFile("receipt", "r.png", "image/png", ApplyFlow.PNG))
                .param("received", String.valueOf(received)).param("reference", reference)
                .header(HttpHeaders.AUTHORIZATION, bearer(mvc, MANAGER_A)));
    }

    /** TC-REG-713 (R16): a transfer of another amount, or for a cancelled Invoice, never loses the student's money. */
    @Test
    void transfersOfAnotherAmount() throws Exception {
        renewal.resident(38, "A-302", "A");
        renewal.overdueUtility(38, 250_000);
        String debt = "INV-TU-" + renewal.allocationOf(38, stay.termId());
        transfer("confirm", debt, 200_000, "FT-1").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AMOUNT_SHORT"));
        assertThat(invoiceStatus(debt)).isEqualTo("OVERDUE");
        transfer("return", debt, 200_000, "FT-1").andExpect(status().isOk());
        transfer("return", debt, 200_000, "FT-1").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRANSFER_RECORDED"));
        transfer("return", debt, 250_000, "FT-2").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_PAYABLE"));
        transfer("confirm", debt, 300_000, "FT-2").andExpect(status().isNoContent());
        assertThat(invoiceStatus(debt)).isEqualTo("PAID");
        transfer("return", debt, 250_000, "FT-3").andExpect(status().isOk());
        assertThat(jdbc.sql("""
                SELECT r.amount FROM bil_refund r JOIN auth_user u ON u.id = r.student_id
                WHERE u.email = :e AND r.status = 'PENDING' ORDER BY r.id
                """).param("e", StayFlow.student(38)).query(Long.class).list())
                .containsExactly(200_000L, 50_000L, 250_000L);
    }

    /** TC-REG-706 (R4): a next-Term fee confirmed after its Bed was released is refunded in full. */
    @Test
    void feeConfirmedAfterTheBedWasReleased() throws Exception {
        renewal.resident(24, "A-109", "A");
        renewals.openDue();
        String manager = bearer(mvc, MANAGER_A);
        closeAndReconcile(manager, "SE190024");
        issueFees(manager).andExpect(status().isOk());
        String fee = renewal.feeOf(24);
        flow.claim(bearer(mvc, StayFlow.student(24)), fee).andExpect(status().isOk());
        overdue(terminate(manager, 24));
        assertThat(active(24, next)).isZero();
        flow.confirm(fee).andExpect(status().isOk());
        assertThat(invoiceStatus(fee)).isEqualTo("PAID");
        assertThat(refundsOf(fee)).containsExactly(amountOf(fee));
    }

    /** TC-REG-707 (R4): a Balance confirmed after "Not enrolled" released the Bed is refunded in full. */
    @Test
    void balanceConfirmedAfterTheBedWasReleased() throws Exception {
        var a = stay.runRound1("2-bed", "Standard", 3).getFirst();
        String balance = jdbc.sql("""
                SELECT i.code FROM bil_invoice i JOIN auth_user u ON u.id = i.student_id
                WHERE u.email = :e AND i.type = 'BALANCE'
                """).param("e", StayFlow.student(3)).query(String.class).single();
        flow.claim(a.auth(), balance).andExpect(status().isOk());
        String manager = bearer(mvc, MANAGER_A);
        String detail = mvc.perform(multipart("/reconciliations").file(new MockMultipartFile("file", "list.csv",
                "text/csv", "student_code,reason\nSE190003,Withdrawn\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .param("termId", String.valueOf(stay.termId())).param("kind", "leavers")
                .header(HttpHeaders.AUTHORIZATION, manager)).andReturn().getResponse().getContentAsString();
        String item = JsonPath.<List<String>>read(detail, "$.items[?(@.studentCode == 'SE190003')].id").getFirst();
        postJson("/reconciliations/" + JsonPath.read(detail, "$.run.id") + "/items/" + item + "/resolve", manager,
                "{\"outcome\":\"Not enrolled\",\"note\":\"Withdrew.\"}").andExpect(status().isOk());
        flow.confirm(balance).andExpect(status().isOk());
        assertThat(refundsOf(balance)).containsExactly(amountOf(balance));
    }

    /** TC-REG-708 (R5): an Application nobody decided closes with a full refund when check-in starts. */
    @Test
    void undecidedApplicationEndsWhenCheckInStarts() throws Exception {
        String s = bearer(mvc, StayFlow.student(25));
        ApplyFlow.Applied a = flow.apply(s, "4-bed", "Basic", null);
        flow.pay(s, a.depositInvoiceId());
        record Dates(Object open, Object close, Object results, Object balance, Object in, Object out) {
        }
        Dates d = jdbc.sql("SELECT * FROM cfg_term WHERE id = :t").param("t", stay.termId())
                .query((rs, i) -> new Dates(rs.getTimestamp("registration_opens_at"),
                        rs.getTimestamp("registration_closes_at"), rs.getTimestamp("results_published_at"),
                        rs.getTimestamp("balance_due_at"), rs.getDate("check_in_start"), rs.getDate("check_in_end")))
                .single();
        try {
            jdbc.sql("""
                    UPDATE cfg_term SET registration_opens_at = now() - interval '40 days',
                           registration_closes_at = now() - interval '30 days',
                           results_published_at = now() - interval '20 days', balance_due_at = now() - interval '10 days',
                           check_in_start = CURRENT_DATE - 5, check_in_end = CURRENT_DATE - 2 WHERE id = :t
                    """).param("t", stay.termId()).update();
            round2.endWaitlists();
        } finally {
            jdbc.sql("""
                    UPDATE cfg_term SET registration_opens_at = :a, registration_closes_at = :b, results_published_at = :c,
                           balance_due_at = :d, check_in_start = :e, check_in_end = :f WHERE id = :t
                    """).param("a", d.open()).param("b", d.close()).param("c", d.results()).param("d", d.balance())
                    .param("e", d.in()).param("f", d.out()).param("t", stay.termId()).update();
        }
        assertThat(flow.statuses(s)).containsExactly("Cancelled");
        assertThat(refundsOf(a.depositInvoiceId())).containsExactly(amountOf(a.depositInvoiceId()));
        getAs("/notifications", s).andExpect(jsonPath("$.items[*].link", hasItem("/student/applications/" + a.id())));
    }

    /** TC-REG-709 (R7): who becomes a resident after M2 and before M3 gets a next-Term Bed too, once. */
    @Test
    void residentAfterTheWindowOpened() throws Exception {
        renewal.resident(26, "A-106", "A");
        renewals.openDue();
        renewal.resident(27, "A-106", "B");
        assertThat(renewals.openDue()).isEqualTo(1);
        assertThat(renewals.openDue()).isZero();
        assertThat(active(27, next)).isEqualTo(1);
        String id = renewal.allocationOf(27, next);
        jdbc.sql("UPDATE asg_allocation SET status = 'CANCELLED', ended_at = now(), end_reason = 'END_OF_STAY' WHERE id = CAST(:id AS BIGINT)")
                .param("id", id).update();
        assertThat(renewals.openDue()).isZero();
        renewal.resident(40, "A-106", "C");
        renewal.milestone("requests_close_at", "-1 minute");
        assertThat(renewals.openDue()).isZero();
    }

    /** TC-REG-710 (R7): a termination cancelled after M2 gives the next-Term Bed. */
    @Test
    void terminationCancelledAfterTheWindowOpened() throws Exception {
        renewal.resident(36, "A-209", "A");
        String manager = bearer(mvc, MANAGER_A);
        String id = terminate(manager, 36);
        renewals.openDue();
        assertThat(active(36, next)).isZero();
        postJson("/terminations/" + id + "/cancel", manager, "{\"reason\":\"Mistake\"}").andExpect(status().isNoContent());
        renewals.openDue();
        assertThat(active(36, next)).isEqualTo(1);
    }

    /** TC-REG-711 (R6): a check-out refund waits for the Utility claim, and the debt is taken from it when rejected. */
    @Test
    void checkOutWithAWaitingUtilityClaim() throws Exception {
        renewal.resident(28, "A-107", "A");
        String alloc = renewal.allocationOf(28, stay.termId());
        jdbc.sql("""
                INSERT INTO bil_invoice (code, term_id, student_id, allocation_id, building_id, type, title, amount,
                                         utility_deposit, status, transfer_content, due_at, paid_at, payment_method,
                                         student_name, student_code, gender)
                SELECT 'INV-TT31-B28', a.term_id, a.student_id, a.id, r.building_id, 'BALANCE', 'Balance', 8000000, 600000,
                       'PAID', 'CSTAYB28', now(), now(), 'TRANSFER', u.display_name, s.student_code, s.gender
                FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id JOIN auth_student s ON s.user_id = u.id
                JOIN inv_bed b ON b.id = a.bed_id JOIN inv_room r ON r.id = b.room_id WHERE a.id = CAST(:a AS BIGINT)
                """).param("a", alloc).update();
        renewal.overdueUtility(28, 250_000);
        String debt = "INV-TU-" + alloc;
        flow.claim(bearer(mvc, StayFlow.student(28)), debt).andExpect(status().isOk());
        checkOut(alloc, bearer(mvc, STAFF_A)).andExpect(status().isOk());
        String manager = bearer(mvc, MANAGER_A);
        String refund = jdbc.sql("SELECT id::text FROM bil_refund WHERE source_type = 'CHECK_OUT' AND source_id = CAST(:a AS BIGINT)")
                .param("a", alloc).query(String.class).single();
        postJson("/refunds/" + refund + "/decision", manager, "{\"decision\":\"Approved\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REFUND_ON_HOLD"));
        rejectClaim(manager, debt);
        assertThat(jdbc.sql("SELECT amount FROM bil_refund WHERE id = CAST(:r AS BIGINT)").param("r", refund)
                .query(Long.class).single()).isEqualTo(350_000L);
        assertThat(invoiceStatus(debt)).isEqualTo("VOID");
        // Its release day (spec 2026-12-06 R4): the day after the next Term's check-in ends.
        jdbc.sql("UPDATE cfg_term SET check_in_start = CURRENT_DATE - 2, check_in_end = CURRENT_DATE - 1 WHERE id = :t")
                .param("t", next).update();
        try {
            postJson("/refunds/" + refund + "/decision", manager, "{\"decision\":\"Approved\"}")
                    .andExpect(status().is2xxSuccessful());
        } finally {
            jdbc.sql("UPDATE cfg_term SET check_in_end = DATE '2031-05-10' WHERE id = :t").param("t", next).update();
        }
    }

    /** TC-REG-712 (R10): nobody is checked in to a Bed somebody still lives in. */
    @Test
    void checkInWhileThePreviousOccupantIsStillThere() throws Exception {
        renewal.resident(31, "A-205", "A");
        jdbc.sql("""
                INSERT INTO asg_allocation (term_id, student_id, bed_id, source, allocated_at)
                SELECT :t, u.id, b.id, 'MANUAL', now() FROM auth_user u, inv_bed b JOIN inv_room r ON r.id = b.room_id
                WHERE u.email = :e AND r.code = 'A-205' AND b.label = 'A'
                """).param("t", next).param("e", StayFlow.student(32)).update();
        jdbc.sql("UPDATE cfg_term SET check_in_start = CURRENT_DATE - 1, check_in_end = CURRENT_DATE + 3 WHERE id = :t")
                .param("t", next).update();
        try {
            String body = "{\"studentCode\":\"SE190032\",\"termId\":\"%d\",\"items\":[\"Room key\"]}".formatted(next);
            String staff = bearer(mvc, STAFF_A);
            postJson("/check-in", staff, body).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CHECK_IN_BLOCKED"));
            release.releaseDue();
            assertThat(jdbc.sql("SELECT resident_at IS NULL FROM asg_allocation WHERE id = CAST(:a AS BIGINT)")
                    .param("a", renewal.allocationOf(32, next)).query(Boolean.class).single()).isTrue();
        } finally {
            jdbc.sql("UPDATE cfg_term SET check_in_start = DATE '2031-05-07', check_in_end = DATE '2031-05-10' WHERE id = :t")
                    .param("t", next).update();
        }
    }
}
