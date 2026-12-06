package vn.fpt.campusstay.service.assignment;

import java.time.LocalDate;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.service.billing.RefundHolds;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.setting.TermCatalog;

/**
 * The release day of a check-out refund (spec 2026-12-06 R4): a stay a Manager ended, its check-out day +
 * {@code checkout.flag_days}; otherwise the next Term's check-in end, later when a newcomer of the Room was given a
 * late check-in. No next Term: not held.
 */
@Component
class JdbcRefundHolds implements RefundHolds {

    private final JdbcClient jdbc;
    private final TermCatalog terms;
    private final Parameters parameters;

    JdbcRefundHolds(JdbcClient jdbc, TermCatalog terms, Parameters parameters) {
        this.jdbc = jdbc;
        this.terms = terms;
        this.parameters = parameters;
    }

    @Override
    public Optional<LocalDate> releaseDay(long allocationId) {
        Optional<LocalDate> day = releaseDayUnflagged(allocationId);
        // A flagged report not yet verified holds the refund to the end of its verification limit (spec R4, R6).
        Optional<LocalDate> flag = jdbc.sql("""
                SELECT (flagged_at AT TIME ZONE :zone)::date FROM asg_check_out
                WHERE allocation_id = :a AND flagged_at IS NOT NULL AND verified_at IS NULL
                """).param("a", allocationId).param("zone", TimeConfig.CAMPUS_ZONE.getId())
                .query(LocalDate.class).optional()
                .map(d -> d.plusDays(parameters.intValue("checkout.verify_limit_days") + 1L));
        if (flag.isEmpty()) {
            return day;
        }
        return day.isPresent() && day.get().isAfter(flag.get()) ? day : flag;
    }

    /** The release day without an open flag: Staff may flag the report until then (spec R6). */
    Optional<LocalDate> releaseDayUnflagged(long allocationId) {
        record Stay(long termId, long bedId, LocalDate terminatedOut) {
        }
        Optional<Stay> stay = jdbc.sql("""
                SELECT a.term_id, a.bed_id,
                       coalesce((SELECT (c.completed_at AT TIME ZONE :zone)::date FROM asg_check_out c
                                 WHERE c.allocation_id = a.id AND c.status = 'COMPLETED'
                                   AND EXISTS (SELECT 1 FROM asg_termination t
                                               WHERE t.allocation_id = a.id AND t.status = 'CHECKED_OUT')),
                                -- A terminated student who never checked out (spec 2026-12-06 R2): from the day it ended.
                                CASE WHEN a.end_reason = 'NO_CHECK_OUT'
                                          AND EXISTS (SELECT 1 FROM asg_termination t WHERE t.allocation_id = a.id
                                                      AND t.status IN ('NOTICE_SENT', 'OVERDUE'))
                                     THEN (a.ended_at AT TIME ZONE :zone)::date END) AS terminated_out
                FROM asg_allocation a WHERE a.id = :a
                """).param("a", allocationId).param("zone", TimeConfig.CAMPUS_ZONE.getId())
                .query((rs, i) -> new Stay(rs.getLong("term_id"), rs.getLong("bed_id"),
                        rs.getObject("terminated_out", LocalDate.class)))
                .optional();
        if (stay.isEmpty()) {
            return Optional.empty();
        }
        Stay s = stay.get();
        if (s.terminatedOut() != null) {
            return Optional.of(s.terminatedOut().plusDays(parameters.intValue("checkout.flag_days")));
        }
        return terms.renewals().stream().filter(r -> r.previousTermId() == s.termId()).findFirst()
                .flatMap(r -> terms.findPublished(r.termId())).map(next -> {
                    LocalDate late = jdbc.sql("""
                            SELECT max(l.deadline) FROM asg_late_check_in l
                            JOIN asg_allocation a ON a.id = l.allocation_id JOIN inv_bed b ON b.id = a.bed_id
                            WHERE l.status = 'APPROVED' AND a.term_id = :next
                              AND b.room_id = (SELECT room_id FROM inv_bed WHERE id = :bed)
                            """).param("next", next.id()).param("bed", s.bedId())
                            .query(LocalDate.class).optional().orElse(null);
                    LocalDate end = next.checkInEnd();
                    // The day after the last day a newcomer may check in and report the Room.
                    LocalDate last = late != null && (end == null || late.isAfter(end)) ? late : end;
                    return last == null ? null : last.plusDays(1);
                });
    }
}
