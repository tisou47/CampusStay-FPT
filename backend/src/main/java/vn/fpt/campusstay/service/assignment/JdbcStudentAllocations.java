package vn.fpt.campusstay.service.assignment;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.service.application.StudentAllocations;
import vn.fpt.campusstay.service.inventory.Inventory;

/** Implements Applications's {@link StudentAllocations} port from the active Allocation of an Application. */
@Component
@Transactional(readOnly = true)
class JdbcStudentAllocations implements StudentAllocations {

    private record Row(long id, long bedId, Instant allocatedAt, Instant residentAt) {
    }

    private final JdbcClient jdbc;
    private final Inventory inventory;

    JdbcStudentAllocations(JdbcClient jdbc, Inventory inventory) {
        this.jdbc = jdbc;
        this.inventory = inventory;
    }

    @Override
    public Optional<Placement> ofApplication(long applicationId) {
        return toPlacement(jdbc.sql("""
                SELECT id, bed_id, allocated_at, resident_at FROM asg_allocation
                WHERE application_id = :app AND status = 'ACTIVE' ORDER BY id DESC LIMIT 1
                """).param("app", applicationId)
                .query((rs, i) -> new Row(rs.getLong("id"), rs.getLong("bed_id"), instant(rs.getTimestamp("allocated_at")),
                        instant(rs.getTimestamp("resident_at"))))
                .optional());
    }

    @Override
    public Optional<Placement> ofStudent(long studentId, long termId) {
        return toPlacement(jdbc.sql("""
                SELECT id, bed_id, allocated_at, resident_at FROM asg_allocation
                WHERE student_id = :student AND term_id = :term AND status = 'ACTIVE'
                ORDER BY id DESC LIMIT 1
                """).param("student", studentId).param("term", termId)
                .query((rs, i) -> new Row(rs.getLong("id"), rs.getLong("bed_id"), instant(rs.getTimestamp("allocated_at")),
                        instant(rs.getTimestamp("resident_at"))))
                .optional());
    }

    @Override
    public Optional<CheckedOut> checkedOutOf(long studentId, long termId) {
        record Ended(Row row, Instant at) {
        }
        return jdbc.sql("""
                SELECT id, bed_id, allocated_at, resident_at, ended_at FROM asg_allocation a
                WHERE student_id = :student AND term_id = :term AND status = 'ENDED' AND end_reason = 'CHECK_OUT'
                  AND NOT EXISTS (SELECT 1 FROM asg_allocation b WHERE b.student_id = a.student_id
                                  AND b.term_id = a.term_id AND b.status = 'ACTIVE')
                ORDER BY ended_at DESC NULLS LAST, id DESC LIMIT 1
                """).param("student", studentId).param("term", termId)
                .query((rs, i) -> new Ended(new Row(rs.getLong("id"), rs.getLong("bed_id"),
                        instant(rs.getTimestamp("allocated_at")), instant(rs.getTimestamp("resident_at"))),
                        instant(rs.getTimestamp("ended_at"))))
                .optional()
                .flatMap(e -> toPlacement(Optional.of(e.row())).map(p -> new CheckedOut(p, e.at())));
    }

    private Optional<Placement> toPlacement(Optional<Row> found) {
        return found.flatMap(row -> Optional.ofNullable(inventory.beds(List.of(row.bedId())).get(row.bedId()))
                .map(bed -> new Placement(row.id(), bed.roomCode(), bed.bedLabel(), bed.block(), bed.floor(),
                        row.allocatedAt(), row.residentAt())));
    }

    @Override
    public Set<Long> stayEnded(Collection<Long> applicationIds) {
        if (applicationIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("""
                SELECT application_id FROM asg_allocation WHERE application_id IN (:apps)
                GROUP BY application_id HAVING bool_or(status = 'ENDED') AND NOT bool_or(status = 'ACTIVE')
                """).param("apps", applicationIds).query(Long.class).list());
    }

    @Override
    public boolean holdsBed(long studentId, long termId) {
        return jdbc.sql("SELECT count(*) FROM asg_allocation WHERE student_id = :s AND term_id = :t AND status = 'ACTIVE'")
                .param("s", studentId).param("t", termId).query(Long.class).single() > 0;
    }

    @Override
    public long holders(long termId) {
        return jdbc.sql("SELECT count(DISTINCT student_id) FROM asg_allocation WHERE term_id = :t AND status = 'ACTIVE'")
                .param("t", termId).query(Long.class).single();
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
