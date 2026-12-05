package vn.fpt.campusstay.service.assignment;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.service.application.Applications;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.setting.TermCatalog;
import vn.fpt.campusstay.service.inventory.BedOccupancy;

/** Implements Inventory's {@link BedOccupancy} port from active Allocations, live runs and Round-2 options. */
@Component
@Transactional(readOnly = true)
class JdbcBedOccupancy implements BedOccupancy {

    /** Beds proposed in a live (not dry) run of the Terms: promised to someone until the run ends. */
    static final String LIVE_RUN_BEDS = """
            SELECT i.bed_id FROM asg_proposal_item i JOIN asg_run r ON r.id = i.run_id
            WHERE r.kind <> 'DRY_RUN' AND r.status IN ('RUNNING', 'PROPOSED', 'IN_REVIEW') AND r.term_id IN (:terms)
                  AND i.bed_id IS NOT NULL
            """;

    /** The Beds of {@link #LIVE_RUN_BEDS} for one Term. */
    static Set<Long> liveRunBeds(JdbcClient jdbc, long termId) {
        return Set.copyOf(jdbc.sql(LIVE_RUN_BEDS).param("terms", List.of(termId)).query(Long.class).list());
    }

    private final JdbcClient jdbc;
    private final Applications applications;
    private final Billing billing;
    private final TermCatalog terms;
    private final Clock clock;

    JdbcBedOccupancy(JdbcClient jdbc, Applications applications, Billing billing, TermCatalog terms, Clock clock) {
        this.jdbc = jdbc;
        this.applications = applications;
        this.billing = billing;
        this.terms = terms;
        this.clock = clock;
    }

    @Override
    public Map<Long, Long> occupants(long termId, Collection<Long> bedIds) {
        Map<Long, Long> result = new HashMap<>();
        if (bedIds.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                SELECT bed_id, student_id FROM asg_allocation
                WHERE status = 'ACTIVE' AND term_id = :term AND bed_id IN (:beds)
                """)
                .param("term", termId)
                .param("beds", List.copyOf(bedIds))
                .query((rs, i) -> Map.entry(rs.getLong("bed_id"), rs.getLong("student_id")))
                .list()
                .forEach(e -> result.put(e.getKey(), e.getValue()));
        return result;
    }

    @Override
    public Set<Long> bedsInUse(Collection<Long> bedIds) {
        if (bedIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("""
                SELECT DISTINCT bed_id FROM asg_allocation WHERE status IN ('HELD', 'ACTIVE') AND bed_id IN (:beds)
                """)
                .param("beds", List.copyOf(bedIds))
                .query(Long.class).list());
    }

    @Override
    public Set<Long> bedsInUse() {
        return new HashSet<>(jdbc.sql("SELECT DISTINCT bed_id FROM asg_allocation WHERE status IN ('HELD', 'ACTIVE')")
                .query(Long.class).list());
    }

    @Override
    public Set<Long> bedsPromised(Collection<Long> termIds, Collection<Long> bedIds) {
        if (termIds.isEmpty() || bedIds.isEmpty()) {
            return Set.of();
        }
        Set<Long> result = new HashSet<>(jdbc.sql("""
                SELECT bed_id FROM asg_allocation
                WHERE status IN ('HELD', 'ACTIVE') AND term_id IN (:terms) AND bed_id IN (:beds)
                UNION
                """ + LIVE_RUN_BEDS + " AND i.bed_id IN (:beds)")
                .param("terms", List.copyOf(termIds))
                .param("beds", List.copyOf(bedIds))
                .query(Long.class).list());
        Set<Long> asked = new HashSet<>(bedIds);
        for (long term : termIds) {
            applications.heldRound2Beds(term).stream().filter(asked::contains).forEach(result::add);
        }
        return result;
    }

    @Override
    public Map<Long, Long> residents(Collection<Long> bedIds) {
        Map<Long, Long> result = new HashMap<>();
        if (bedIds.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                SELECT bed_id, student_id FROM asg_allocation
                WHERE status = 'ACTIVE' AND resident_at IS NOT NULL AND bed_id IN (:beds)
                """)
                .param("beds", List.copyOf(bedIds))
                .query((rs, i) -> Map.entry(rs.getLong("bed_id"), rs.getLong("student_id")))
                .list()
                .forEach(e -> result.put(e.getKey(), e.getValue()));
        return result;
    }

