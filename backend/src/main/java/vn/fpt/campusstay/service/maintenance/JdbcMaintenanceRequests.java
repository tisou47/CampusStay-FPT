package vn.fpt.campusstay.service.maintenance;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.service.assignment.Residences;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.maintenance.MaintenanceRequests;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.repository.maintenance.RequestStore;

/** Implements {@link MaintenanceRequests}. */
@Component
@Transactional(readOnly = true)
class JdbcMaintenanceRequests implements MaintenanceRequests {

    private final JdbcClient jdbc;
    private final MaintenanceService labels;
    private final UserDirectory users;
    private final RequestStore requests;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final RequestAudience audience;
    private final Residences residences;

    JdbcMaintenanceRequests(JdbcClient jdbc, MaintenanceService labels, UserDirectory users, RequestStore requests,
            ApplicationEventPublisher events, Clock clock, RequestAudience audience, Residences residences) {
        this.audience = audience;
        this.residences = residences;
        this.jdbc = jdbc;
        this.labels = labels;
        this.users = users;
        this.requests = requests;
        this.events = events;
        this.clock = clock;
    }

    @Override
    public List<OpenRequest> open(Collection<Long> buildingIds) {
        if (buildingIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT * FROM mnt_request WHERE building_id IN (:b) AND status IN ('SUBMITTED', 'ASSIGNED', 'IN_PROGRESS')
                ORDER BY reported_at, id
                """).param("b", List.copyOf(buildingIds)).query(RequestStore::request).list().stream()
                .map(r -> new OpenRequest(r.id(), r.code(), r.termId(), r.buildingId(), r.roomCode(), r.title(),
                        r.category(), r.urgency(), r.status(), r.assigneeId(), r.reportedAt(), r.reopenCount(),
                        r.slaDueAt()))
                .toList();
    }

    @Override
    public boolean isOpen(long requestId) {
        return requests.find(String.valueOf(requestId), false).map(RequestStore.Request::open).orElse(false);
    }

    @Override
    public boolean isAssigned(long requestId) {
        return requests.find(String.valueOf(requestId), false).map(r -> r.assigneeId() != null).orElse(false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void setSlaDue(long requestId, Instant dueAt) {
        jdbc.sql("UPDATE mnt_request SET sla_due_at = :due WHERE id = :id")
                .param("due", java.sql.Timestamp.from(dueAt)).param("id", requestId).update();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void assign(long requestId, long assigneeId, String why, Long actorId, String actorRole) {
        RequestStore.Request r = requests.find(String.valueOf(requestId), true)
                .orElseThrow(() -> ApiException.notFound("This Maintenance Request does not exist."));
        if (!r.open()) {
            throw ApiException.conflict("REQUEST_CLOSED", "This request is no longer open.");
        }
        String status = r.status().equals("SUBMITTED") ? "ASSIGNED" : r.status();
        jdbc.sql("UPDATE mnt_request SET assignee_id = :a, status = :s, version = version + 1 WHERE id = :id")
                .param("a", assigneeId).param("s", status).param("id", r.id()).update();
        String name = users.displayNames(List.of(assigneeId)).get(assigneeId);
        requests.event(r.id(), actorId, actorRole, actorId == null ? "Assigned to " + name + " (" + why + ")" : "Assigned to " + name,
                null, false, Instant.now(clock));
        audience.notify(r, RequestStore.statusLabel(status), null); // the reporter and, for inspection repairs, the Room's residents
    }

    @Override
    public void unassign(long requestId, String why) {
        RequestStore.Request r = requests.find(String.valueOf(requestId), true).orElse(null);
        if (r == null || !r.open() || r.assigneeId() == null) {
            return;
        }
        // An open request other than Submitted needs someone in charge (ck_mnt_assigned): it starts again from the queue.
        jdbc.sql("UPDATE mnt_request SET assignee_id = NULL, status = 'SUBMITTED', version = version + 1 WHERE id = :id")
                .param("id", r.id()).update();
        requests.event(r.id(), null, null, "Back to the Block queue (" + why + ")", null, false, Instant.now(clock));
    }

    @Override
    public List<StudentItem> ofStudent(long studentId, Long termId) {
        // The student's own requests, and those the back office opened in the Room they live in now (inspection
        // findings): open ones, and the ones of the Term they live there.
        Residences.Residence home = residences.current(studentId).filter(Residences.Residence::resident).orElse(null);
        Map<String, Object> params = new java.util.HashMap<>(Map.of("student", studentId));
        String room = "";
        if (home != null) {
            room = " OR (source <> 'STUDENT' AND room_id = :room"
                    + " AND (status IN ('SUBMITTED', 'ASSIGNED', 'IN_PROGRESS', 'RESOLVED') OR term_id = :homeTerm OR term_id IS NULL))";
            params.put("room", home.roomId());
            params.put("homeTerm", home.termId());
        }
        if (termId != null) {
            params.put("term", termId);
        }
        // A Term's list also keeps the requests still open from an earlier Term, and those resolved and waiting for
        // the student's confirmation: they do not vanish when the next Term starts (user decision 03/12/2026).
        List<RequestStore.Request> rows = jdbc.sql("SELECT * FROM mnt_request WHERE (reporter_id = :student" + room
                + ")" + (termId != null ? " AND (term_id = :term OR term_id IS NULL"
                        + " OR status IN ('SUBMITTED', 'ASSIGNED', 'IN_PROGRESS', 'RESOLVED'))" : "")
                + " ORDER BY reported_at DESC, id DESC")
                .params(params).query(RequestStore::request).list();
        Map<Long, String> names = users.displayNames(rows.stream().map(RequestStore.Request::assigneeId)
                .filter(Objects::nonNull).collect(Collectors.toSet()));
        return rows.stream().map(r -> new StudentItem(r.code(), r.title(),
                labels.label("MAINTENANCE_LOCATION", r.location()), labels.label("MAINTENANCE_CATEGORY", r.category()),
                r.reportedAt(), RequestStore.statusLabel(r.status()),
                r.assigneeId() == null ? null : names.get(r.assigneeId()),
                RequestStore.visitWindow(r.visitStart(), r.visitEnd()),
                r.source().equals("STUDENT") && r.reporterId() == studentId)).toList();
    }
}
