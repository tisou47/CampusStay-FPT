package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.service.application.Applications;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.setting.Catalog;
import vn.fpt.campusstay.service.setting.EligibilityRules;
import vn.fpt.campusstay.service.setting.MatchingCriteria;
import vn.fpt.campusstay.service.inventory.Inventory;

/** Gathers the engine's input from the other modules' public APIs and the Term's Allocations. */
@Component
class EngineFactory {

    private final JdbcClient jdbc;
    private final Inventory inventory;
    private final Catalog catalog;
    private final MatchingCriteria criteria;
    private final EligibilityRules rules;
    private final UserDirectory users;
    private final Billing billing;
    private final Applications applications;

    EngineFactory(JdbcClient jdbc, Inventory inventory, Catalog catalog, MatchingCriteria criteria,
            EligibilityRules rules, UserDirectory users, Billing billing, Applications applications) {
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.catalog = catalog;
        this.criteria = criteria;
        this.rules = rules;
        this.users = users;
        this.billing = billing;
        this.applications = applications;
    }

    static AssignmentEngine.Settings settings(MatchingCriteria.Snapshot s) {
        Map<String, BigDecimal> weights = new LinkedHashMap<>();
        s.weights().forEach(w -> weights.put(w.key(), w.value()));
        return new AssignmentEngine.Settings(s.order().stream().map(MatchingCriteria.Criterion::key).toList(), weights,
                s.boost());
    }

    /**
     * An engine over the Term's free Beds. With {@code runId}, the Beds and people of that run's proposal
     * count as taken too, except the given Application's own item (used to resolve one conflict).
     */
    AssignmentEngine engine(long termId, long snapshotId, Long runId, Long exceptApplicationId) {
        MatchingCriteria.Snapshot snapshot = criteria.byId(snapshotId).orElseGet(criteria::active);
        return engine(termId, settings(snapshot), runId, exceptApplicationId);
    }

    /** The same engine with settings that are not saved yet (Admin › Matching Criteria › dry run). */
    AssignmentEngine engine(long termId, AssignmentEngine.Settings settings, Long runId, Long exceptApplicationId) {
        Map<Long, Integer> bedsPerType = catalog.roomTypes().stream()
                .collect(Collectors.toMap(Catalog.RoomTypeInfo::id, Catalog.RoomTypeInfo::beds));

        Map<Long, Long> takenBedStudent = new HashMap<>();
        // HELD: committed, not yet published, still holds its Bed.
        jdbc.sql("""
                SELECT bed_id, student_id FROM asg_allocation WHERE term_id = :term AND status IN ('HELD', 'ACTIVE')
                """)
                .param("term", termId)
                .query((rs, i) -> Map.entry(rs.getLong("bed_id"), rs.getLong("student_id"))).list()
                .forEach(e -> takenBedStudent.put(e.getKey(), e.getValue()));
        if (runId != null) {
            List<long[]> proposed = jdbc.sql("""
                    SELECT bed_id, application_id FROM asg_proposal_item
                    WHERE run_id = :run AND bed_id IS NOT NULL AND application_id <> :except
                    """).param("run", runId).param("except", exceptApplicationId == null ? -1 : exceptApplicationId)
                    .query((rs, i) -> new long[] { rs.getLong("bed_id"), rs.getLong("application_id") }).list();
            Map<Long, Applications.Candidate> apps = applications.find(proposed.stream().map(p -> p[1]).toList());
            proposed.forEach(p -> {
                Applications.Candidate c = apps.get(p[1]);
                if (c != null) {
                    takenBedStudent.put(p[0], c.studentId());
                }
            });
        }
        List<Inventory.BedSlot> assignable = inventory.assignableBeds(termId);
        Map<Long, Inventory.BedSlot> allBeds = inventory.beds(termId, takenBedStudent.keySet());
        Map<Long, UserDirectory.StudentProfile> profiles = users.studentProfiles(new HashSet<>(takenBedStudent.values()));
        Map<Long, List<AssignmentEngine.Profile>> occupied = new HashMap<>();
        takenBedStudent.forEach((bed, student) -> {
            Inventory.BedSlot slot = allBeds.get(bed);
            UserDirectory.StudentProfile p = profiles.get(student);
            if (slot != null && p != null) {
                occupied.computeIfAbsent(slot.roomId(), k -> new ArrayList<>()).add(profile(p));
            }
        });
        Set<Long> held = applications.heldRound2Beds(termId);
        List<AssignmentEngine.Bed> free = assignable.stream()
                .filter(b -> !takenBedStudent.containsKey(b.bedId()) && !held.contains(b.bedId()))
                .map(b -> new AssignmentEngine.Bed(b.bedId(), b.bedLabel(), b.roomId(), b.roomCode(), b.buildingId(),
                        b.gender(), bedsPerType.getOrDefault(b.roomTypeId(), 0), b.roomTypeId(), b.roomClassId()))
                .toList();
        return new AssignmentEngine(settings, free, occupied);
    }

    /** Engine applicants for Applications, with their directory profile and the stage-1 eligibility re-check. */
    List<AssignmentEngine.Applicant> applicants(Collection<Applications.Candidate> candidates) {
        Map<Long, UserDirectory.StudentProfile> profiles = users.studentProfiles(
                candidates.stream().map(Applications.Candidate::studentId).toList());
        // The Term's own order (ADR-20): every candidate of one call belongs to the same Term.
        List<String> groups = candidates.isEmpty() ? rules.priorityGroupKeys()
                : rules.priorityGroupKeys(candidates.iterator().next().termId());
        List<AssignmentEngine.Applicant> result = new ArrayList<>();
        for (Applications.Candidate c : candidates) {
            UserDirectory.StudentProfile p = profiles.get(c.studentId());
            String ineligible = null;
            if (p == null || !p.enrollmentStatus().equals("ENROLLED")) {
                ineligible = "Not enrolled any more (student records).";
            } else if (billing.hasOverdueInvoice(c.studentId())) {
                ineligible = "Has an overdue Invoice.";
            }
            int rank = Integer.MAX_VALUE;
            if (p != null) {
                for (String g : p.priorityGroups()) {
                    int index = groups.indexOf(g);
                    if (index >= 0) {
                        rank = Math.min(rank, index);
                    }
                }
            }
            result.add(new AssignmentEngine.Applicant(c.applicationId(), c.studentId(), c.gender(), c.roomTypeId(),
                    c.roomClassId(), c.partnerApplicationId(), c.submittedAt(), rank,
                    p == null ? new AssignmentEngine.Profile(null, null, null, null) : profile(p), c.preferences(),
                    ineligible, c.fromRound1()));
        }
        return result;
    }

    static AssignmentEngine.Profile profile(UserDirectory.StudentProfile p) {
        return new AssignmentEngine.Profile(p.major(), p.cohort(), p.region(),
                p.semesterNo() == null ? null : "S" + p.semesterNo());
    }

    /** Lowest-code active Block of each gender: where a placement without a Bed is listed for review. */
    Map<String, Long> blockForGender(long termId) {
        Map<String, Long> result = new HashMap<>();
        inventory.assignableBeds(termId).stream()
                .sorted((a, b) -> a.block().compareTo(b.block()))
                .forEach(b -> result.putIfAbsent(b.gender(), b.buildingId()));
        return result;
    }
}
