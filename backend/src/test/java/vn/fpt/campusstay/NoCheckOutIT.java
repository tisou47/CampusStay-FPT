package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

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

    /**
     * TC-BIL-639: the month covering the end of a stay without a check-out is closed: no Utility Invoice for them; their
     * share is kept, settled once and taken from the Utility Deposit (a CHECK_OUT refund of the rest).
     */
    @Test
    void closeSettlesAStayWithoutCheckOut() throws Exception {
        renewal.resident(5, "A-105", "A");
        long allocation = allocationOf(5);
        LocalDate monthStart = LocalDate.now(TimeConfig.CAMPUS_ZONE).withDayOfMonth(1);
        lastMonthClosed("A-105");
        depositPaid(allocation, "639");
        // Lived in the Room since the month started; the job ended the stay an hour ago (TC-ASG-756 covers the job).
        jdbc.sql("""
                UPDATE asg_allocation SET resident_at = CAST(:since AS timestamptz), allocated_at = CAST(:since AS timestamptz),
                       utility_from = CAST(:since AS timestamptz), status = 'ENDED', end_reason = 'NO_CHECK_OUT', ended_at = now() - interval '1 hour'
                WHERE id = :a
                """).param("since", monthStart.atStartOfDay(TimeConfig.CAMPUS_ZONE).toOffsetDateTime().toString())
                .param("a", allocation).update();

        closeCurrentMonth("A-105");

        assertThat(jdbc.sql("SELECT count(*) FROM bil_invoice WHERE allocation_id = :a AND type = 'UTILITY'")
                .param("a", allocation).query(Long.class).single()).isZero();
        long share = jdbc.sql("""
                SELECT amount FROM bil_deferred_utility WHERE allocation_id = :a AND settled_at IS NOT NULL
                """).param("a", allocation).query(Long.class).single();
        assertThat(share).isPositive();
        assertThat(jdbc.sql("SELECT amount FROM bil_refund WHERE source_type = 'CHECK_OUT' AND source_id = :a")
                .param("a", allocation).query(Long.class).single()).isEqualTo(600_000 - share);
    }

    /** Last month closed with a reading of {@code room} (1,000 kWh, 40 m³). */
    private void lastMonthClosed(String room) {
        LocalDate last = LocalDate.now(TimeConfig.CAMPUS_ZONE).withDayOfMonth(1).minusMonths(1);
        jdbc.sql("""
                INSERT INTO bil_meter_period (building_id, label, period_start, period_end, due_at, closed_at)
                SELECT id, :label, :start, :end, now(), now() FROM inv_building WHERE code = 'A'
                ON CONFLICT (building_id, period_start) DO NOTHING
                """).param("label", "%02d/%d".formatted(last.getMonthValue(), last.getYear())).param("start", last)
                .param("end", last.withDayOfMonth(last.lengthOfMonth())).update();
        jdbc.sql("""
                INSERT INTO bil_meter_reading (period_id, room_id, electricity_prev, electricity_curr, water_prev,
                                               water_curr, status)
                SELECT p.id, r.id, 900, 1000, 30, 40, 'CONFIRMED'
                FROM bil_meter_period p JOIN inv_building b ON b.id = p.building_id, inv_room r
                WHERE b.code = 'A' AND p.period_start = :start AND r.code = :room
                ON CONFLICT (period_id, room_id) DO NOTHING
                """).param("start", last).param("room", room).update();
    }

    /** A Utility Deposit of 600,000 VND paid with the Balance. */
    private void depositPaid(long allocation, String tag) {
        jdbc.sql("""
                INSERT INTO bil_invoice (code, term_id, student_id, allocation_id, building_id, type, title, amount,
                                         utility_deposit, status, transfer_content, due_at, paid_at, payment_method,
                                         student_name, student_code, gender)
                SELECT 'INV-NCO-' || :tag, a.term_id, a.student_id, a.id, r.building_id, 'BALANCE', 'Balance', 8000000,
                       600000, 'PAID', 'CSTAYNCO' || :tag, now(), now(), 'TRANSFER', u.display_name, s.student_code, s.gender
                FROM asg_allocation a JOIN auth_user u ON u.id = a.student_id JOIN auth_student s ON s.user_id = u.id
                JOIN inv_bed b ON b.id = a.bed_id JOIN inv_room r ON r.id = b.room_id WHERE a.id = :a
                """).param("a", allocation).param("tag", tag).update();
    }

    /** Closes this month in Block A ({@code room}, if any, used 100 kWh and 5 m³, the other Rooms nothing); reopens it first. */
    private void closeCurrentMonth(String room) throws Exception {
        String staff = TestAuth.bearer(mvc, "staff.a2@campusstay.test");
        String json = mvc.perform(get("/meter-periods").param("block", "A").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String period = JsonPath.read(json, "$.items[0].id");
        jdbc.sql("UPDATE bil_meter_period SET closed_at = NULL, closed_by = NULL WHERE id = :p")
                .param("p", Long.parseLong(period)).update();
        mvc.perform(get("/meter-periods/" + period + "/readings").param("pageSize", "100")
                .header(HttpHeaders.AUTHORIZATION, staff)).andExpect(status().isOk());
        if (room != null) {
            mvc.perform(put("/meter-periods/" + period + "/readings/" + room).header(HttpHeaders.AUTHORIZATION, staff)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"electricity\":1100,\"water\":45}"))
                    .andExpect(status().isNoContent());
        }
        jdbc.sql("""
                UPDATE bil_meter_reading SET electricity_curr = coalesce(electricity_prev, 0),
                       water_curr = coalesce(water_prev, 0), status = 'CONFIRMED'
                WHERE period_id = :p AND status NOT IN ('ENTERED', 'CONFIRMED')
                """).param("p", Long.parseLong(period)).update();
        jdbc.sql("UPDATE cfg_parameter SET value = 'true' WHERE key = 'utility.close_before_month_end'").update();
        try {
            mvc.perform(post("/meter-periods/" + period + "/close").header(HttpHeaders.AUTHORIZATION, staff))
                    .andExpect(status().isOk());
        } finally {
            jdbc.sql("UPDATE cfg_parameter SET value = 'false' WHERE key = 'utility.close_before_month_end'").update();
        }
    }

    /**
     * TC-BIL-640: a stay ended without a check-out in a month already closed (the job ran after that close; no resident left in it) is settled
     * by the next close, once: the whole Utility Deposit comes back when nothing is owed.
     */
    @Test
    void laterCloseSettlesAStayEndedInAClosedMonth() throws Exception {
        renewal.resident(6, "A-106", "A");
        long allocation = allocationOf(6);
        lastMonthClosed("A-106");
        depositPaid(allocation, "640");
        LocalDate monthStart = LocalDate.now(TimeConfig.CAMPUS_ZONE).withDayOfMonth(1);
        jdbc.sql("""
                UPDATE asg_allocation SET resident_at = CAST(:since AS timestamptz), allocated_at = CAST(:since AS timestamptz),
                       utility_from = CAST(:since AS timestamptz), status = 'ENDED', end_reason = 'NO_CHECK_OUT',
                       ended_at = CAST(:end AS timestamptz)
                WHERE id = :a
                """).param("since", monthStart.minusDays(10).atStartOfDay(TimeConfig.CAMPUS_ZONE).toOffsetDateTime().toString())
                .param("end", monthStart.minusDays(1).atTime(23, 59).atZone(TimeConfig.CAMPUS_ZONE).toOffsetDateTime().toString())
                .param("a", allocation).update();

        closeCurrentMonth(null);
        closeCurrentMonth(null); // closed again: settled once

        assertThat(jdbc.sql("SELECT amount FROM bil_refund WHERE source_type = 'CHECK_OUT' AND source_id = :a")
                .param("a", allocation).query(Long.class).list()).containsExactly(600_000L);
    }
}
