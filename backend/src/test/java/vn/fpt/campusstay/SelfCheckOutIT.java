package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.bearer;

import java.time.LocalDate;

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

import vn.fpt.campusstay.config.TimeConfig;

/** The student checks out alone on the app (spec 2026-12-06 R1): TC-ASG-750…755. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SelfCheckOutIT {

    private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H',
            'D', 'R' };

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    StayFlow stay;
    RenewalFlow renewal;

    @BeforeEach
    void setUp() {
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        stay = new StayFlow(mvc, jdbc, flow, flow.openTerm());
        renewal = new RenewalFlow(jdbc, stay);
        renewal.openNextTerm();
        renewal.reset();
        // The window is open: the next Term's fees were due yesterday.
        renewal.milestone("fees_due_at", "-1 day");
        jdbc.sql("UPDATE cfg_parameter SET value = 'false' WHERE key = 'checkout.photos_required'").update();
    }

    /** A resident of {@code room} whose last month was closed at 1,000 kWh and 40 m³; their bearer. */
    private String resident(int n, String room) throws Exception {
        stay.livesIn(n, room, "A", true);
        LocalDate start = LocalDate.now(TimeConfig.CAMPUS_ZONE).withDayOfMonth(1).minusMonths(1);
        jdbc.sql("""
                INSERT INTO bil_meter_period (building_id, label, period_start, period_end, due_at, closed_at)
                SELECT id, :label, :start, :end, now(), now() FROM inv_building WHERE code = 'A'
                ON CONFLICT (building_id, period_start) DO NOTHING
                """).param("label", "%02d/%d".formatted(start.getMonthValue(), start.getYear())).param("start", start)
                .param("end", start.withDayOfMonth(start.lengthOfMonth())).update();
        jdbc.sql("""
                INSERT INTO bil_meter_reading (period_id, room_id, electricity_prev, electricity_curr, water_prev,
                                               water_curr, status)
                SELECT p.id, r.id, 900, 1000, 30, 40, 'CONFIRMED'
                FROM bil_meter_period p JOIN inv_building b ON b.id = p.building_id, inv_room r
                WHERE b.code = 'A' AND p.period_start = :start AND r.code = :room
                ON CONFLICT (period_id, room_id) DO NOTHING
                """).param("start", start).param("room", room).update();
        String auth = bearer(mvc, StayFlow.student(n));
        for (String meter : new String[] { "ELECTRICITY", "WATER" }) {
            mvc.perform(multipart("/students/me/check-out/meters/photos")
                    .file(new MockMultipartFile("photo", "meter.png", "image/png", PNG)).param("meter", meter)
                    .header(HttpHeaders.AUTHORIZATION, auth)).andExpect(status().isOk());
        }
        return auth;
    }

    private ResultActions submit(String auth, int electricity, int water) throws Exception {
        return mvc.perform(post("/students/me/check-out/submit").header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"electricity\":%d,\"water\":%d}".formatted(electricity, water)));
    }

    private long allocationOf(int n) {
        return jdbc.sql("""
                SELECT a.id FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id
                WHERE u.email = :e AND a.term_id = :t ORDER BY a.id DESC LIMIT 1
                """).param("e", StayFlow.student(n)).param("t", stay.termId()).query(Long.class).single();
    }

    private long completed(long allocation) {
        return jdbc.sql("SELECT count(*) FROM asg_check_out WHERE allocation_id = :a AND status = 'COMPLETED'")
                .param("a", allocation).query(Long.class).single();
    }

    /** TC-ASG-750: submitting the declaration with the readings checks the student out and settles at once. */
    @Test
    void submitChecksOutAndSettles() throws Exception {
        String auth = resident(1, "A-101");
        submit(auth, 1100, 45).andExpect(status().isOk());

        long allocation = allocationOf(1);
        assertThat(jdbc.sql("SELECT status || ' ' || end_reason FROM asg_allocation WHERE id = :a")
                .param("a", allocation).query(String.class).single()).isEqualTo("ENDED CHECK_OUT");
        assertThat(completed(allocation)).isOne();
        assertThat(jdbc.sql("SELECT utility_share FROM asg_check_out WHERE allocation_id = :a").param("a", allocation)
                .query(Long.class).single()).isPositive();
        assertThat(jdbc.sql("""
                SELECT (SELECT count(*) FROM bil_refund WHERE source_type = 'CHECK_OUT' AND source_id = :a)
                     + (SELECT count(*) FROM bil_invoice i JOIN auth_user u ON u.id = i.student_id
                        WHERE u.email = :e AND i.type = 'DAMAGE')
                """).param("a", allocation).param("e", StayFlow.student(1)).query(Long.class).single()).isPositive();
    }

    /**
     * TC-ASG-793: after the student checked out alone, Staff's page compares their reading with the reading before it
     * (not with the check-out's own meter cut) and shows the reading the final share starts from.
     */
    @Test
    void deskShowsTheReadingsBeforeTheCheckOut() throws Exception {
        String auth = resident(12, "A-202");
        submit(auth, 1100, 45).andExpect(status().isOk());

        mvc.perform(get("/check-out/" + allocationOf(12)).header(HttpHeaders.AUTHORIZATION, bearer(mvc, TestAuth.STAFF_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previousReading.electricity").value(1000))
                .andExpect(jsonPath("$.previousReading.water").value(40))
                .andExpect(jsonPath("$.settlement.shareFrom.electricity").value(1000))
                .andExpect(jsonPath("$.settlement.shareFrom.water").value(40));
    }

    /**
     * TC-ASG-794: once checked out, the student's room screens keep the Term they left while it runs (the stay end and
     * the check-out shown), not the Term open for registration.
     */
    @Test
    void checkedOutStudentKeepsTheTermTheyLeft() throws Exception {
        String auth = resident(13, "A-203");
        submit(auth, 1100, 45).andExpect(status().isOk());
        // As in production on 06/12/2026: the next Term is open for registration.
        java.util.Map<String, Object> window = jdbc.sql(
                "SELECT registration_opens_at AS o, registration_closes_at AS c FROM cfg_term WHERE id = :t")
                .param("t", renewal.nextTermId()).query().singleRow();
        jdbc.sql("""
                UPDATE cfg_term SET registration_opens_at = now() - interval '1 day',
                                    registration_closes_at = now() + interval '1 day' WHERE id = :t
                """).param("t", renewal.nextTermId()).update();
        try {
            mvc.perform(get("/students/me/allocation").header(HttpHeaders.AUTHORIZATION, auth))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.term.id").value(String.valueOf(stay.termId())))
                    .andExpect(jsonPath("$.allocation").doesNotExist());
        } finally {
            jdbc.sql("""
                    UPDATE cfg_term SET registration_opens_at = :o, registration_closes_at = :c WHERE id = :t
                    """).param("o", window.get("o")).param("c", window.get("c")).param("t", renewal.nextTermId())
                    .update();
        }
    }

    /**
     * TC-APP-051: Home says a checked-out student checked out of the Bed they left (not "under review" with no Room),
     * and stays on that Term so what they still owe for it shows.
     */
    @Test
    void homeSaysTheStudentCheckedOut() throws Exception {
        String auth = resident(14, "A-204");
        submit(auth, 1100, 45).andExpect(status().isOk());

        mvc.perform(get("/students/me/home").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.term.id").value(String.valueOf(stay.termId())))
                .andExpect(jsonPath("$.allocation.room").value("A-204"))
                .andExpect(jsonPath("$.checkedOutAt").isNotEmpty());
    }

    /** TC-ASG-795: My Room says a checked-out student left the Bed (not "no Room assigned yet"). */
    @Test
    void myRoomSaysTheStudentCheckedOut() throws Exception {
        String auth = resident(15, "A-205");
        submit(auth, 1100, 45).andExpect(status().isOk());

        mvc.perform(get("/students/me/allocation").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.term.id").value(String.valueOf(stay.termId())))
                .andExpect(jsonPath("$.allocation").doesNotExist())
                .andExpect(jsonPath("$.checkedOut.room").value("A-205"))
                .andExpect(jsonPath("$.checkedOut.at").isNotEmpty());
    }

    /** TC-ASG-751: a second submit (a double tap) settles nothing more. */
    @Test
    void secondSubmitIsRefused() throws Exception {
        String auth = resident(2, "A-102");
        submit(auth, 1100, 45).andExpect(status().isOk());
        int second = submit(auth, 1100, 45).andReturn().getResponse().getStatus();

        assertThat(second).isBetween(400, 499);
        assertThat(completed(allocationOf(2))).isOne();
    }

    /** TC-ASG-752: a student holding a Bed of the next Term moves or stays: they cannot check out alone. */
    @Test
    void nextTermBedHolderCannotSelfCheckOut() throws Exception {
        String auth = resident(3, "A-103");
        jdbc.sql("""
                INSERT INTO asg_allocation (term_id, student_id, bed_id, source, renewal, allocated_at)
                SELECT :next, a.student_id, a.bed_id, 'RENEWAL', 'CONTINUING', now()
                FROM asg_allocation a WHERE a.id = :a
                """).param("next", renewal.nextTermId()).param("a", allocationOf(3)).update();

        submit(auth, 1100, 45).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NEXT_TERM_BED_HELD"));
        assertThat(completed(allocationOf(3))).isZero();
    }

    /** TC-ASG-753: check-out opens when the next Term's fees are due; a termination may check out before. */
    @Test
    void notBeforeTheWindow() throws Exception {
        String auth = resident(4, "A-104");
        renewal.milestone("fees_due_at", "2 days");
        submit(auth, 1100, 45).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECK_OUT_NOT_OPEN"));

        jdbc.sql("""
                INSERT INTO asg_termination (allocation_id, term_id, student_id, reason, note, started_at, move_out_by)
                SELECT id, term_id, student_id, 'MANAGER', 'Test', now(), CURRENT_DATE + 7 FROM asg_allocation
                WHERE id = :a
                """).param("a", allocationOf(4)).update();
        submit(auth, 1100, 45).andExpect(status().isOk());
    }

    /** TC-ASG-754: a reading lower than the last closed monthly reading is refused. */
    @Test
    void readingBelowLastClosedIsRefused() throws Exception {
        String auth = resident(5, "A-105");
        submit(auth, 950, 45).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.electricity").exists());
        assertThat(completed(allocationOf(5))).isZero();
    }

    /** TC-ASG-755: the student's own item report sets the damage of the check-out. */
    @Test
    void conditionsComeFromTheStudentsReport() throws Exception {
        String auth = resident(6, "A-106");
        long allocation = allocationOf(6);
        int reported = jdbc.sql("""
                INSERT INTO asg_furniture_report (allocation_id, furniture_item_id, condition, note, updated_at)
                SELECT :a, i.id, 'DAMAGED', 'Broken leg', now()
                FROM inv_furniture_item i JOIN inv_room r ON r.id = i.room_id
                WHERE r.code = 'A-106' AND i.bed_id IS NULL AND i.status <> 'DISPOSED'
                ORDER BY i.id LIMIT 1
                """).param("a", allocation).update();
        assertThat(reported).as("a shared item of A-106").isOne();
        submit(auth, 1100, 45).andExpect(status().isOk());

        assertThat(jdbc.sql("SELECT damage_charge FROM asg_check_out WHERE allocation_id = :a")
                .param("a", allocation).query(Long.class).single()).isPositive();
    }

    private ResultActions approve(long refund) throws Exception {
        return mvc.perform(post("/refunds/" + refund + "/decision")
                .header(HttpHeaders.AUTHORIZATION, bearer(mvc, TestAuth.MANAGER_A))
                .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"Approved\"}"));
    }

    /** TC-BIL-637: a check-out refund is paid from the end of the next Term's check-in, not before. */
    @Test
    void checkOutRefundWaitsForTheCheckInEnd() throws Exception {
        String auth = resident(7, "A-107");
        jdbc.sql("""
                INSERT INTO bil_invoice (code, term_id, student_id, allocation_id, building_id, type, title, amount,
                                         utility_deposit, status, transfer_content, due_at, paid_at, payment_method,
                                         student_name, student_code, gender)
                SELECT 'INV-SCO-637', a.term_id, a.student_id, a.id, r.building_id, 'BALANCE', 'Balance', 8000000,
                       600000, 'PAID', 'CSTAYSCO637', now(), now(), 'TRANSFER', u.display_name, s.student_code,
                       s.gender
                FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id JOIN auth_student s ON s.user_id = u.id
                JOIN inv_bed b ON b.id = a.bed_id JOIN inv_room r ON r.id = b.room_id WHERE a.id = :a
                """).param("a", allocationOf(7)).update();
        submit(auth, 1000, 40).andExpect(status().isOk()); // nothing used: the Utility Deposit paid comes back
        long allocation = allocationOf(7);
        long refund = jdbc.sql("SELECT id FROM bil_refund WHERE source_type = 'CHECK_OUT' AND source_id = :a")
                .param("a", allocation).query(Long.class).single();

        approve(refund).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REFUND_ON_HOLD"));
        try {
            jdbc.sql("""
                    UPDATE cfg_term SET check_in_start = CURRENT_DATE - 2, check_in_end = CURRENT_DATE - 1
                    WHERE code = :c
                    """).param("c", RenewalFlow.NEXT_CODE).update();
            approve(refund).andExpect(status().is2xxSuccessful());
        } finally {
            jdbc.sql("UPDATE cfg_term SET check_in_end = DATE '2031-05-10' WHERE code = :c")
                    .param("c", RenewalFlow.NEXT_CODE).update();
        }
    }

    /** TC-BIL-638: refunds of other sources are not held. */
    @Test
    void otherRefundsAreNotHeld() throws Exception {
        stay.livesIn(8, "A-108", "A", true);
        long refund = jdbc.sql("""
                INSERT INTO bil_refund (term_id, student_id, building_id, source_type, source_id, reason, paid_amount,
                                        amount, status, student_name, student_code, gender)
                SELECT a.term_id, u.id, b.id, 'OTHER', a.id, 'Test refund', 100000, 100000, 'PENDING',
                       u.display_name, s.student_code, s.gender
                FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id JOIN auth_student s ON s.user_id = u.id,
                     inv_building b
                WHERE a.id = :a AND b.code = 'A'
                RETURNING id
                """).param("a", allocationOf(8)).query(Long.class).single();

        approve(refund).andExpect(status().is2xxSuccessful());
    }

    /** TC-ASG-760: a resident who also won a next-Term Bed by applying (no renewal) cannot check out alone either. */
    @Test
    void appliedNextTermBedHolderCannotSelfCheckOut() throws Exception {
        String auth = resident(9, "A-109");
        jdbc.sql("""
                INSERT INTO asg_allocation (term_id, student_id, bed_id, source, allocated_at)
                SELECT :next, a.student_id, a.bed_id, 'ROUND2', now() FROM asg_allocation a WHERE a.id = :a
                """).param("next", renewal.nextTermId()).param("a", allocationOf(9)).update();

        submit(auth, 1100, 45).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NEXT_TERM_BED_HELD"));
    }

    /** TC-ASG-761: with no next-Term fee deadline there is no check-out window yet. */
    @Test
    void noNextTermNoWindow() throws Exception {
        String auth = resident(10, "A-110");
        try {
            jdbc.sql("UPDATE cfg_term SET status = 'DRAFT' WHERE code = :c").param("c", RenewalFlow.NEXT_CODE).update();
            submit(auth, 1100, 45).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CHECK_OUT_NOT_OPEN"));
        } finally {
            jdbc.sql("UPDATE cfg_term SET status = 'PUBLISHED' WHERE code = :c").param("c", RenewalFlow.NEXT_CODE).update();
        }
    }

    /** TC-ASG-762: furniture Staff recorded before the student submits is kept, not replaced by their report. */
    @Test
    void staffRecordIsKept() throws Exception {
        String auth = resident(11, "A-201");
        long allocation = allocationOf(11);
        long item = jdbc.sql("""
                SELECT i.id FROM inv_furniture_item i JOIN inv_room r ON r.id = i.room_id
                WHERE r.code = 'A-201' AND i.bed_id IS NULL AND i.status <> 'DISPOSED' ORDER BY i.id LIMIT 1
                """).query(Long.class).single();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put("/check-outs/" + allocation + "/furniture").header(HttpHeaders.AUTHORIZATION, bearer(mvc, TestAuth.STAFF_A))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":[{\"itemId\":\"%d\",\"condition\":\"Damaged\",\"note\":\"Cracked\"}]}".formatted(item)))
                .andExpect(status().isOk());
        submit(auth, 1100, 45).andExpect(status().isOk());

        assertThat(jdbc.sql("SELECT damage_charge FROM asg_check_out WHERE allocation_id = :a")
                .param("a", allocation).query(Long.class).single()).isPositive();
    }
}
