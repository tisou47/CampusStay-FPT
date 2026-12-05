package vn.fpt.campusstay.service.assignment;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.event.AllocationCreated;
import vn.fpt.campusstay.event.ApplicationNotPlaced;
import vn.fpt.campusstay.event.NoBedLeft;
import vn.fpt.campusstay.event.RoundResultsDue;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.repository.assignment.RunStore;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.service.application.Applications;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.setting.FeePolicy;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.setting.TermCatalog;

/**
 * Publishing a round of the two-round assignment (spec 2026-12-04 §7.3): the Beds its committed runs hold become
 * Allocations with Balance Invoices, and the students left get their outcome — Not placed after Round 1 (they choose
 * Round 2 or a refund), cancelled with the whole Deposit refunded after Round 2.
 */
@Service
public class RoundPublication {

    /** @param late published after the round's results deadline (allowed, audited as a warning) */
    public record Published(int placed, int notPlaced, int cancelled, boolean late) {
    }

    /** @param runStatus the latest final run of the round, or null when none ran */
    public record RoundStatus(int round, Instant closesAt, Instant deadline, Instant publishedAt, String runStatus) {
    }

    public record Rounds(List<RoundStatus> items) {
    }

    static final String NO_BED_IN_ROUND1 = "No Bed was proposed in Round 1.";

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final TermCatalog terms;
    private final Applications applications;
    private final Inventory inventory;
    private final FeePolicy fees;
    private final Billing billing;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;
    private final Clock clock;
    private final Parameters parameters;

