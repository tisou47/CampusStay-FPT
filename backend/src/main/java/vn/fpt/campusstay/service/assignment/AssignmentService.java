package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import vn.fpt.campusstay.service.application.Applications;
import vn.fpt.campusstay.event.AllocationCreated;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.service.auth.BlockDirectory;
import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.setting.Catalog;
import vn.fpt.campusstay.service.setting.FeePolicy;
import vn.fpt.campusstay.service.setting.MatchingCriteria;
import vn.fpt.campusstay.service.setting.TermCatalog;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.repository.assignment.RunStore;

/**
 * Assignment commands: start a run (dry or final), resolve a conflict, submit a
 * Block for approval (the screen's "commit"), and the Manager's approve or return.
 * Approving commits the Block: Allocations, Balance Invoices and notifications in
 * one transaction. The partial unique index on Allocations is the guard against
 * a Bed taken twice.
 */
@Service
public class AssignmentService {

    public record Started(String id) {
    }

    public record Resolved(String applicationId, String bed, boolean resolved, boolean waitlisted) {
    }

    /** Round 2 of a Term: waitlisted students without an open offer, open offers, Beds nobody holds. */
    public record Round2Status(String termId, int waitlisted, int openOffers, int freeBeds) {
    }

    /** @param offered students who received an offer; {@code waitlisted} those still without one */
    public record Round2Run(int offered, int waitlisted, int freeBeds) {
    }

    public record Approved(int allocated, int waitlisted) {
    }

    private static final java.time.format.DateTimeFormatter WHEN = java.time.format.DateTimeFormatter
            .ofPattern("dd/MM/yyyy HH:mm").withZone(vn.fpt.campusstay.config.TimeConfig.CAMPUS_ZONE);
    private static final Set<String> OPEN_RUN = Set.of("PROPOSED", "IN_REVIEW");
    private static final Set<String> EDITABLE_BLOCK = Set.of("REVIEW", "RETURNED");

    private final JdbcClient jdbc;
    private final RunStore runs;
    private final EngineFactory engines;
    private final Applications applications;
    private final Inventory inventory;
    private final Catalog catalog;
    private final MatchingCriteria criteria;
    private final TermCatalog terms;
    private final FeePolicy fees;
    private final Billing billing;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final BlockDirectory blocks;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;
    private final Round2Offers round2;
    private final OpenRenewalRequests openRequests;
    private final Clock clock;

    /** Writes that must stay when the caller answers 409 (taken Beds turned into conflicts). */
    private final TransactionTemplate separately;

