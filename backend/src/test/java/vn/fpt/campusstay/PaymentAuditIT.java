package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.MANAGER_B;
import static vn.fpt.campusstay.TestAuth.bearer;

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

import vn.fpt.campusstay.service.assignment.ForfeitService;
import vn.fpt.campusstay.service.assignment.RenewalService;

/**
 * Workflow audit of payments and forfeits (plan 2026-12-04, TC-BIL-623…627): edges no other test covers.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentAuditIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ForfeitService forfeits;

    @Autowired
    RenewalService renewals;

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

    private String invoiceStatus(String code) {
        return jdbc.sql("SELECT status FROM bil_invoice WHERE code = :c").param("c", code).query(String.class).single();
    }

    private String balanceOf(String applicationCode) {
        return jdbc.sql("""
                SELECT i.code FROM bil_invoice i JOIN app_application a ON a.id = i.application_id
                WHERE a.code = :app AND i.type = 'BALANCE'
                """).param("app", applicationCode).query(String.class).single();
    }

    private ResultActions confirmOne(String invoice, String manager, Long received) throws Exception {
        var request = multipart("/payments/" + invoice + "/confirm")
                .file(new MockMultipartFile("receipt", "r.png", "image/png", ApplyFlow.PNG))
                .header(HttpHeaders.AUTHORIZATION, manager);
        if (received != null) {
            request.param("received", String.valueOf(received));
        }
        return mvc.perform(request);
    }

    /** A resident of N with the next-Term fee issued. */
    private String residentWithFee(int n, String room) throws Exception {
        renewal.resident(n, room, "A", 2);
        renewals.openDue();
        String manager = bearer(mvc, MANAGER_A);
        renewal.milestone("requests_close_at", "-1 minute");
        renewals.closeDue();
        mvc.perform(multipart("/reconciliations")
                .file(new MockMultipartFile("file", "enrolled.csv", "text/csv",
                        RenewalFlow.enrolled("SE19%04d".formatted(n))))
                .param("termId", String.valueOf(next)).param("kind", "enrolled")
                .header(HttpHeaders.AUTHORIZATION, manager)).andExpect(status().isOk());
        postJson("/next-term-fees/issue", manager, "{\"termId\":\"%d\"}".formatted(next)).andExpect(status().isOk());
        return renewal.feeOf(n);
    }

    private void feeDuePassed(String fee) {
        jdbc.sql("UPDATE bil_invoice SET due_at = now() - interval '1 minute' WHERE code = :c").param("c", fee).update();
    }

    /** TC-BIL-623: a next-Term fee whose claim waits at its deadline (M7) is not cancelled. */
    @Test
    void termFeeClaimWaitingSurvivesM7() throws Exception {
        String fee = residentWithFee(41, "A-201");
        flow.claim(bearer(mvc, StayFlow.student(41)), fee).andExpect(status().isOk());
        feeDuePassed(fee);
        renewals.cancelUnpaidFees();
        assertThat(invoiceStatus(fee)).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(renewal.allocationOf(41, next)).isNotBlank();
    }

    /**
     * TC-BIL-624: a Utility debt already claimed as transferred does not block the next-Term fee (user decision
     * 04/12/2026, replaces R3), so a Manager slow to decide never costs the student the next-Term Bed at M7.
     */
    @Test
    void waitingDebtClaimDoesNotCostTheBedAtM7() throws Exception {
        String fee = residentWithFee(42, "A-202");
        renewal.overdueUtility(42, 250_000);
        String s = bearer(mvc, StayFlow.student(42));
        flow.claim(s, "INV-TU-" + renewal.allocationOf(42, stay.termId())).andExpect(status().isOk());
        flow.claim(s, fee).andExpect(status().isOk());
        feeDuePassed(fee);
        renewals.cancelUnpaidFees();
        assertThat(invoiceStatus(fee)).isEqualTo("AWAITING_CONFIRMATION");
    }

    /** TC-BIL-625: a Manager confirms a Balance just after its deadline, before the forfeit job: the Bed is kept. */
    @Test
    void balanceConfirmedAfterDeadlineIsNotForfeited() throws Exception {
        List<StayFlow.Applied> placed = stay.runRound1("2-bed", "Standard", 1);
        String balance = balanceOf(placed.get(0).applicationId());
        jdbc.sql("UPDATE bil_invoice SET due_at = now() - interval '1 minute' WHERE code = :c").param("c", balance)
                .update();
        confirmOne(balance, bearer(mvc, MANAGER_A), null).andExpect(status().is2xxSuccessful());
        forfeits.forfeitDue();
        assertThat(invoiceStatus(balance)).isEqualTo("PAID");
        assertThat(jdbc.sql("SELECT status FROM asg_allocation WHERE id = (SELECT allocation_id FROM bil_invoice "
                + "WHERE code = :c)").param("c", balance).query(String.class).single()).isEqualTo("ACTIVE");
    }

    /** TC-BIL-626: two Managers confirm and reject the same claim at once: exactly one decision is taken. */
    @Test
    void confirmAndRejectAtOnceDecideOnce() throws Exception {
        String auth = bearer(mvc, StayFlow.student(44));
        String deposit = flow.apply(auth, "4-bed", "Basic", null).depositInvoiceId();
        flow.claim(auth, deposit).andExpect(status().isOk());
        String a = bearer(mvc, MANAGER_A);
        String b = bearer(mvc, MANAGER_B);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Callable<String> confirm = () -> postJson("/payment-claims/confirm", a,
                "{\"invoiceIds\":[\"%s\"]}".formatted(deposit)).andReturn().getResponse().getContentAsString();
        Callable<String> reject = () -> postJson("/payment-claims/reject", b,
                "{\"invoiceIds\":[\"%s\"],\"reason\":\"Not found.\"}".formatted(deposit)).andReturn().getResponse()
                .getContentAsString();
        Future<String> c = pool.submit(confirm);
        Future<String> r = pool.submit(reject);
        int confirmed = JsonPath.read(c.get(), "$.confirmed");
        int rejected = JsonPath.read(r.get(), "$.rejected");
        pool.shutdown();
        assertThat(confirmed + rejected).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM bil_payment_claim c JOIN bil_invoice i ON i.id = c.invoice_id "
                + "WHERE i.code = :c AND c.status <> 'CLAIMED'").param("c", deposit).query(Long.class).single())
                .isEqualTo(1);
    }

    /** TC-BIL-627: the refund of an overpayment points to the payment it came from, like a returned transfer. */
    @Test
    void overpaymentRefundPointsToThePayment() throws Exception {
        String deposit = flow.apply(bearer(mvc, StayFlow.student(45)), "4-bed", "Basic", null).depositInvoiceId();
        long amount = jdbc.sql("SELECT amount FROM bil_invoice WHERE code = :c").param("c", deposit)
                .query(Long.class).single();
        confirmOne(deposit, bearer(mvc, MANAGER_A), amount + 50_000).andExpect(status().is2xxSuccessful());
        assertThat(jdbc.sql("""
                SELECT r.source_id = p.id FROM bil_refund r JOIN bil_invoice i ON i.student_id = r.student_id
                JOIN bil_payment p ON p.invoice_id = i.id
                WHERE i.code = :c AND r.amount = 50000
                """).param("c", deposit).query(Boolean.class).single()).isTrue();
    }

    /**
     * TC-BIL-628: with the bank simulator on ({@code payment.bank_simulator}, demo), "I have transferred" pays the
     * Invoice at once, as a bank notification would (SePay), audited by "Bank simulator"; off, the claim waits.
     */
    @Test
    void bankSimulatorPaysAtOnce() throws Exception {
        String auth = bearer(mvc, StayFlow.student(46));
        String deposit = flow.apply(auth, "4-bed", "Basic", null).depositInvoiceId();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                "/invoices/" + deposit + "/payment").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.bankSimulator")
                        .value(false));
        jdbc.sql("UPDATE cfg_parameter SET value = 'true' WHERE key = 'payment.bank_simulator'").update();
        try {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                    "/invoices/" + deposit + "/payment").header(HttpHeaders.AUTHORIZATION, auth))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                            .jsonPath("$.bankSimulator").value(true));
            flow.claim(auth, deposit).andExpect(status().isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status")
                            .value("Confirmed"));
            assertThat(invoiceStatus(deposit)).isEqualTo("PAID");
            assertThat(flow.statuses(auth)).containsExactly("Submitted");
            assertThat(jdbc.sql("""
                    SELECT actor_label FROM shared_audit_log WHERE action = 'PAYMENT_CONFIRMED' AND object_label = :c
                    """).param("c", deposit).query(String.class).single()).isEqualTo("Bank simulator");
        } finally {
            jdbc.sql("UPDATE cfg_parameter SET value = 'false' WHERE key = 'payment.bank_simulator'").update();
        }
    }
}