    RoundPublication(JdbcClient jdbc, CurrentUser currentUser, TermCatalog terms, Applications applications,
            Inventory inventory, FeePolicy fees, Billing billing, ApplicationEventPublisher events, AuditLog audit,
            Clock clock, Parameters parameters) {
        this.parameters = parameters;
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.terms = terms;
        this.applications = applications;
        this.inventory = inventory;
        this.fees = fees;
        this.billing = billing;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Rounds status(Long termId) {
        currentUser.require(Permission.RUN_ASSIGNMENT);
        TermSummary term = term(termId);
        List<RoundStatus> items = new ArrayList<>();
        items.add(new RoundStatus(1, term.registrationClosesAt(), term.resultsPublishedAt(), term.round1PublishedAt(),
                lastRunStatus(term.id(), 1)));
        if (term.round2ClosesAt() != null) {
            items.add(new RoundStatus(2, term.round2ClosesAt(), term.round2ResultsBy(), term.round2PublishedAt(),
                    lastRunStatus(term.id(), 2)));
        }
        return new Rounds(items);
    }

    @Transactional
    public Published publish(Long termId, int round) {
        currentUser.require(Permission.APPROVE_ASSIGNMENT);
        if (round != 1 && round != 2) {
            throw FieldErrors.single("round", "Choose Round 1 or Round 2.");
        }
        TermSummary term = term(termId);
        Instant now = Instant.now(clock);
        AssignmentService.checkRound(term, round, now); // the same timing as a run of the round
        Optional<Long> live = jdbc.sql("""
                SELECT id FROM asg_run WHERE term_id = :term AND kind = 'REAL' AND round = :round
                  AND status IN ('RUNNING', 'PROPOSED', 'IN_REVIEW') ORDER BY id DESC LIMIT 1
                """).param("term", term.id()).param("round", round).query(Long.class).optional();
        if (live.isPresent()) {
            throw ApiException.conflict("ROUND_NOT_COMMITTED", "Commit every Block of " + RunStore.code(live.get())
                    + " before publishing.");
        }
        List<Applications.Candidate> waiting = applications.approved(term.id(), round);
        boolean committed = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM asg_run WHERE term_id = :term AND kind = 'REAL' AND round = :round
                                 AND status = 'COMMITTED')
                """).param("term", term.id()).param("round", round).query(Boolean.class).single();
        if (!waiting.isEmpty() && !committed) {
            throw ApiException.conflict("ROUND_NOT_RUN", "Run and commit the assignment of Round " + round + " first.");
        }
        if (!terms.markRoundPublished(term.id(), round, now)) {
            throw ApiException.conflict("ROUND_PUBLISHED", "Round " + round + " of " + term.name()
                    + " is already published.");
        }

        int placed = placeHeld(term, round, now);
        Map<Long, String> reasons = leftOutReasons(term.id(), round);
        int notPlaced = 0;
        int cancelled = 0;
        for (Applications.Candidate app : applications.approved(term.id(), round)) {
            if (round == 1) {
                String reason = reasons.getOrDefault(app.applicationId(), NO_BED_IN_ROUND1);
                applications.notPlaced(app.applicationId(), reason);
                events.publishEvent(new ApplicationNotPlaced(app.applicationId(), app.code(), app.studentId(),
                        term.name(), reason, term.round2ClosesAt()));
                notPlaced++;
            } else {
                long refund = applications.cancelNoBed(app.applicationId(), "No Bed was left in Round 2");
                if (refund >= 0) {
                    events.publishEvent(new NoBedLeft(app.applicationId(), app.code(), app.studentId(), term.name(),
                            refund));
                    cancelled++;
                }
            }
        }
        Instant deadline = round == 1 ? term.resultsPublishedAt() : term.round2ResultsBy();
        boolean late = deadline != null && now.isAfter(deadline);
        audit.record("ROUND_PUBLISHED", late ? AuditLog.Tone.WARNING : AuditLog.Tone.SUCCESS, "Term", term.id(),
                term.name() + " · Round " + round, Map.of("placed", placed, "notPlaced", notPlaced,
                        "cancelled", cancelled, "late", late));
        return new Published(placed, notPlaced, cancelled, late);
    }

    /** An unpublished round whose deadline is within {@code assignment.publish_warn_hours}, or null. */
    public record DueRound(int round, Instant deadline) {
    }

    /** The first unpublished round of the Term whose results are due soon (or late), or null (spec 2026-12-04 §8). */
    public DueRound due(TermSummary term, Instant now) {
        if (term.round2ClosesAt() == null) {
            return null; // a Term from before the two rounds never records a publication (spec §10)
        }
        Duration before = Duration.ofHours(Math.max(0, parameters.intValue("assignment.publish_warn_hours")));
        if (term.round1PublishedAt() == null && term.resultsPublishedAt() != null
                && !term.resultsPublishedAt().minus(before).isAfter(now)) {
            return new DueRound(1, term.resultsPublishedAt());
        }
        if (term.round1PublishedAt() != null && term.round2PublishedAt() == null && term.round2ResultsBy() != null
                && !term.round2ResultsBy().minus(before).isAfter(now)) {
            return new DueRound(2, term.round2ResultsBy());
        }
        return null;
    }

    /**
     * Warns the Managers once per round when its results are not published close to its deadline (job, every 15
     * minutes). Terms whose stay is over are left alone. @return rounds warned
     */
    @Transactional
    public int warnDue() {
        Instant now = Instant.now(clock);
        int warned = 0;
        for (TermSummary term : terms.publishedTerms()) {
            if (term.stayEnd() != null && term.stayEnd().isBefore(LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE)))) {
                continue;
            }
            DueRound due = due(term, now);
            if (due != null && terms.markRoundWarned(term.id(), due.round(), now)) {
                events.publishEvent(new RoundResultsDue(term.id(), term.name(), due.round(), due.deadline()));
                warned++;
            }
        }
        return warned;
    }

    /** The round's held Beds become Allocations with Balance Invoices; Applications closed since lose theirs. */
    private int placeHeld(TermSummary term, int round, Instant now) {
        record Held(long id, long applicationId, long bedId) {
        }
        List<Held> held = jdbc.sql("""
                SELECT a.id, a.application_id, a.bed_id FROM asg_allocation a JOIN asg_run r ON r.id = a.run_id
                WHERE a.term_id = :term AND a.status = 'HELD' AND r.round = :round
                ORDER BY a.id FOR UPDATE OF a
                """).param("term", term.id()).param("round", round)
                .query((rs, i) -> new Held(rs.getLong("id"), rs.getLong("application_id"), rs.getLong("bed_id")))
                .list();
        Map<Long, Applications.Candidate> apps = applications.find(held.stream().map(Held::applicationId).toList());
        Map<Long, Inventory.BedSlot> beds = inventory.beds(term.id(), held.stream().map(Held::bedId).toList());
        Instant balanceDueAt = AssignmentService.balanceDueAt(term, now, fees.balanceDays(), fees.lateMinHours());
        Timestamp at = Timestamp.from(now);
        int placed = 0;
        for (Held h : held) {
            Applications.Candidate app = apps.get(h.applicationId());
            if (app == null || !app.status().equals("APPROVED")) {
                jdbc.sql("""
                        UPDATE asg_allocation SET status = 'CANCELLED', ended_at = :now, end_reason = 'CANCELLED'
                        WHERE id = :id
                        """).param("now", at).param("id", h.id()).update();
                continue;
            }
            Inventory.BedSlot bed = beds.get(h.bedId());
            jdbc.sql("UPDATE asg_allocation SET status = 'ACTIVE', allocated_at = :now WHERE id = :id")
                    .param("now", at).param("id", h.id()).update();
            applications.allocated(app.applicationId(), bed.roomCode(), bed.bedLabel());
            long price = bed.roomTypeId() == app.roomTypeId() && bed.roomClassId() == app.roomClassId()
                    ? app.termPrice()
                    : fees.termPrice(term.id(), bed.roomTypeId(), bed.roomClassId()).orElse(app.termPrice());
            Optional<Billing.IssuedInvoice> balance = billing.issueBalance(new Billing.BalanceRequest(term.id(),
                    app.studentId(), app.applicationId(), app.code(), h.id(), bed.buildingId(), bed.roomCode(),
                    price, app.depositAmount(), balanceDueAt));
            events.publishEvent(new AllocationCreated(h.id(), app.studentId(), term.name(), bed.roomCode(),
                    bed.bedLabel(), balance.map(Billing.IssuedInvoice::dueAt).orElse(null)));
            placed++;
        }
        return placed;
    }

    /** Why each student was left out, from the latest committed run of the round that listed them. */
    private Map<Long, String> leftOutReasons(long termId, int round) {
        Map<Long, String> reasons = new HashMap<>();
        jdbc.sql("""
                SELECT DISTINCT ON (i.application_id) i.application_id, i.reason
                FROM asg_proposal_item i JOIN asg_run r ON r.id = i.run_id
                WHERE r.term_id = :term AND r.round = :round AND r.kind = 'REAL' AND r.status = 'COMMITTED'
                  AND i.reason IS NOT NULL
                ORDER BY i.application_id, r.id DESC
                """).param("term", termId).param("round", round)
                .query((rs, i) -> reasons.put(rs.getLong("application_id"), rs.getString("reason"))).list();
        return reasons;
    }

    private String lastRunStatus(long termId, int round) {
        return jdbc.sql("""
                SELECT status FROM asg_run WHERE term_id = :term AND kind = 'REAL' AND round = :round
                  AND status <> 'DISCARDED' ORDER BY id DESC LIMIT 1
                """).param("term", termId).param("round", round).query(String.class).optional().orElse(null);
    }

    private TermSummary term(Long termId) {
        if (termId == null) {
            throw FieldErrors.single("termId", "Choose a Term.");
        }
        return terms.findPublished(termId).orElseThrow(() -> ApiException.notFound("This Term does not exist."));
    }
}