    @Override
    public Set<Long> codeHolders(Collection<Long> bedIds) {
        if (bedIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("""
                SELECT a.student_id FROM asg_allocation a
                WHERE a.status = 'ACTIVE' AND a.code_released_at IS NOT NULL AND a.bed_id IN (:beds)
                  AND NOT EXISTS (SELECT 1 FROM asg_termination t WHERE t.allocation_id = a.id AND t.status = 'OVERDUE')
                """).param("beds", List.copyOf(bedIds)).query(Long.class).list());
    }

    @Override
    public Map<Long, String> bedStates(long termId, Collection<Long> bedIds) {
        Map<Long, String> result = new HashMap<>();
        if (bedIds.isEmpty()) {
            return result;
        }
        // LEAVING: a resident without a Bed in the next Term once its requests window opened (spec §11.5).
        record Held(long id, long bedId, boolean resident, boolean renewal, boolean leaving) {
        }
        List<Held> held = jdbc.sql("""
                SELECT a.id, a.bed_id, a.resident_at IS NOT NULL AS resident, a.renewal IS NOT NULL AS renewal,
                       EXISTS (SELECT 1 FROM asg_renewal w WHERE w.previous_term_id = a.term_id
                               AND NOT EXISTS (SELECT 1 FROM asg_allocation n WHERE n.student_id = a.student_id
                                               AND n.term_id = w.term_id AND n.status = 'ACTIVE')) AS leaving
                FROM asg_allocation a
                WHERE a.status = 'ACTIVE' AND a.term_id = :term AND a.bed_id IN (:beds)
                """).param("term", termId).param("beds", List.copyOf(bedIds))
                .query((rs, i) -> new Held(rs.getLong("id"), rs.getLong("bed_id"), rs.getBoolean("resident"),
                        rs.getBoolean("renewal"), rs.getBoolean("leaving")))
                .list();
        Map<Long, Billing.CheckInDue> unpaid = billing.checkInDues(held.stream().filter(h -> !h.resident())
                .map(Held::id).toList());
        // NEXT_TERM: a continuing resident's Bed for this Term (blue), until they live in it.
        held.forEach(h -> result.put(h.bedId(), h.resident() ? (h.leaving() ? "LEAVING" : "RESIDENT")
                : h.renewal() ? "NEXT_TERM" : unpaid.containsKey(h.id()) ? "UNPAID" : "PAID"));
        return result;
    }

    @Override
    public Optional<Stay> currentStay(long studentId) {
        record Row(long id, long termId, long bedId, boolean released, boolean overdue) {
        }
        Map<Long, LocalDate> starts = new HashMap<>();
        terms.publishedTerms().forEach(t -> starts.put(t.id(), t.stayStart()));
        Optional<Row> found = jdbc.sql("""
                SELECT a.id, a.term_id, a.bed_id, a.code_released_at IS NOT NULL AS released,
                       EXISTS (SELECT 1 FROM asg_termination t WHERE t.allocation_id = a.id AND t.status = 'OVERDUE')
                           AS overdue
                FROM asg_allocation a WHERE a.student_id = :student AND a.status = 'ACTIVE'
                """).param("student", studentId)
                .query((rs, i) -> new Row(rs.getLong("id"), rs.getLong("term_id"), rs.getLong("bed_id"),
                        rs.getBoolean("released"), rs.getBoolean("overdue")))
                .list().stream()
                .min(Comparator.comparing((Row r) -> !r.released())
                        .thenComparing(r -> starts.getOrDefault(r.termId(), LocalDate.MAX)).thenComparing(Row::id));
        return found.map(r -> {
            LocalDate start = terms.findPublished(r.termId()).map(TermSummary::checkInStart).orElse(null);
            if (r.overdue()) {
                return new Stay(r.id(), r.bedId(), false, "TERMINATED", start);
            }
            if (r.released()) {
                return new Stay(r.id(), r.bedId(), true, null, start);
            }
            String waiting = !billing.checkInDues(List.of(r.id())).isEmpty() ? "PAYMENT"
                    : start != null && LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE)).isBefore(start)
                            ? "CHECK_IN_START" : "CODE";
            return new Stay(r.id(), r.bedId(), false, waiting, start);
        });
    }
}
