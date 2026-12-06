package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.service.assignment.NoCheckOutService;

/**
 * A mover (next-Term Allocation in another Room) checks out of the old Room like a leaver, damage only, keeping the
 * Utility Deposit and the next-Term Bed (spec 2026-12-06 G4, R4): TC-ASG-771…, TC-BIL-643….
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MoverCheckOutIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    NoCheckOutService noCheckOut;

    SelfCheckOutFlow flow;

    @BeforeEach
    void setUp() {
        flow = new SelfCheckOutFlow(mvc, jdbc);
    }

    /** Gives student {@code n} a next-Term Allocation on {@code room} Bed {@code bed}; its id. */
    private long nextTermBed(int n, String room, String bed) {
        return jdbc.sql("""
                INSERT INTO asg_allocation (term_id, student_id, bed_id, source, renewal, allocated_at)
                SELECT :next, a.student_id, b.id, 'ROOM_CHANGE', 'CONTINUING', now()
                FROM asg_allocation a, inv_bed b JOIN inv_room r ON r.id = b.room_id
                WHERE a.id = :a AND r.code = :room AND b.label = :bed
                RETURNING id
                """).param("next", flow.renewal.nextTermId()).param("a", flow.allocationOf(n)).param("room", room)
                .param("bed", bed).query(Long.class).single();
    }

    private String state(long allocation) {
        return jdbc.sql("SELECT status || ' ' || coalesce(end_reason, '-') FROM asg_allocation WHERE id = :a")
                .param("a", allocation).query(String.class).single();
    }

    private Long movedTo(long allocation) {
        return jdbc.sql("SELECT moved_to FROM asg_allocation WHERE id = :a").param("a", allocation)
                .query(Long.class).optional().orElse(null);
    }

    private long sharedItem(String room) {
        return jdbc.sql("""
                SELECT i.id FROM inv_furniture_item i JOIN inv_room r ON r.id = i.room_id
                WHERE r.code = :room AND i.bed_id IS NULL AND i.status <> 'DISPOSED' ORDER BY i.id LIMIT 1
                """).param("room", room).query(Long.class).single();
    }

    /**
     * TC-ASG-771: a mover checks out of the old Room alone: the old Allocation ends (moved to the next-Term one, which
     * stays); no refund; a damaged item is one DAMAGE Invoice "Check-out damage".
     */
    @Test
    void moverChecksOutDamageOnly() throws Exception {
        String auth = flow.resident(1, "A-101");
        flow.depositPaid(1, "INV-MOV-771");
        long old = flow.allocationOf(1);
        long next = nextTermBed(1, "A-201", "A");
        jdbc.sql("""
                INSERT INTO asg_furniture_report (allocation_id, furniture_item_id, condition, note, updated_at)
                VALUES (:a, :i, 'DAMAGED', 'Broken', now())
                """).param("a", old).param("i", sharedItem("A-101")).update();

        flow.submit(auth, 1050, 42).andExpect(status().isOk());

        assertThat(state(old)).isEqualTo("ENDED CHECK_OUT");
        assertThat(movedTo(old)).isEqualTo(next);
        assertThat(state(next)).isEqualTo("ACTIVE -");
        assertThat(jdbc.sql("SELECT count(*) FROM bil_refund WHERE source_type = 'CHECK_OUT' AND source_id = :a")
                .param("a", old).query(Long.class).single()).isZero();
        long damage = jdbc.sql("SELECT damage_charge FROM asg_check_out WHERE allocation_id = :a").param("a", old)
                .query(Long.class).single();
        assertThat(damage).isPositive();
        assertThat(jdbc.sql("""
                SELECT amount FROM bil_invoice WHERE allocation_id = :a AND type = 'DAMAGE' AND title LIKE 'Check-out damage%'
                """).param("a", old).query(Long.class).list()).containsExactly(damage);
        assertThat(jdbc.sql("SELECT count(*) FROM bil_invoice WHERE allocation_id = :a AND status = 'VOID'")
                .param("a", old).query(Long.class).single()).isZero();
    }

    /** TC-ASG-772: a next-Term Bed in the same Room (another Bed) is continuing: no check-out alone. */
    @Test
    void sameRoomIsContinuing() throws Exception {
        String auth = flow.resident(2, "A-102");
        nextTermBed(2, "A-102", "B");

        flow.submit(auth, 1050, 42).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NEXT_TERM_BED_HELD"));
    }

    /** TC-BIL-643: a mover who checked out mid-month pays the old Room's share through the close (not settled). */
    @Test
    void closeBillsTheMoversOldRoom() throws Exception {
        String auth = flow.resident(3, "A-103");
        long old = flow.allocationOf(3);
        nextTermBed(3, "A-202", "A");
        LocalDate monthStart = LocalDate.now(TimeConfig.CAMPUS_ZONE).withDayOfMonth(1);
        jdbc.sql("""
                UPDATE asg_allocation SET resident_at = CAST(:since AS timestamptz),
                       allocated_at = CAST(:since AS timestamptz), utility_from = CAST(:since AS timestamptz)
                WHERE id = :a
                """).param("since", monthStart.atStartOfDay(TimeConfig.CAMPUS_ZONE).toOffsetDateTime().toString())
                .param("a", old).update();
        flow.submit(auth, 1050, 42).andExpect(status().isOk());

        flow.closeCurrentMonth("A-103");

        assertThat(jdbc.sql("SELECT count(*) FROM bil_invoice WHERE allocation_id = :a AND type = 'UTILITY'")
                .param("a", old).query(Long.class).single()).isOne();
    }

    /** TC-ASG-773: a mover who did not check out leaves the old Room at the deadline; the next-Term Bed stays. */
    @Test
    void moverWithoutCheckOutLeavesAtTheDeadline() throws Exception {
        flow.resident(4, "A-104");
        long old = flow.allocationOf(4);
        long next = nextTermBed(4, "A-203", "A");
        flow.resident(5, "A-105");
        long continuing = flow.allocationOf(5);
        nextTermBed(5, "A-105", "B");
        LocalDate checkOutBy = jdbc.sql("SELECT check_out_by FROM cfg_term WHERE id = :t")
                .param("t", flow.stay.termId()).query(LocalDate.class).single();

        noCheckOut.endDue(checkOutBy.plusDays(1));

        assertThat(state(old)).isEqualTo("ENDED NO_CHECK_OUT");
        assertThat(movedTo(old)).isEqualTo(next);
        assertThat(state(next)).isEqualTo("ACTIVE -");
        assertThat(state(continuing)).isEqualTo("ACTIVE -");
    }

    /** TC-BIL-644: the close bills a mover's no-check-out share as a UTILITY Invoice: nothing deferred or settled. */
    @Test
    void closeBillsAMoverWhoDidNotCheckOut() throws Exception {
        flow.resident(6, "A-106");
        long old = flow.allocationOf(6);
        long next = nextTermBed(6, "A-204", "A");
        LocalDate monthStart = LocalDate.now(TimeConfig.CAMPUS_ZONE).withDayOfMonth(1);
        jdbc.sql("""
                UPDATE asg_allocation SET resident_at = CAST(:since AS timestamptz),
                       allocated_at = CAST(:since AS timestamptz), utility_from = CAST(:since AS timestamptz),
                       status = 'ENDED', end_reason = 'NO_CHECK_OUT', moved_to = :next,
                       ended_at = now() - interval '1 hour'
                WHERE id = :a
                """).param("since", monthStart.atStartOfDay(TimeConfig.CAMPUS_ZONE).toOffsetDateTime().toString())
                .param("next", next).param("a", old).update();

        flow.closeCurrentMonth("A-106");

        assertThat(jdbc.sql("SELECT count(*) FROM bil_invoice WHERE allocation_id = :a AND type = 'UTILITY'")
                .param("a", old).query(Long.class).single()).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM bil_deferred_utility WHERE allocation_id = :a").param("a", old)
                .query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM bil_no_check_out_settlement WHERE allocation_id = :a")
                .param("a", old).query(Long.class).single()).isZero();
    }

    /** TC-ASG-774: a mover's My Room says they move: nextTerm.moving with the check-out deadline. */
    @Test
    void myRoomSaysTheyMove() throws Exception {
        String auth = flow.resident(7, "A-107");
        nextTermBed(7, "A-205", "A");
        // The requests window of the next Term opened (as RenewalService does at M2).
        jdbc.sql("INSERT INTO asg_renewal (term_id, previous_term_id, opened_at) VALUES (:t, :p, now()) ON CONFLICT DO NOTHING")
                .param("t", flow.renewal.nextTermId()).param("p", flow.stay.termId()).update();

        mvc.perform(get("/students/me/allocation").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextTerm.moving").value(true))
                .andExpect(jsonPath("$.nextTerm.room").value("A-205"))
                .andExpect(jsonPath("$.nextTerm.checkOutBy").exists());
    }
}
