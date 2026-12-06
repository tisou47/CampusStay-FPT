package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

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
import vn.fpt.campusstay.service.assignment.NoCheckOutService;

/** A student who does not check out by their deadline (spec 2026-12-06 R2): TC-ASG-756…759, TC-BIL-639. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NoCheckOutIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    NoCheckOutService noCheckOut;

    StayFlow stay;
    RenewalFlow renewal;
    LocalDate checkOutBy;

    @BeforeEach
    void setUp() {
        ApplyFlow flow = new ApplyFlow(mvc, jdbc);
        stay = new StayFlow(mvc, jdbc, flow, flow.openTerm());
        renewal = new RenewalFlow(jdbc, stay);
        renewal.openNextTerm();
        renewal.reset();
        checkOutBy = jdbc.sql("SELECT check_out_by FROM cfg_term WHERE id = :t").param("t", stay.termId())
                .query(LocalDate.class).single();
    }

    private long allocationOf(int n) {
        return Long.parseLong(renewal.allocationOf(n, stay.termId()));
    }

    private String state(long allocation) {
        return jdbc.sql("SELECT status || ' ' || coalesce(end_reason, '-') FROM asg_allocation WHERE id = :a")
                .param("a", allocation).query(String.class).single();
    }

    private static Instant endOf(LocalDate day) {
        return day.atTime(LocalTime.of(23, 59)).atZone(TimeConfig.CAMPUS_ZONE).toInstant();
    }

    private Instant endedAt(long allocation) {
        return jdbc.sql("SELECT ended_at FROM asg_allocation WHERE id = :a").param("a", allocation)
                .query(java.sql.Timestamp.class).single().toInstant();
    }

    /** TC-ASG-756: a leaver who did not check out leaves at 23:59 of the check-out deadline. */
    @Test
    void leaverEndedAtTheDeadline() {
        renewal.resident(1, "A-101", "A");
        long allocation = allocationOf(1);
        noCheckOut.endDue(checkOutBy.plusDays(1));

        assertThat(state(allocation)).isEqualTo("ENDED NO_CHECK_OUT");
        assertThat(endedAt(allocation)).isEqualTo(endOf(checkOutBy));
    }

    /** TC-ASG-757: a continuing resident (a next-Term Allocation) is not ended by the job. */
    @Test
    void continuingResidentNotEnded() {
        renewal.resident(2, "A-102", "A");
        long allocation = allocationOf(2);
        jdbc.sql("""
                INSERT INTO asg_allocation (term_id, student_id, bed_id, source, renewal, allocated_at)
                SELECT :next, a.student_id, a.bed_id, 'RENEWAL', 'CONTINUING', now() FROM asg_allocation a WHERE a.id = :a
                """).param("next", renewal.nextTermId()).param("a", allocation).update();
        noCheckOut.endDue(checkOutBy.plusDays(1));

        assertThat(state(allocation)).isEqualTo("ACTIVE -");
    }

    /** TC-ASG-758: a terminated student who did not check out leaves at 23:59 of the move-out day. */
    @Test
    void terminationEndedAtMoveOut() {
        renewal.resident(3, "A-103", "A");
        long allocation = allocationOf(3);
        LocalDate moveOut = checkOutBy.minusDays(10);
        jdbc.sql("""
                INSERT INTO asg_termination (allocation_id, term_id, student_id, reason, note, started_at, move_out_by)
                SELECT id, term_id, student_id, 'MANAGER', 'Test', now(), :day FROM asg_allocation WHERE id = :a
                """).param("a", allocation).param("day", moveOut).update();

        noCheckOut.endDue(moveOut.plusDays(1)); // before the Term's check-out deadline

        assertThat(state(allocation)).isEqualTo("ENDED NO_CHECK_OUT");
        assertThat(endedAt(allocation)).isEqualTo(endOf(moveOut));
    }

    /** TC-ASG-759: a deadline of today has not passed yet. */
    @Test
    void deadlineTodayEndsNothing() {
        renewal.resident(4, "A-104", "A");
        long allocation = allocationOf(4);
        noCheckOut.endDue(checkOutBy);

        assertThat(state(allocation)).isEqualTo("ACTIVE -");
    }
}
