package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.bearer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import vn.fpt.campusstay.service.assignment.RenewalService;

/** Debt before the next-Term fees (spec 2026-12-06 R10): Managers see, remind and may release debtors. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DebtIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RenewalService renewals;

    StayFlow stay;
    RenewalFlow renewal;
    long next;

    @BeforeEach
    void setUp() {
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        stay = new StayFlow(mvc, jdbc, flow, flow.openTerm());
        renewal = new RenewalFlow(jdbc, stay);
        next = renewal.openNextTerm();
        renewal.reset();
    }

    @AfterEach
    void defaults() {
        debt(1, 14);
    }

    private void debt(int payByMonths, int markDays) {
        jdbc.sql("UPDATE cfg_parameter SET value = :v WHERE key = 'debt.pay_by_months'")
                .param("v", String.valueOf(payByMonths)).update();
        jdbc.sql("UPDATE cfg_parameter SET value = :v WHERE key = 'debt.mark_days'")
                .param("v", String.valueOf(markDays)).update();
    }

    private ResultActions preview(String manager) throws Exception {
        return mvc.perform(get("/next-term-fees").param("termId", String.valueOf(next))
                .header(HttpHeaders.AUTHORIZATION, manager));
    }

    private ResultActions act(String manager, String allocation, String action) throws Exception {
        return mvc.perform(post("/next-term-fees/debtors/" + allocation + "/" + action)
                .header(HttpHeaders.AUTHORIZATION, manager));
    }

    private long notifications(int n, String key) {
        return jdbc.sql("""
                SELECT count(*) FROM ntf_notification n JOIN auth_user u ON u.id = n.user_id
                WHERE u.email = :e AND n.event_key = :k
                """).param("e", StayFlow.student(n)).param("k", key).query(Long.class).single();
    }

    /**
     * TC-ASG-787: a continuing resident with an overdue Invoice is listed for Managers once the mark window opens
     * (pay-by date minus the mark days), not before.
     */
    @Test
    void debtorsAreListedOnceTheMarkWindowOpens() throws Exception {
        renewal.resident(3, "A-301", "A");
        renewal.resident(4, "A-304", "A");
        renewals.openDue();
        renewal.overdueUtility(3, 100_000);
        String manager = bearer(mvc, MANAGER_A);

        debt(0, 0);
        preview(manager).andExpect(status().isOk()).andExpect(jsonPath("$.debtors", empty()));

        debt(1, 400);
        preview(manager).andExpect(status().isOk())
                .andExpect(jsonPath("$.payBy").isString())
                .andExpect(jsonPath("$.debtors[*].studentCode", hasItem("SE190003")))
                .andExpect(jsonPath("$.debtors[?(@.studentCode == 'SE190004')]", empty()));
    }

    /** TC-ASG-788: a Manager reminds a debtor (a DEBT_REMINDER notification); a student who owes nothing: 409. */
    @Test
    void managerRemindsADebtor() throws Exception {
        renewal.resident(5, "A-302", "A");
        renewal.resident(6, "A-305", "A");
        renewals.openDue();
        renewal.overdueUtility(5, 100_000);
        String manager = bearer(mvc, MANAGER_A);

        act(manager, renewal.allocationOf(5, next), "remind").andExpect(status().isNoContent());
        assertThat(notifications(5, "DEBT_REMINDER")).isOne();
        act(manager, renewal.allocationOf(6, next), "remind").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_A_DEBTOR"));
    }

    /**
     * TC-ASG-789: past the pay-by date a Manager ends a debtor's next-Term stay (reason DEBT), not before; the bulk
     * issue then gives them no fee.
     */
    @Test
    void managerEndsADebtorsNextTermStayAfterThePayByDate() throws Exception {
        renewal.resident(7, "A-303", "A");
        renewals.openDue();
        renewal.overdueUtility(7, 100_000);
        String manager = bearer(mvc, MANAGER_A);
        String allocation = renewal.allocationOf(7, next);

        debt(0, 400);
        act(manager, allocation, "end").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BEFORE_PAY_BY"));

        debt(24, 400);
        act(manager, allocation, "end").andExpect(status().isNoContent());
        assertThat(jdbc.sql("SELECT status || ':' || end_reason FROM asg_allocation WHERE id = CAST(:a AS BIGINT)")
                .param("a", allocation).query(String.class).single()).isEqualTo("CANCELLED:DEBT");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM bil_invoice WHERE allocation_id = CAST(:a AS BIGINT) AND type = 'TERM_FEE'
                  AND status <> 'VOID'
                """).param("a", allocation).query(Long.class).single()).isZero();
    }

    /** A paid next-Term fee of the student's next-Term Allocation. */
    private String paidFee(String allocation) {
        return jdbc.sql("""
                INSERT INTO bil_invoice (code, term_id, student_id, allocation_id, building_id, type, title, amount,
                                         utility_deposit, status, transfer_content, due_at, paid_at, payment_method,
                                         student_name, student_code, gender)
                SELECT 'INV-TF-' || a.id, a.term_id, a.student_id, a.id, r.building_id, 'TERM_FEE', 'Next-Term fee',
                       3000000, 0, 'PAID', 'CSTAYTF' || a.id, now() + interval '2 days', now(), 'MANUAL',
                       u.display_name, s.student_code, s.gender
                FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id JOIN auth_student s ON s.user_id = u.id
                JOIN inv_bed b ON b.id = a.bed_id JOIN inv_room r ON r.id = b.room_id
                WHERE a.id = CAST(:a AS BIGINT) RETURNING id::text
                """).param("a", allocation).query(String.class).single();
    }

    /** TC-ASG-791: ending a debtor's next-Term stay refunds a next-Term fee they already paid. */
    @Test
    void endingForDebtRefundsAPaidFee() throws Exception {
        renewal.resident(8, "A-306", "A");
        renewals.openDue();
        renewal.overdueUtility(8, 100_000);
        String manager = bearer(mvc, MANAGER_A);
        String allocation = renewal.allocationOf(8, next);
        String fee = paidFee(allocation);

        debt(24, 400);
        act(manager, allocation, "end").andExpect(status().isNoContent());
        assertThat(jdbc.sql("SELECT count(*) FROM bil_refund WHERE invoice_id = CAST(:i AS BIGINT) AND amount > 0")
                .param("i", fee).query(Long.class).single()).isOne();
    }

    /**
     * TC-ASG-792: a payment claim waiting for a Manager stops the ending (409 CLAIM_WAITING); a next-Term Bed the
     * student already lives in cannot be ended (404).
     */
    @Test
    void endingWaitsForAClaimAndSkipsResidents() throws Exception {
        renewal.resident(9, "A-308", "A");
        renewals.openDue();
        renewal.overdueUtility(9, 100_000);
        String manager = bearer(mvc, MANAGER_A);
        String allocation = renewal.allocationOf(9, next);
        jdbc.sql("""
                INSERT INTO bil_payment_claim (invoice_id, student_id, claimed_at, claimed_by, time_left_seconds)
                SELECT i.id, i.student_id, now(), i.student_id, 0 FROM bil_invoice i
                WHERE i.code = 'INV-TU-' || (SELECT a.id FROM asg_allocation a WHERE a.student_id = i.student_id
                                              AND a.term_id = i.term_id AND a.status = 'ACTIVE')
                  AND i.student_id = (SELECT student_id FROM asg_allocation WHERE id = CAST(:a AS BIGINT))
                """).param("a", allocation).update();
        jdbc.sql("""
                UPDATE bil_invoice SET status = 'AWAITING_CONFIRMATION'
                WHERE id = (SELECT invoice_id FROM bil_payment_claim WHERE status = 'CLAIMED'
                            AND student_id = (SELECT student_id FROM asg_allocation WHERE id = CAST(:a AS BIGINT)))
                """).param("a", allocation).update();

        debt(24, 400);
        act(manager, allocation, "end").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CLAIM_WAITING"));

        jdbc.sql("UPDATE asg_allocation SET resident_at = now() WHERE id = CAST(:a AS BIGINT)").param("a", allocation)
                .update();
        act(manager, allocation, "end").andExpect(status().isNotFound());
    }
}