    public AssignmentService(JdbcClient jdbc, RunStore runs, EngineFactory engines, Applications applications,
            Inventory inventory, Catalog catalog, MatchingCriteria criteria, TermCatalog terms, FeePolicy fees,
            Billing billing, CurrentUser currentUser, BlockScope blockScope, BlockDirectory blocks,
            ApplicationEventPublisher events, AuditLog audit, Round2Offers round2, OpenRenewalRequests openRequests,
            PlatformTransactionManager transactions, Clock clock) {
        this.jdbc = jdbc;
        this.separately = new TransactionTemplate(transactions);
        this.separately.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.openRequests = openRequests;
        this.runs = runs;
        this.engines = engines;
        this.applications = applications;
        this.inventory = inventory;
        this.catalog = catalog;
        this.criteria = criteria;
        this.terms = terms;
        this.fees = fees;
        this.billing = billing;
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.blocks = blocks;
        this.events = events;
        this.audit = audit;
        this.round2 = round2;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- start

    @Transactional(readOnly = true)
    public Round2Status round2(Long termId) {
        currentUser.require(Permission.RUN_ASSIGNMENT);
        TermSummary term = round2Term(termId);
        return new Round2Status(String.valueOf(term.id()), applications.waitlistedWithoutOffer(term.id()).size(),
                applications.openRound2Offers(term.id()), round2.freeBeds(term.id()));
    }

    /**
     * Round 2 (FR-APP-07, M8): offers the Term's free Beds (left by Round 1, or freed later by forfeits, unpaid
     * next-Term fees, ended stays and terminations) to the Waitlisted students without an open offer, by the rules of
     * the offers made when a Block is approved. Not while a Round-1 proposal is in review: its Beds are promised.
     */
    @Transactional
    public Round2Run runRound2(Long termId) {
        currentUser.require(Permission.RUN_ASSIGNMENT);
        TermSummary term = round2Term(termId);
        long live = jdbc.sql("""
                SELECT count(*) FROM asg_run WHERE term_id = :term AND kind <> 'DRY_RUN'
                  AND status IN ('RUNNING', 'PROPOSED', 'IN_REVIEW')
                """).param("term", term.id()).query(Long.class).single();
        if (live > 0) {
            throw ApiException.conflict("ASSIGNMENT_IN_REVIEW",
                    "A Round-1 proposal of this Term is still in review. Commit or discard it before Round 2.");
        }
        List<Applications.Candidate> waiting = applications.waitlistedWithoutOffer(term.id());
        int offered = round2.offer(term.id(), waiting);
        audit.record("ROUND2_RUN", AuditLog.Tone.INFO, "Term", term.id(), term.name(),
                Map.of("offered", offered, "waitlisted", waiting.size()));
        return new Round2Run(offered, waiting.size() - offered, round2.freeBeds(term.id()));
    }

    private TermSummary round2Term(Long termId) {
        if (termId == null) {
            throw FieldErrors.single("termId", "Choose a Term.");
        }
        return terms.findPublished(termId).orElseThrow(() -> ApiException.notFound("This Term does not exist."));
    }

    /**
     * A final run replaces the proposal in review, unless a Block of it is already committed. A run belongs to one
     * round (spec 2026-12-04 §7): Round 1 after its registration closed, Round 2 once Round 1 is published and Round-2
     * registration closed. Dry runs only preview, so they skip the timing checks.
     *
     * @param round 1 or 2; null = Round 1 until it is published, then Round 2
     */
    @Transactional
    public Started start(Long termId, boolean dryRun, Integer round) {
        AuthenticatedUser user = currentUser.require(Permission.RUN_ASSIGNMENT);
        if (termId == null) {
            throw FieldErrors.single("termId", "Choose a Term.");
        }
        TermSummary term = terms.findPublished(termId)
                .orElseThrow(() -> ApiException.notFound("This Term does not exist."));
        int n = round != null ? round : term.round1PublishedAt() == null ? 1 : 2;
        if (n != 1 && n != 2) {
            throw FieldErrors.single("round", "Choose Round 1 or Round 2.");
        }
        Instant now = Instant.now(clock);
        if (!dryRun) {
            checkRound(term, n, now);
        }
        // Students whose Bed is already held or allocated in the Term (an earlier run of the round) are not placed again.
        Set<Long> placed = Set.copyOf(jdbc.sql("""
                SELECT application_id FROM asg_allocation
                WHERE term_id = :term AND status IN ('HELD', 'ACTIVE') AND application_id IS NOT NULL
                """).param("term", term.id()).query(Long.class).list());
        List<Applications.Candidate> candidates = applications.approved(term.id(), n).stream()
                .filter(c -> !placed.contains(c.applicationId())).toList();
        if (!dryRun) {
            // New students are placed on the Beds continuing residents leave, so only once their requests are settled
            // (spec §5.1: after M3, no next-Term request open).
            Optional<TermCatalog.Renewal> renewal = terms.renewal(term.id());
            if (renewal.isPresent() && now.isBefore(renewal.get().requestsCloseAt())) {
                throw ApiException.conflict("RENEWAL_FILING", "Continuing residents can still file next-Term requests"
                        + " until the request deadline. Run the assignment after it.");
            }
            if (renewal.isPresent() && openRequests.total(term.id()) > 0) {
                throw ApiException.conflict("RENEWAL_REQUESTS_OPEN", openRequests.total(term.id())
                        + " next-Term requests are still open. Decide them before the assignment.");
            }
            if (candidates.isEmpty()) {
                // A final run with nobody to place only adds an empty run to the history (QA B09); a dry run stays a
                // preview.
                throw ApiException.conflict("NOTHING_TO_ASSIGN", "No approved application of " + term.name()
                        + " is waiting for a Bed. Approve applications first, then run the assignment.");
            }
            List<Long> live = jdbc.sql("""
                    SELECT id FROM asg_run WHERE term_id = :term AND kind <> 'DRY_RUN'
                      AND status IN ('RUNNING', 'PROPOSED', 'IN_REVIEW') FOR UPDATE
                    """).param("term", term.id()).query(Long.class).list();
            for (long id : live) {
                if (runs.blocks(id).stream().anyMatch(b -> b.status().equals("COMMITTED"))) {
                    throw ApiException.conflict("RUN_PARTLY_COMMITTED", "Blocks of " + RunStore.code(id)
                            + " are already committed. Finish that run before starting a new one.");
                }
                jdbc.sql("UPDATE asg_run SET status = 'DISCARDED', version = version + 1 WHERE id = :id")
                        .param("id", id).update();
            }
        }
        MatchingCriteria.Snapshot snapshot = criteria.forTerm(term.id());
        AssignmentEngine engine = engines.engine(term.id(), snapshot.id(), null, null);
        List<AssignmentEngine.Applicant> applicants = engines.applicants(candidates);
        List<AssignmentEngine.Placement> placements = n == 1 ? engine.runRound1(applicants) : engine.runRound2(applicants);

        Map<Long, String> genders = new HashMap<>();
        candidates.forEach(c -> genders.put(c.applicationId(), c.gender()));
        Map<String, Long> fallbackBlock = engines.blockForGender(term.id());
        int proposed = (int) placements.stream().filter(p -> p.bedId() != null).count();
        int conflicts = (int) placements.stream().filter(p -> p.issue() != null && !"INFO".equals(p.tone())
                && !p.leftOut()).count();
        int leftOut = (int) placements.stream().filter(AssignmentEngine.Placement::leftOut).count();
        BigDecimal average = average(placements.stream().map(AssignmentEngine.Placement::fit).toList());

        long runId = jdbc.sql("""
                INSERT INTO asg_run (term_id, kind, status, stage, matching_snapshot_id, started_by, started_at,
                                     finished_at, input_count, proposed_count, conflict_count, waitlisted_count, average_fit,
                                     round)
                VALUES (:term, :kind, 'PROPOSED', :stage, :snapshot, :by, :now, :now, :input, :proposed, :conflicts,
                        :leftOut, :average, :round)
                RETURNING id
                """)
                .param("term", term.id()).param("kind", dryRun ? "DRY_RUN" : "REAL").param("stage", dryRun ? 3 : 4)
                .param("snapshot", snapshot.id()).param("by", user.userId()).param("now", Timestamp.from(now))
                .param("input", candidates.size()).param("proposed", proposed).param("conflicts", conflicts)
                .param("leftOut", leftOut).param("average", average).param("round", n)
                .query(Long.class).single();
        Set<Long> buildings = new LinkedHashSet<>();
        for (AssignmentEngine.Placement p : placements) {
            Long building = p.buildingId() != null ? p.buildingId() : fallbackBlock.get(genders.get(p.applicationId()));
            if (building != null) {
                buildings.add(building);
            }
            // Left out = settled at publication, not a conflict to resolve (resolve may still place the student).
            jdbc.sql("""
                    INSERT INTO asg_proposal_item (run_id, application_id, building_id, bed_id, fit, issue_code, issue_tone,
                                                   reason, waitlisted, resolved, resolution_key)
                    VALUES (:run, :app, :building, :bed, :fit, :issue, :tone, :reason, :left, :left,
                            CASE WHEN :left THEN 'LEFT_OUT' END)
                    """)
                    .param("run", runId).param("app", p.applicationId()).param("building", building)
                    .param("bed", p.bedId()).param("fit", p.fit()).param("issue", p.issue()).param("tone", p.tone())
                    .param("reason", p.reason()).param("left", p.leftOut())
                    .update();
        }
        for (long building : buildings) {
            jdbc.sql("INSERT INTO asg_run_block (run_id, building_id) VALUES (:run, :b)")
                    .param("run", runId).param("b", building).update();
        }
        audit.record(dryRun ? "ASSIGNMENT_DRY_RUN" : "ASSIGNMENT_RUN_STARTED", AuditLog.Tone.INFO, "Assignment run",
                runId, RunStore.code(runId) + " · " + term.name(),
                Map.of("input", candidates.size(), "proposed", proposed, "conflicts", conflicts));
        return new Started(RunStore.code(runId));
    }

    /** When a round may be run (spec §7, D15, D16; Round 1 needs the Round-2 milestones its leftovers are told). */
    private static void checkRound(TermSummary term, int round, Instant now) {
        boolean round2 = term.round2ClosesAt() != null && term.round2ResultsBy() != null;
        if (round == 1 && !round2) {
            throw ApiException.conflict("ROUND2_MILESTONES_MISSING", "Set the Round 2 milestones of " + term.name()
                    + " before the assignment.");
        }
        if (round == 2 && !round2) {
            throw ApiException.conflict("NO_ROUND2", term.name() + " has no Round 2.");
        }
        if (round == 2 && term.round1PublishedAt() == null) {
            throw ApiException.conflict("ROUND1_NOT_PUBLISHED", "Publish Round 1 of " + term.name()
                    + " before running Round 2.");
        }
        Instant closes = round == 1 ? term.registrationClosesAt() : term.round2ClosesAt();
        if (now.isBefore(closes)) {
            throw ApiException.conflict("ROUND_NOT_CLOSED", "Round " + round + " registration of " + term.name()
                    + " is open until " + WHEN.format(closes) + ". Run the assignment after it closes.");
        }
        if ((round == 1 ? term.round1PublishedAt() : term.round2PublishedAt()) != null) {
            throw ApiException.conflict("ROUND_PUBLISHED", "Round " + round + " of " + term.name()
                    + " is already published.");
        }
    }

    // ---------------------------------------------------------------- resolve one conflict

    /**
     * @param optionKey {@code KEEP}, {@code SOLO}, {@code CLASS:<roomClassId>} or {@code TYPE:<roomTypeId>:<roomClassId>}
     * @param waitlist  true to move the Application to the waitlist instead
     */
    @Transactional
    public Resolved resolve(String runCode, String applicationCode, String optionKey, boolean waitlist) {
        AuthenticatedUser user = currentUser.require(Permission.RUN_ASSIGNMENT);
        RunStore.Run run = editableRun(runCode);
        Applications.Candidate app = applications.find(applicationCode)
                .orElseThrow(() -> ApiException.notFound("This Application is not in the run."));
        RunStore.Item item = runs.item(run.id(), app.applicationId(), true)
                .orElseThrow(() -> ApiException.notFound("This Application is not in the run."));
        if (item.buildingId() != null) {
            blockScope.check(item.buildingId());
            RunStore.Block block = runs.block(run.id(), item.buildingId(), true).orElseThrow();
            if (!EDITABLE_BLOCK.contains(block.status())) {
                throw ApiException.conflict("BLOCK_SUBMITTED", "This Block is with the Manager; it cannot change now.");
            }
        }
        if (waitlist) {
            update(item.id(), null, item.buildingId(), null, "WAITLIST", true, "Moved to the waitlist by " + user.name());
            audit("Waitlisted", run, app);
            recount(run.id());
            return new Resolved(app.code(), null, true, true);
        }
        if (optionKey == null || optionKey.isBlank()) {
            throw FieldErrors.single("optionKey", "Choose how to resolve the conflict.");
        }
        String key = optionKey.trim();
        if (key.equals("KEEP")) {
            if (item.bedId() == null) {
                throw FieldErrors.single("optionKey", "There is no Bed to keep. Choose another option.");
            }
            update(item.id(), item.bedId(), item.buildingId(), item.fit(), key, false, "Kept by " + user.name());
            audit("Kept", run, app);
            return new Resolved(app.code(), bedCode(item.bedId()), true, false);
        }
        long[] kind = kind(key, app);
        AssignmentEngine engine = engines.engine(run.termId(), run.snapshotId(), run.id(), app.applicationId());
        AssignmentEngine.Applicant applicant = engines.applicants(List.of(app)).getFirst();
        AssignmentEngine.Placement placed = engine.placeSingle(applicant, kind[0], kind[1])
                .orElseThrow(() -> ApiException.conflict("NO_BED_LEFT",
                        "No free Bed of that kind is left. Choose another option or the waitlist."));
        if (placed.buildingId() != null) {
            runs.block(run.id(), placed.buildingId(), false).filter(b -> !EDITABLE_BLOCK.contains(b.status()))
                    .ifPresent(b -> {
                        throw ApiException.conflict("BLOCK_SUBMITTED", "The only free Bed of that kind is in a Block "
                                + "already committed. Choose another option or the waitlist.");
                    });
        }
        if (placed.buildingId() != null && !Objects.equals(placed.buildingId(), item.buildingId())) {
            jdbc.sql("INSERT INTO asg_run_block (run_id, building_id) VALUES (:run, :b) ON CONFLICT DO NOTHING")
                    .param("run", run.id()).param("b", placed.buildingId()).update();
        }
        update(item.id(), placed.bedId(), placed.buildingId(), placed.fit(), key, false,
                "Placed in " + typeName(kind[0]) + " · " + className(kind[1]) + " by " + user.name());
        audit("Placed", run, app);
        recount(run.id());
        return new Resolved(app.code(), bedCode(placed.bedId()), true, false);
    }

    // ---------------------------------------------------------------- submit, approve, return

    /**
     * The Manager commits a Block's proposal ("Commit Block" on the screen): it is checked, marked submitted
     * and approved in the same transaction, since Managers run the assignment themselves (ADR-19).
     */
    @Transactional
    public Approved submit(String runCode, String blockCode) {
        AuthenticatedUser user = currentUser.require(Permission.RUN_ASSIGNMENT);
        RunStore.Run run = editableRun(runCode);
        long building = building(blockCode);
        RunStore.Block block = runs.block(run.id(), building, true)
                .orElseThrow(() -> ApiException.notFound("Block " + blockCode + " has nothing in this run."));
        if (!EDITABLE_BLOCK.contains(block.status())) {
            throw ApiException.conflict("BLOCK_SUBMITTED", "Block " + blockCode + " was already submitted.");
        }
        List<Long> taken = jdbc.sql("""
                SELECT i.id FROM asg_proposal_item i
                JOIN asg_allocation a ON a.bed_id = i.bed_id AND a.term_id = :term AND a.status IN ('HELD', 'ACTIVE')
                WHERE i.run_id = :run AND i.building_id = :b AND NOT i.waitlisted
                """).param("term", run.termId()).param("run", run.id()).param("b", building).query(Long.class).list();
        if (!taken.isEmpty()) {
            // Beds taken since the run (a move, another run): those items become conflicts to resolve (BE-ASG-04).
            separately.executeWithoutResult(s -> jdbc.sql("""
                    UPDATE asg_proposal_item SET bed_id = NULL, issue_code = 'NO_BED', issue_tone = 'WARNING',
                           resolved = FALSE, resolution_key = NULL, reason = 'The proposed Bed was taken since the run'
                    WHERE id IN (:ids)
                    """).param("ids", taken).update());
            throw ApiException.conflict("CONFLICTS_LEFT", taken.size() + (taken.size() == 1 ? " proposed Bed was"
                    : " proposed Beds were") + " taken since the run. Resolve them in Block " + blockCode
                    + " and commit again.");
        }
        long open = runs.items(run.id()).stream()
                .filter(i -> Objects.equals(i.buildingId(), building) && i.blocking()).count();
        if (open > 0) {
            throw ApiException.conflict("CONFLICTS_LEFT", "Resolve the " + open + (open == 1 ? " conflict" : " conflicts")
                    + " in Block " + blockCode + " before you submit it.");
        }
        Timestamp now = Timestamp.from(Instant.now(clock));
        jdbc.sql("""
                UPDATE asg_run_block SET status = 'SUBMITTED', submitted_by = :by, submitted_at = :now, comment = NULL,
                       version = version + 1
                WHERE run_id = :run AND building_id = :b
                """).param("by", user.userId()).param("now", now).param("run", run.id()).param("b", building).update();
        jdbc.sql("UPDATE asg_run SET status = 'IN_REVIEW', version = version + 1 WHERE id = :id AND status = 'PROPOSED'")
                .param("id", run.id()).update();
        audit.record("PROPOSAL_SUBMITTED", AuditLog.Tone.INFO, "Assignment run", run.id(),
                run.code() + " · Block " + blockCode, null);
        return approve(runCode, blockCode);
    }

    /**
     * The Manager approves: the Block's placements become HELD Allocations, all or nothing. They hold their Beds but
     * stay invisible (no Invoice, no notification, the Application stays Approved) until the round is published
     * ({@link RoundPublication}); students left out are settled then too.
     *
     * @return {@code allocated}: Beds held; {@code waitlisted}: students left out (names kept for the web until PR 4)
     */
    @Transactional
    public Approved approve(String runCode, String blockCode) {
        AuthenticatedUser user = currentUser.require(Permission.APPROVE_ASSIGNMENT);
        RunStore.Run run = runs.run(runCode).filter(r -> r.kind().equals("REAL"))
                .orElseThrow(() -> ApiException.notFound("This run does not exist."));
        long building = building(blockCode);
        RunStore.Block block = runs.block(run.id(), building, true)
                .orElseThrow(() -> ApiException.notFound("Block " + blockCode + " has nothing in this run."));
        if (!block.status().equals("SUBMITTED")) {
            throw ApiException.conflict("NOT_SUBMITTED", "Block " + blockCode + " is not waiting for approval.");
        }
        // Commits of two Blocks wait for each other, so the last one sees every Block committed and closes the run.
        runs.run(run.id(), true);
        List<RunStore.Item> items = runs.items(run.id()).stream()
                .filter(i -> Objects.equals(i.buildingId(), building)).toList();
        Map<Long, Applications.Candidate> apps = applications.find(items.stream().map(RunStore.Item::applicationId).toList());
        Instant now = Instant.now(clock);
        int held = 0;
        int leftOut = 0;
        for (RunStore.Item item : items) {
            Applications.Candidate app = apps.get(item.applicationId());
            if (app == null || !app.status().equals("APPROVED")) {
                continue; // cancelled or changed since the run
            }
            if (item.waitlisted() || item.bedId() == null) {
                leftOut++;
                continue;
            }
            jdbc.sql("""
                    INSERT INTO asg_allocation (term_id, application_id, student_id, bed_id, source, run_id, allocated_at,
                                                allocated_by, status)
                    VALUES (:term, :app, :student, :bed, 'ASSIGNMENT', :run, :now, :by, 'HELD')
                    """)
                    .param("term", run.termId()).param("app", app.applicationId()).param("student", app.studentId())
                    .param("bed", item.bedId()).param("run", run.id()).param("now", Timestamp.from(now))
                    .param("by", user.userId())
                    .update();
            held++;
        }
        Timestamp at = Timestamp.from(now);
        jdbc.sql("""
                UPDATE asg_run_block SET status = 'COMMITTED', decided_by = :by, decided_at = :now, committed_at = :now,
                       version = version + 1
                WHERE run_id = :run AND building_id = :b
                """).param("by", user.userId()).param("now", at).param("run", run.id()).param("b", building).update();
        if (runs.blocks(run.id()).stream().allMatch(b -> b.status().equals("COMMITTED"))) {
            jdbc.sql("UPDATE asg_run SET status = 'COMMITTED', stage = 5, version = version + 1 WHERE id = :id")
                    .param("id", run.id()).update();
        }
        audit.record("PROPOSAL_APPROVED", AuditLog.Tone.SUCCESS, "Assignment run", run.id(),
                run.code() + " · Block " + blockCode, Map.of("held", held, "leftOut", leftOut, "round", run.round()));
        return new Approved(held, leftOut);
    }


    @Transactional
    public void returnToStaff(String runCode, String blockCode, String comment) {
        AuthenticatedUser user = currentUser.require(Permission.APPROVE_ASSIGNMENT);
        if (comment == null || comment.isBlank()) {
            throw FieldErrors.single("comment", "Tell Staff what to change.");
        }
        RunStore.Run run = runs.run(runCode).filter(r -> r.kind().equals("REAL"))
                .orElseThrow(() -> ApiException.notFound("This run does not exist."));
        long building = building(blockCode);
        RunStore.Block block = runs.block(run.id(), building, true)
                .orElseThrow(() -> ApiException.notFound("Block " + blockCode + " has nothing in this run."));
        if (!block.status().equals("SUBMITTED")) {
            throw ApiException.conflict("NOT_SUBMITTED", "Block " + blockCode + " is not waiting for approval.");
        }
        jdbc.sql("""
                UPDATE asg_run_block SET status = 'RETURNED', decided_by = :by, decided_at = :now, comment = :comment,
                       version = version + 1
                WHERE run_id = :run AND building_id = :b
                """).param("by", user.userId()).param("now", Timestamp.from(Instant.now(clock)))
                .param("comment", comment.trim()).param("run", run.id()).param("b", building).update();
        audit.record("PROPOSAL_RETURNED", AuditLog.Tone.WARNING, "Assignment run", run.id(),
                run.code() + " · Block " + blockCode, Map.of("comment", comment.trim()));
    }

    // ---------------------------------------------------------------- helpers

    private RunStore.Run editableRun(String runCode) {
        RunStore.Run run = runs.run(runCode).orElseThrow(() -> ApiException.notFound("This run does not exist."));
        if (run.kind().equals("DRY_RUN")) {
            throw ApiException.conflict("DRY_RUN", "A dry run is a preview: it cannot be changed or submitted.");
        }
        if (!OPEN_RUN.contains(run.status())) {
            throw ApiException.conflict("RUN_CLOSED", "This run is " + RunStore.statusLabel(run.status()).toLowerCase(Locale.ROOT)
                    + " and cannot change.");
        }
        return run;
    }

    private long building(String blockCode) {
        if (blockCode == null || blockCode.isBlank()) {
            throw FieldErrors.single("block", "Choose a Block.");
        }
        long id = blocks.findIdByCode(blockCode.trim())
                .orElseThrow(() -> ApiException.notFound("Block " + blockCode.trim() + " does not exist."));
        blockScope.check(id);
        return id;
    }

    /** {@code CLASS:3} → same Room Type, Class 3; {@code TYPE:2:3}; {@code SOLO} → the Application's own kind. */
    private static long[] kind(String key, Applications.Candidate app) {
        String[] parts = key.split(":");
        try {
            return switch (parts[0]) {
                case "SOLO" -> new long[] { app.roomTypeId(), app.roomClassId() };
                case "CLASS" -> new long[] { app.roomTypeId(), Long.parseLong(parts[1]) };
                case "TYPE" -> new long[] { Long.parseLong(parts[1]), Long.parseLong(parts[2]) };
                default -> throw FieldErrors.single("optionKey", "Choose one of the listed options.");
            };
        } catch (ArrayIndexOutOfBoundsException | NumberFormatException e) {
            throw FieldErrors.single("optionKey", "Choose one of the listed options.");
        }
    }

    private void update(long itemId, Long bedId, Long buildingId, BigDecimal fit, String key, boolean waitlisted,
            String reason) {
        jdbc.sql("""
                UPDATE asg_proposal_item SET bed_id = :bed, building_id = :building, fit = :fit, resolved = TRUE,
                       resolution_key = :key, waitlisted = :waitlisted, reason = :reason
                WHERE id = :id
                """)
                .param("bed", bedId).param("building", buildingId).param("fit", fit).param("key", key)
                .param("waitlisted", waitlisted).param("reason", reason).param("id", itemId).update();
    }

    private void recount(long runId) {
        jdbc.sql("""
                UPDATE asg_run SET proposed_count = (SELECT count(*) FROM asg_proposal_item WHERE run_id = :id AND bed_id IS NOT NULL),
                       waitlisted_count = (SELECT count(*) FROM asg_proposal_item WHERE run_id = :id AND waitlisted),
                       average_fit = (SELECT avg(fit) FROM asg_proposal_item WHERE run_id = :id AND fit IS NOT NULL),
                       version = version + 1
                WHERE id = :id
                """).param("id", runId).update();
    }

    private void audit(String what, RunStore.Run run, Applications.Candidate app) {
        audit.record("PROPOSAL_CONFLICT_RESOLVED", AuditLog.Tone.INFO, "Application", app.applicationId(), app.code(),
                Map.of("run", run.code(), "resolution", what));
    }

    private String bedCode(Long bedId) {
        return bedId == null ? null : inventory.beds(List.of(bedId)).values().stream()
                .map(Inventory.BedSlot::code).findFirst().orElse(null);
    }

    private String typeName(long id) {
        return catalog.roomTypes().stream().filter(t -> t.id() == id).map(Catalog.RoomTypeInfo::name).findFirst()
                .orElse("Room Type");
    }

    private String className(long id) {
        return catalog.roomClasses().stream().filter(c -> c.id() == id).map(Catalog.RoomClassInfo::name).findFirst()
                .orElse("Room Class");
    }

    static BigDecimal average(List<BigDecimal> fits) {
        List<BigDecimal> known = fits.stream().filter(Objects::nonNull).toList();
        if (known.isEmpty()) {
            return null;
        }
        return known.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(known.size()), 4, RoundingMode.HALF_UP);
    }

    /**
     * The Balance deadline of a commit: the Term's published "Balance due" milestone, so students get the date the
     * registration period announced, but never less than {@code minHours} from now (a commit just before it); a commit
     * after that milestone (Round 2, a late Block) gets the policy's days.
     */
    static Instant balanceDueAt(TermSummary term, Instant now, int balanceDays, int minHours) {
        Instant milestone = term == null ? null : term.balanceDueAt();
        if (milestone == null || !milestone.isAfter(now)) {
            return now.plus(Duration.ofDays(balanceDays));
        }
        Instant earliest = now.plus(Duration.ofHours(Math.max(1, minHours)));
        return milestone.isBefore(earliest) ? earliest : milestone;
    }

}
