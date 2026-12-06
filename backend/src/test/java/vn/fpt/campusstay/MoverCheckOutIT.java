package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import vn.fpt.campusstay.config.TimeConfig;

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
}
