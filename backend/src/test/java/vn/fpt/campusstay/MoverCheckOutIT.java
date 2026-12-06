package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;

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
import org.springframework.transaction.support.TransactionTemplate;

import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.service.assignment.NoCheckOutService;
import vn.fpt.campusstay.service.billing.Billing;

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

    @Autowired
    TransactionTemplate tx;

    @Autowired
    org.springframework.context.ApplicationContext context;

    @Autowired
    Billing billing;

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

    private void damagedShared(long allocation, String room) {
        jdbc.sql("""
                INSERT INTO asg_furniture_report (allocation_id, furniture_item_id, condition, note, updated_at)
                VALUES (:a, :i, 'DAMAGED', 'Broken', now())
                """).param("a", allocation).param("i", sharedItem(room)).update();
    }

    /**
     * TC-ASG-775: a terminated student with a next-Term Bed in another Room is not a mover: the check-out cancels
     * that Bed and settles the Utility Deposit.
     */
    @Test
    void terminatedStudentIsNotAMover() throws Exception {
        String auth = flow.resident(8, "A-108");
        flow.depositPaid(8, "INV-MOV-775");
        long old = flow.allocationOf(8);
        long next = nextTermBed(8, "A-206", "A");
        jdbc.sql("""
                INSERT INTO asg_termination (allocation_id, term_id, student_id, reason, note, started_at, move_out_by)
                SELECT id, term_id, student_id, 'MANAGER', 'Rules broken', now(), CURRENT_DATE + 3 FROM asg_allocation WHERE id = :a
                """).param("a", old).update();

        flow.submit(auth, 1050, 42).andExpect(status().isOk());

        assertThat(movedTo(old)).isNull();
        assertThat(state(next)).startsWith("CANCELLED");
    }

    /**
     * TC-ASG-776: a mover's next-Term Bed cancelled after the check-out: the old stay becomes one without a check-out
     * (settled at the close) and the Stay ends.
     */
    @Test
    void cancelledMoveSettlesTheOldStay() throws Exception {
        String auth = flow.resident(9, "A-109");
        long old = flow.allocationOf(9);
        long next = nextTermBed(9, "A-207", "A");
        flow.submit(auth, 1050, 42).andExpect(status().isOk());
        long student = jdbc.sql("SELECT student_id FROM asg_allocation WHERE id = :a").param("a", old)
                .query(Long.class).single();
        // Stays.cancel is ASG-internal: called as the not-enrolled reconciliation and the M7 job do.
        Object stays = context.getBean("jdbcStays");
        java.lang.reflect.Method cancel = stays.getClass().getDeclaredMethod("cancel", long.class, String.class);
        cancel.setAccessible(true);
        tx.executeWithoutResult(t -> {
            try {
                cancel.invoke(stays, next, "NOT_ENROLLED");
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });

        assertThat(state(next)).startsWith("CANCELLED");
        assertThat(state(old)).isEqualTo("ENDED NO_CHECK_OUT");
        assertThat(movedTo(old)).isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM asg_stay WHERE student_id = :s AND status = 'ACTIVE'")
                .param("s", student).query(Long.class).single()).isZero();
    }

    /**
     * TC-BIL-645: a mover's correction with less damage voids the unpaid damage Invoice and issues the rest: no cash
     * refund of an unpaid charge.
     */
    @Test
    void moverCorrectionOffsetsTheUnpaidInvoice() throws Exception {
        String auth = flow.resident(10, "A-110");
        long old = flow.allocationOf(10);
        nextTermBed(10, "A-208", "A");
        damagedShared(old, "A-110");
        flow.submit(auth, 1050, 42).andExpect(status().isOk());
        long damage = jdbc.sql("SELECT damage_charge FROM asg_check_out WHERE allocation_id = :a").param("a", old)
                .query(Long.class).single();
        record A(long term, long student, long bed) {
        }
        A a = jdbc.sql("SELECT term_id, student_id, bed_id FROM asg_allocation WHERE id = :a").param("a", old)
                .query((rs, i) -> new A(rs.getLong(1), rs.getLong(2), rs.getLong(3))).single();
        long[] room = jdbc.sql("""
                SELECT r.id, f.building_id FROM inv_bed b JOIN inv_room r ON r.id = b.room_id
                JOIN inv_floor f ON f.id = r.floor_id WHERE b.id = :b
                """).param("b", a.bed()).query((rs, i) -> new long[] {rs.getLong(1), rs.getLong(2)}).single();

        tx.executeWithoutResult(t -> billing.correctCheckOut(new Billing.SettlementRequest(a.term(), a.student(), old,
                List.of(old), room[0], "A-110", room[1], null, null, -damage / 2, true), a.student()));

        assertThat(jdbc.sql("""
                SELECT status || ' ' || amount FROM bil_invoice WHERE allocation_id = :a AND type = 'DAMAGE' ORDER BY id
                """).param("a", old).query(String.class).list())
                .containsExactly("VOID " + damage, "UNPAID " + (damage - damage / 2));
        assertThat(jdbc.sql("SELECT count(*) FROM bil_refund WHERE source_id = :a").param("a", old)
                .query(Long.class).single()).isZero();
    }

    /**
     * TC-ASG-777: a mover resident in both Rooms on the release day checks out of the old Room, not the new one.
     */
    @Test
    void moverResidentInBothRoomsChecksOutOfTheOld() throws Exception {
        String auth = flow.resident(11, "A-301");
        long old = flow.allocationOf(11);
        long next = nextTermBed(11, "A-401", "A");
        jdbc.sql("UPDATE asg_allocation SET resident_at = now() WHERE id = :a").param("a", next).update();

        flow.submit(auth, 1050, 42).andExpect(status().isOk());

        assertThat(state(old)).isEqualTo("ENDED CHECK_OUT");
        assertThat(state(next)).isEqualTo("ACTIVE -");
    }

    /** TC-ASG-778: a mover who did not check out stays on the Turnover list as a mover. */
    @Test
    void turnoverKeepsAMoverWithoutCheckOut() throws Exception {
        flow.resident(12, "A-302");
        long old = flow.allocationOf(12);
        long next = nextTermBed(12, "A-402", "A");
        jdbc.sql("""
                UPDATE asg_allocation SET status = 'ENDED', end_reason = 'NO_CHECK_OUT', moved_to = :next,
                       ended_at = now() WHERE id = :a
                """).param("next", next).param("a", old).update();
        jdbc.sql("INSERT INTO asg_renewal (term_id, previous_term_id, opened_at) VALUES (:t, :p, now()) ON CONFLICT DO NOTHING")
                .param("t", flow.renewal.nextTermId()).param("p", flow.stay.termId()).update();

        mvc.perform(get("/turnover").param("termId", String.valueOf(flow.renewal.nextTermId()))
                .header(HttpHeaders.AUTHORIZATION, TestAuth.bearer(mvc, TestAuth.STAFF_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.movers[?(@.from =~ /A-302.*/)].moved",
                        org.hamcrest.Matchers.contains(true)));
    }
}
