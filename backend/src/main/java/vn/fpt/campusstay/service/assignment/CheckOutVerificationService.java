package vn.fpt.campusstay.service.assignment;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;

/**
 * Staff check the students' own check-out reports (spec 2026-12-06 R5, R6): a report may be flagged until its refund
 * would be released; a flagged report holds its refund until Staff verify it, within
 * {@code checkout.verify_limit_days}.
 */
@Service
public class CheckOutVerificationService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final CheckOutChargeStore store;
    private final JdbcRefundHolds holds;
    private final AuditLog audit;
    private final Clock clock;

    CheckOutVerificationService(JdbcClient jdbc, CurrentUser currentUser, CheckOutChargeStore store,
            JdbcRefundHolds holds, AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.store = store;
        this.holds = holds;
        this.audit = audit;
        this.clock = clock;
    }

    /** Flags a completed check-out report for verification; the student sees the note. */
    @Transactional
    public void flag(String allocationId, String note) {
        AuthenticatedUser me = currentUser.require(Permission.DESK);
        CheckOutChargeStore.Target t = store.target(allocationId, true);
        if (!"COMPLETED".equals(t.status())) {
            throw ApiException.conflict("NOT_CHECKED_OUT", "This student has not checked out yet.");
        }
        boolean flagged = jdbc.sql("SELECT flagged_at IS NOT NULL FROM asg_check_out WHERE allocation_id = :a")
                .param("a", t.allocationId()).query(Boolean.class).single();
        if (flagged) {
            throw ApiException.conflict("ALREADY_FLAGGED", "This report is already flagged.");
        }
        LocalDate today = LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE));
        holds.releaseDayUnflagged(t.allocationId()).filter(day -> !today.isBefore(day)).ifPresent(day -> {
            throw ApiException.conflict("FLAG_WINDOW_CLOSED",
                    "This report could be flagged until " + DAY.format(day.minusDays(1)) + ".");
        });
        String text = note.trim();
        jdbc.sql("""
                UPDATE asg_check_out SET flagged_at = :now, flagged_by = :by, flag_note = :note, version = version + 1
                WHERE allocation_id = :a
                """).param("now", Timestamp.from(Instant.now(clock))).param("by", me.userId()).param("note", text)
                .param("a", t.allocationId()).update();
        audit.record("CHECK_OUT_FLAGGED", AuditLog.Tone.WARNING, "Allocation", t.allocationId(),
                "Room " + t.roomCode() + " · Bed " + t.bedLabel(), Map.of("note", text));
    }
}
