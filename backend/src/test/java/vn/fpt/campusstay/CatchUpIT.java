package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.ADMIN;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import vn.fpt.campusstay.config.DemoClock;

/**
 * A long jump of the demo clock catches the jobs up day by day (spec "demo clock" §5.3, anti-goal A4), so what
 * depends on the day a job first noticed something keeps its real dates:
 * <ul>
 * <li>{@code asg.renewal}, {@code req.swap-expiry}, {@code app.expiry}, {@code asg.forfeit}, {@code asg.release},
 * {@code req.escalation}, {@code mnt.inspection}, {@code bil.meter-reminder}, {@code bil.refund-account-retention}:
 * act on everything already due, so one run would do;</li>
 * <li>{@code bil.overdue} (Utility debt): one step per run, and the final warning's termination day counts from the
 * day it is issued, so it needs a run per day;</li>
 * <li>{@code bil.payment-reminder}: sends a reminder only while the Invoice is not yet due, so a jump past the due day
 * would skip it without the days in between;</li>
 * <li>{@code auth.schedule-reminder}: on a given weekday and hour only.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@TestPropertySource(properties = "campusstay.demo.tools=true")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CatchUpIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DemoClock demoClock;

    ApplyFlow flow;
    StayFlow stay;
    long term;

    @BeforeEach
    void setUp() {
        flow = new ApplyFlow(mvc, jdbc);
        term = flow.openTerm();
        stay = new StayFlow(mvc, jdbc, flow, term);
    }

    @AfterEach
    void backToRealTime() {
        jdbc.sql("UPDATE sys_demo_clock SET offset_seconds = 0").update();
        demoClock.apply(Duration.ZERO);
    }

    /** TC-CFG-613: two overdue Utility months, one jump of 30 days: warnings, then the termination on its day. */
    @Test
    void debtReachesTerminationInOneCatchUp() throws Exception {
        stay.livesIn(23, "A-110", "C", true);
        invoice(23, "B", "BALANCE", 8_000_000, 600_000, "PAID", "-1 day");
        invoice(23, "U", "UTILITY", 200_000, 0, "OVERDUE", "-40 days");
        invoice(23, "V", "UTILITY", 200_000, 0, "OVERDUE", "-10 days");
        jumpToRegistrationClose();
        assertThat(jdbc.sql("""
                SELECT count(*) FROM bil_utility_warning w JOIN auth_user u ON u.id = w.student_id
                WHERE u.email = :e AND w.closed_reason = 'TERMINATED'
                """).param("e", StayFlow.student(23)).query(Long.class).single()).isPositive();
    }

    /** TC-CFG-614: a Balance due in 20 days, one jump of 30 days: both reminders were sent on their days. */
    @Test
    void remindersFireOnTheirDaysAcrossALongJump() throws Exception {
        stay.livesIn(24, "A-110", "D", true);
        String code = invoice(24, "B", "BALANCE", 8_000_000, 600_000, "UNPAID", "20 days");
        jumpToRegistrationClose();
        assertThat(jdbc.sql("SELECT reminders_sent FROM bil_invoice WHERE code = :c").param("c", code)
                .query(Integer.class).single()).isEqualTo(2);
    }

    private void jumpToRegistrationClose() throws Exception {
        mvc.perform(post("/admin/demo/clock").header(HttpHeaders.AUTHORIZATION, bearer(mvc, ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"" + term + ":registration_closes_at\",\"confirm\":\"TUA\"}"))
                .andExpect(status().isOk());
    }

    private String invoice(int n, String suffix, String type, long amount, long utilityDeposit, String status,
            String dueIn) {
        String code = "INV-TT31-" + suffix + n;
        jdbc.sql("""
                INSERT INTO bil_invoice (code, term_id, student_id, allocation_id, building_id, type, title, amount,
                                         utility_deposit, status, transfer_content, due_at, paid_at, payment_method,
                                         student_name, student_code, gender)
                SELECT :code, a.term_id, a.student_id, a.id, r.building_id, :type, :type, :amount, :deposit, :status,
                       'CSTAY' || :suffix || :n, now() + CAST(:due AS interval),
                       CASE WHEN :status = 'PAID' THEN now() END, CASE WHEN :status = 'PAID' THEN 'TRANSFER' END,
                       u.display_name, s.student_code, s.gender
                FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id JOIN auth_student s ON s.user_id = u.id
                JOIN inv_bed b ON b.id = a.bed_id JOIN inv_room r ON r.id = b.room_id
                WHERE u.email = :email AND a.status = 'ACTIVE'
                """).param("code", code).param("type", type).param("amount", amount).param("deposit", utilityDeposit)
                .param("status", status).param("suffix", suffix).param("n", n).param("due", dueIn)
                .param("email", StayFlow.student(n)).update();
        return code;
    }
}
