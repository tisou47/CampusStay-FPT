package vn.fpt.campusstay.service.assignment;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.audit.Actor;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.event.ResidentLeftRoom;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.setting.TermCatalog;

/**
 * A leaver or a terminated student who has not checked out by their deadline (spec 2026-12-06 R2): their Allocation
 * ends at 23:59 campus time of that day with {@code NO_CHECK_OUT}. Their Utility runs to that instant and is settled
 * by the monthly close. A continuing resident (a next-Term Bed in the same Room) is left alone; a mover (a next-Term Bed
 * in another Room) leaves the old Room the same way and keeps the next-Term Bed (spec R4).
 */
@Service
public class NoCheckOutService {

    private static final LocalTime END_OF_DAY = LocalTime.of(23, 59);

    private final JdbcClient jdbc;
    private final TermCatalog terms;
    private final Inventory inventory;
    private final JdbcStays stays;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    NoCheckOutService(JdbcClient jdbc, TermCatalog terms, Inventory inventory, JdbcStays stays, AuditLog audit,
            ApplicationEventPublisher events, Clock clock) {
        this.jdbc = jdbc;
        this.terms = terms;
        this.inventory = inventory;
        this.stays = stays;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
        this.nextBeds = new NextTermBeds(jdbc, inventory);
    }

    private final NextTermBeds nextBeds;

    private record Due(long id, long studentId, long bedId, LocalDate day, boolean terminated) {
    }

    /** Ends the Allocations whose deadline day is over. @return how many */
    @Transactional
    public int endDue() {
        return endDue(LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE)));
    }

    /** {@link #endDue()} as on {@code today} (tests: the test Terms lie years ahead). */
    @Transactional
    public int endDue(LocalDate today) {
        List<Due> due = new ArrayList<>(jdbc.sql("""
                SELECT a.id, a.student_id, a.bed_id, t.move_out_by AS day, true AS terminated
                FROM asg_termination t JOIN asg_allocation a ON a.id = t.allocation_id
                WHERE t.status IN ('NOTICE_SENT', 'OVERDUE') AND t.move_out_by < :today
                  AND a.status = 'ACTIVE' AND a.resident_at IS NOT NULL
                FOR UPDATE OF a SKIP LOCKED
                """).param("today", today).query(NoCheckOutService::due).list());
        for (TermCatalog.Renewal r : terms.renewals()) {
            if (r.previousCheckOutBy() == null || !r.previousCheckOutBy().isBefore(today)) {
                continue;
            }
            due.addAll(jdbc.sql("""
                    SELECT a.id, a.student_id, a.bed_id, CAST(:day AS date) AS day, false AS terminated
                    FROM asg_allocation a
                    WHERE a.term_id = :term AND a.status = 'ACTIVE' AND a.resident_at IS NOT NULL
                      AND NOT EXISTS (SELECT 1 FROM asg_termination t
                                      WHERE t.allocation_id = a.id AND t.status IN ('NOTICE_SENT', 'OVERDUE'))
                    FOR UPDATE OF a SKIP LOCKED
                    """).param("term", r.previousTermId()).param("day", r.previousCheckOutBy())
                    .query(NoCheckOutService::due).list());
        }
        Map<Long, Inventory.BedSlot> beds = inventory.beds(due.stream().map(Due::bedId).distinct().toList());
        int ended = 0;
        for (Due d : due) {
            Optional<NextTermBeds.Next> next = d.terminated() ? Optional.empty() : nextBeds.of(d.id());
            if (next.filter(NextTermBeds.Next::sameRoom).isPresent()) {
                continue; // continuing in the same Room
            }
            Long movedTo = next.map(NextTermBeds.Next::allocationId).orElse(null);
            Instant at = d.day().atTime(END_OF_DAY).atZone(TimeConfig.CAMPUS_ZONE).toInstant();
            int n = jdbc.sql("""
                    UPDATE asg_allocation SET status = 'ENDED', ended_at = :at, end_reason = 'NO_CHECK_OUT',
                           moved_to = :to, version = version + 1
                    WHERE id = :id AND status = 'ACTIVE'
                    """).param("at", Timestamp.from(at)).param("to", movedTo).param("id", d.id()).update();
            if (n == 0) {
                continue;
            }
            ended++;
            Inventory.BedSlot bed = beds.get(d.bedId());
            // A termination's door code already rotated when it became overdue (TerminationService.markOverdue);
            // MOVE_OUT is the door-code task reason for a resident who left without a check-out.
            if (bed != null && !d.terminated()) {
                events.publishEvent(new ResidentLeftRoom(bed.roomId(), "MOVE_OUT"));
            }
            if (movedTo == null) {
                stays.endIfLeft(d.studentId(), d.terminated());
            }
            audit.record(Actor.SYSTEM, "NO_CHECK_OUT", AuditLog.Tone.WARNING, "Allocation", d.id(),
                    bed == null ? null : "Room " + bed.roomCode() + " · Bed " + bed.bedLabel(),
                    Map.of("deadline", d.day().toString()));
        }
        return ended;
    }

    private static Due due(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new Due(rs.getLong("id"), rs.getLong("student_id"), rs.getLong("bed_id"),
                rs.getObject("day", LocalDate.class), rs.getBoolean("terminated"));
    }
}
