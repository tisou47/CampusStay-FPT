package vn.fpt.campusstay.service.request;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.service.assignment.Moves;
import vn.fpt.campusstay.service.assignment.Stays;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.setting.FeePolicy;
import vn.fpt.campusstay.service.setting.TermCatalog;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.service.setting.UtilityPolicy;
import vn.fpt.campusstay.event.SwapDecided;
import vn.fpt.campusstay.event.SwapInvited;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.dto.PageQuery;

/**
 * Next-Term Bed swaps (spec §6.10, spec 2026-12-05 §3.3): two continuing residents of the same gender agree to
 * exchange their next-Term Beds by a direct invitation (student code) between M2 and M3. A student sends one
 * invitation per Term (any outcome) and cannot change it; the sender may cancel it until M3, accepted or not. A student
 * may receive any number and accept one: the others to them close and their own invitation is cancelled. A student
 * never holds a live swap and a live room change together. Invitations still unanswered expire at M3. Staff decide from
 * M3 a swap inside their Block, and one across Blocks then goes to a Manager. The two next-Term Allocations exchange
 * Beds; each student pays the next Term's price of the Bed they get, so there is no price difference, charge or credit
 * (spec §8). Swaps are addressed as {@code SW-000012}.
 */
@Service
public class SwapService {

    public record Created(String id) {
    }

    /** @param termPrice the next Term's price of the Bed (what its holder pays for the next Term) */
    public record Side(String room, String bed, String roomTypeName, String roomClassName, String block, long termPrice) {
    }

    public record Invitation(String id, String status, Instant expiresAt, boolean crossBlock, String termName,
            Side give, Side get) {
    }

    public record Person(String name, String studentCode, String room, String bed, String roomTypeName,
            String roomClassName) {
    }

    public record Check(String label, boolean passed) {
    }

    public record Decision(String by, Instant at, String reason) {
    }

    public record SwapItem(String id, String kind, Instant agreedAt, boolean crossBlock, String status, Person a,
            Person b, List<Check> checks, Decision decision, Instant dueAt) {
    }

    public record SwapPage(List<SwapItem> items, long total, RoomChangeService.Window window) {
    }

    record Swap(long id, long termId, String kind, long aStudentId, long aAllocationId, long bAllocationId, String status,
            boolean crossBlock, String reason, Instant expiresAt, Instant agreedAt,
            Long decidedBy, Instant decidedAt, String decisionReason, long aBuildingId, long bBuildingId,
            Instant createdAt) {

        String code() {
            return SwapService.code(id);
        }

        boolean open() {
            return status.equals("INVITED") || status.equals("PENDING") || status.equals("TO_MANAGER");
        }
    }

    private static final Map<String, String> STATUSES = Map.of("INVITED", "Invited", "DECLINED", "Declined",
            "EXPIRED", "Expired", "PENDING", "Waiting for Staff", "TO_MANAGER", "To Manager", "APPROVED", "Approved",
            "REJECTED", "Rejected", "CANCELLED", "Cancelled");
    private static final Map<String, String> KINDS = Map.of("DIRECT", "Direct");
    private static final String ONE_SENT = "You already sent a swap invitation this Term. Only one is allowed.";
    private static final String ROOM_CHANGE_FIRST = "You have a room change in progress. Cancel it before you swap.";
    private static final String ALREADY_AGREED = "You already agreed to a swap this Term.";
    private static final String CANNOT_SWAP = "This student cannot swap with you.";

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final TermCatalog terms;
    private final FeePolicy fees;
    private final UtilityPolicy utility;
    private final Moves moves;
    private final Stays stays;
    private final UserDirectory users;
    private final Billing billing;
    private final NextTermContext context;
    private final RoomChangeService roomChanges;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;
    private final Clock clock;

    public SwapService(JdbcClient jdbc, CurrentUser currentUser, BlockScope blockScope, TermCatalog terms,
            FeePolicy fees, UtilityPolicy utility, Moves moves, Stays stays,
            UserDirectory users, Billing billing, NextTermContext context, RoomChangeService roomChanges,
            ApplicationEventPublisher events, AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.terms = terms;
        this.fees = fees;
        this.utility = utility;
        this.moves = moves;
        this.stays = stays;
        this.users = users;
        this.billing = billing;
        this.context = context;
        this.roomChanges = roomChanges;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- direct swap

    @Transactional
    public Created direct(String studentCode, String reason) {
        AuthenticatedUser me = currentUser.require(Role.STUDENT);
        NextTermContext.Filing mine = filing(me.userId());
        Moves.Placement other = Optional.ofNullable(studentCode).map(String::trim).filter(c -> !c.isEmpty())
                .flatMap(users::studentByCode)
                .filter(s -> s.userId() != me.userId())
                .flatMap(s -> stays.nextTerm(s.userId(), mine.window().termId()))
                .flatMap(n -> moves.placement(n.allocationId()))
                .filter(p -> p.active() && p.gender().equals(mine.placement().gender()))
                .orElseThrow(() -> FieldErrors.single("studentCode", CANNOT_SWAP));
        if (reason != null && reason.length() > 500) {
            throw FieldErrors.single("reason", "Keep the reason under 500 characters.");
        }
        long term = mine.window().termId();
        if (sent(me.userId(), term)) {
            throw ApiException.conflict("ALREADY_FILED", ONE_SENT);
        }
        if (roomChanges.holdsLiveRoomChange(me.userId(), term)) {
            throw ApiException.conflict("ALREADY_FILED", ROOM_CHANGE_FIRST);
        }
        if (agreed(me.userId(), term)) {
            throw ApiException.conflict("ALREADY_FILED", ALREADY_AGREED);
        }
        return new Created(invite(me, mine, other, reason == null || reason.isBlank() ? null : reason.trim()).code());
    }

    /**
     * The sender cancels their invitation until M3, while it is waiting for an answer or after it was accepted; it still
     * counts as their one invitation of the Term.
     */
    @Transactional
    public void cancel(String id) {
        long me = currentUser.require(Role.STUDENT).userId();
        Swap s = find(id, true).filter(x -> x.aStudentId() == me).orElseThrow(SwapService::notFound);
        if (!s.status().equals("INVITED") && !s.status().equals("PENDING")) {
            throw ApiException.conflict("NOT_EDITABLE", "This swap is decided or closed, so it can no longer be cancelled.");
        }
        context.checkEditable(s.termId());
        Instant now = Instant.now(clock);
        jdbc.sql("""
                UPDATE req_swap SET status = 'CANCELLED', decision_reason = 'Cancelled by the sender.', decided_at = :now,
                       version = version + 1
                WHERE id = :id
                """).param("now", Timestamp.from(now)).param("id", s.id()).update();
        moves.placement(s.bAllocationId()).ifPresent(b ->
                events.publishEvent(new SwapDecided(s.id(), s.code(), b.studentId(), "cancelled")));
    }

    // ---------------------------------------------------------------- invitation

    @Transactional(readOnly = true)
    public Invitation invitation(String id) {
        long me = currentUser.require(Role.STUDENT).userId();
        Swap s = find(id, false).orElseThrow(SwapService::notFound);
        Map<Long, Moves.Placement> placed = moves.placements(List.of(s.aAllocationId(), s.bAllocationId()));
        Moves.Placement a = placed.get(s.aAllocationId());
        Moves.Placement b = placed.get(s.bAllocationId());
        boolean viewerIsA = a != null && a.studentId() == me;
        if (!viewerIsA && (b == null || b.studentId() != me)) {
            throw notFound();
        }
        Moves.Placement give = viewerIsA ? a : b;
        Moves.Placement get = viewerIsA ? b : a;
        return new Invitation(s.code(), STATUSES.get(s.status()), s.expiresAt(), s.crossBlock(),
                terms.findPublished(s.termId()).map(TermSummary::name).orElse(null), side(give), side(get));
    }

    /** The invited student accepts (the swap waits for Staff) or declines. */
    @Transactional
    public void respond(String id, Boolean accept) {
        if (accept == null) {
            throw FieldErrors.single("accept", "Accept or decline the swap.");
        }
        long me = currentUser.require(Role.STUDENT).userId();
        Swap s = find(id, true).orElseThrow(SwapService::notFound);
        Map<Long, Moves.Placement> placed = moves.placements(List.of(s.aAllocationId(), s.bAllocationId()));
        Moves.Placement a = placed.get(s.aAllocationId());
        Moves.Placement b = placed.get(s.bAllocationId());
        if (b == null || b.studentId() != me) {
            throw notFound();
        }
        Instant now = Instant.now(clock);
        if (!s.status().equals("INVITED") || !s.expiresAt().isAfter(now)) {
            throw ApiException.conflict("INVITATION_CLOSED", "This swap invitation is no longer open.");
        }
        if (accept && (a == null || !a.active() || !b.active())) {
            throw ApiException.conflict("ALLOCATION_ENDED", "One of you no longer holds the Bed.");
        }
        if (accept && roomChanges.holdsLiveRoomChange(me, s.termId())) {
            throw ApiException.conflict("ALREADY_FILED", ROOM_CHANGE_FIRST);
        }
        if (accept && agreed(me, s.termId())) {
            throw ApiException.conflict("ALREADY_FILED", ALREADY_AGREED);
        }
        jdbc.sql("UPDATE req_swap SET status = :status, agreed_at = :at, version = version + 1 WHERE id = :id")
                .param("status", accept ? "PENDING" : "DECLINED").param("at", accept ? Timestamp.from(now) : null)
                .param("id", s.id()).update();
        if (a != null) {
            events.publishEvent(new SwapDecided(s.id(), s.code(), a.studentId(), accept ? "accepted" : "declined"));
        }
        if (accept) {
            acceptedOne(s, me, now);
        }
    }

    /**
     * The invitee accepted one swap (spec §9 E): the other invitations to them close and the invitation they sent, if
     * any, is cancelled.
     */
    private void acceptedOne(Swap accepted, long me, Instant now) {
        List<Long> mine = moves.allocationsOf(me);
        List<Swap> closing = jdbc.sql("""
                SELECT * FROM req_swap
                WHERE id <> :id AND term_id = :t
                  AND ((b_allocation_id IN (:mine) AND status = 'INVITED')
                    OR (a_student_id = :me AND status IN ('INVITED', 'PENDING', 'TO_MANAGER')))
                FOR UPDATE
                """).param("id", accepted.id()).param("t", accepted.termId()).param("mine", mine).param("me", me)
                .query(SwapService::swap).list();
        for (Swap o : closing) {
            boolean own = o.aStudentId() == me;
            jdbc.sql("""
                    UPDATE req_swap SET status = 'CANCELLED', decision_reason = :why, decided_at = :now,
                           version = version + 1
                    WHERE id = :id
                    """).param("why", own ? "Cancelled: you accepted another swap." : "Closed: the student accepted another swap.")
                    .param("now", Timestamp.from(now)).param("id", o.id()).update();
            long other = own ? o.bAllocationId() : o.aAllocationId();
            moves.placement(other).ifPresent(p ->
                    events.publishEvent(new SwapDecided(o.id(), o.code(), p.studentId(), own ? "cancelled" : "declined")));
        }
    }

    // ---------------------------------------------------------------- Staff and Manager

    /**
     * @param termId the next Term; null = the latest open requests window
     * @param kind   Direct or Board match; {@code status} a status label
     */
    @Transactional(readOnly = true)
    public SwapPage queue(Long termId, String block, String kind, String status, PageQuery page) {
        currentUser.require(Permission.DECIDE_ROOM_CHANGES); // BE-OPS-10
        Set<Long> scope = blockScope.resolve(block).ids();
        long term = roomChanges.queueTerm(termId);
        Map<String, Object> params = new HashMap<>();
        params.put("term", term);
        params.put("scope", List.copyOf(scope));
        StringBuilder where = new StringBuilder(
                " WHERE term_id = :term AND (a_building_id IN (:scope) OR b_building_id IN (:scope))");
        if (kind != null && !kind.isBlank()) {
            where.append(" AND kind = :kind");
            params.put("kind", code(KINDS, kind, "kind", "Choose Direct."));
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND status = :status");
            params.put("status", code(STATUSES, status, "status", "Choose a valid status."));
        }
        long total = jdbc.sql("SELECT count(*) FROM req_swap" + where).params(params).query(Long.class).single();
        params.put("limit", page.limit());
        params.put("offset", page.offset());
        List<Swap> rows = jdbc.sql("SELECT * FROM req_swap" + where + """
                 ORDER BY (status IN ('PENDING', 'TO_MANAGER')) DESC, coalesce(agreed_at, created_at) DESC, id DESC
                 LIMIT :limit OFFSET :offset
                """).params(params).query(SwapService::swap).list();
        Map<Long, Moves.Placement> placed = moves.placements(rows.stream()
                .flatMap(s -> Stream.of(s.aAllocationId(), s.bAllocationId())).toList());
        Map<Long, UserDirectory.Student> students = users.students(placed.values().stream()
                .map(Moves.Placement::studentId).collect(Collectors.toSet()));
        Map<Long, String> deciders = users.displayNames(rows.stream().map(Swap::decidedBy).filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        RoomChangeService.Names names = roomChanges.names();
        Optional<Stays.Window> window = context.window(term);
        List<SwapItem> items = rows.stream().map(s -> {
            Moves.Placement a = placed.get(s.aAllocationId());
            Moves.Placement b = placed.get(s.bAllocationId());
            return new SwapItem(s.code(), KINDS.get(s.kind()), s.agreedAt(), s.crossBlock(), STATUSES.get(s.status()),
                    person(a, students, names), person(b, students, names), checks(a, b),
                    s.decidedAt() == null ? null : new Decision(deciders.get(s.decidedBy()), s.decidedAt(),
                            s.decisionReason()),
                    window.map(Stays.Window::decisionsDueAt).orElse(null));
        }).toList();
        return new SwapPage(items, total, window.map(RoomChangeService::window).orElse(null));
    }

    /**
     * Staff decide an agreed swap; a swap across Blocks then waits for a Manager, who decides it last. Approval
     * exchanges the two next-Term Beds; nothing is charged or credited.
     */
    @Transactional
    public void decide(String id, String decision, String reason) {
        AuthenticatedUser user = currentUser.require(Permission.DECIDE_ROOM_CHANGES);
        Swap s = find(id, true).orElseThrow(SwapService::notFound);
        Set<Long> scope = blockScope.resolve(null).ids();
        if (!scope.contains(s.aBuildingId()) && !scope.contains(s.bBuildingId())) {
            throw ApiException.forbidden("BLOCK_OUT_OF_SCOPE", "You do not have access to this Block.");
        }
        boolean manager = user.is(Role.MANAGER);
        if (s.status().equals("TO_MANAGER") && !manager) {
            throw ApiException.forbidden("MANAGER_DECIDES", "A swap between Blocks is decided by a Manager.");
        }
        if (!s.status().equals("PENDING") && !s.status().equals("TO_MANAGER")) {
            throw ApiException.conflict("ALREADY_DECIDED", "This swap is not waiting for a decision.");
        }
        context.checkDeciding(s.termId());
        Instant now = Instant.now(clock);
        Map<Long, Moves.Placement> placed = moves.placements(List.of(s.aAllocationId(), s.bAllocationId()));
        Moves.Placement a = placed.get(s.aAllocationId());
        Moves.Placement b = placed.get(s.bAllocationId());
        String d = decision == null ? "" : decision.trim();
        if (d.equalsIgnoreCase("rejected")) {
            String why = reason == null || reason.isBlank()
                    ? (manager ? "Rejected by a Manager" : "Rejected by Staff") : reason.trim();
            jdbc.sql("""
                    UPDATE req_swap SET status = 'REJECTED', decided_by = :by, decided_at = :now, decision_reason = :why,
                           version = version + 1
                    WHERE id = :id
                    """).param("by", user.userId()).param("now", Timestamp.from(now)).param("why", why)
                    .param("id", s.id()).update();
            audit.record("SWAP_REJECTED", AuditLog.Tone.WARNING, "Swap", s.id(), s.code(), Map.of("reason", why));
            notifyBoth(s, a, b, "rejected");
            return;
        }
        if (!d.equalsIgnoreCase("approved")) {
            throw FieldErrors.single("decision", "Choose Approved or Rejected.");
        }
        if (checks(a, b).stream().anyMatch(c -> !c.passed())) {
            throw ApiException.conflict("SWAP_CHECKS_FAILED", "The swap does not pass the rule check any more.");
        }
        if (s.crossBlock() && s.status().equals("PENDING") && !manager) {
            jdbc.sql("""
                    UPDATE req_swap SET status = 'TO_MANAGER', staff_decided_by = :by, staff_decided_at = :now,
                           version = version + 1
                    WHERE id = :id
                    """).param("by", user.userId()).param("now", Timestamp.from(now)).param("id", s.id()).update();
            audit.record("SWAP_TO_MANAGER", AuditLog.Tone.INFO, "Swap", s.id(), s.code(), null);
            return;
        }
        // Decided (and the others closed with the swap's own wording) before the swap, so the AllocationMoved
        // listener finds nothing left to close (BE-2ND-06).
        jdbc.sql("""
                UPDATE req_swap SET status = 'APPROVED', decided_by = :by, decided_at = :now, version = version + 1
                WHERE id = :id
                """).param("by", user.userId()).param("now", Timestamp.from(now)).param("id", s.id()).update();
        closeOthers(s, now);
        moves.swap(s.aAllocationId(), s.bAllocationId(), user.userId());
        audit.record("SWAP_APPROVED", AuditLog.Tone.SUCCESS, "Swap", s.id(), s.code(),
                Map.of("a", a.bedCode(), "b", b.bedCode(), "term",
                        terms.findPublished(s.termId()).map(TermSummary::name).orElse("")));
        notifyBoth(s, a, b, "approved");
    }

    /**
     * The two next-Term Beds changed hands: other swaps and room change requests made from them are
     * closed (their Bed is not that one any more).
     */
    private void closeOthers(Swap s, Instant now) {
        List<Long> both = List.of(s.aAllocationId(), s.bAllocationId());
        jdbc.sql("""
                UPDATE req_swap SET status = 'CANCELLED', decision_reason = 'The next-Term Bed changed.',
                       decided_at = :now, version = version + 1
                WHERE id <> :id AND (a_allocation_id IN (:both) OR b_allocation_id IN (:both))
                  AND status IN ('INVITED', 'PENDING', 'TO_MANAGER')
                """).param("now", Timestamp.from(now)).param("id", s.id()).param("both", both).update();
        jdbc.sql("""
                UPDATE req_room_change SET status = 'CANCELLED', decided_at = :now,
                       decision_note = 'Cancelled: the next-Term Bed changed by a swap.', version = version + 1
                WHERE allocation_id IN (:both) AND status IN ('SUBMITTED', 'PENDING')
                """).param("now", Timestamp.from(now)).param("both", both).update();
    }

    // ---------------------------------------------------------------- student's requests screen

    @Transactional(readOnly = true)
    public List<RoomChangeService.StudentItem> ofStudent(long studentId, Long termId) {
        List<Long> mine = moves.allocationsOf(studentId);
        if (mine.isEmpty()) {
            return List.of();
        }
        List<Swap> rows = jdbc.sql("SELECT * FROM req_swap WHERE (a_allocation_id IN (:mine) OR b_allocation_id IN (:mine))"
                + (termId != null ? " AND term_id = :term" : "") + " ORDER BY created_at DESC")
                .params(termId != null ? Map.of("mine", mine, "term", termId) : Map.of("mine", mine))
                .query(SwapService::swap).list();
        Map<Long, Moves.Placement> placed = moves.placements(rows.stream()
                .flatMap(s -> Stream.of(s.aAllocationId(), s.bAllocationId())).toList());
        Map<Long, String> termNames = terms.publishedTerms().stream()
                .collect(Collectors.toMap(TermSummary::id, TermSummary::name));
        Instant now = Instant.now(clock);
        return rows.stream().map(s -> {
            boolean iAmB = mine.contains(s.bAllocationId());
            Moves.Placement other = placed.get(iAmB ? s.aAllocationId() : s.bAllocationId());
            String summary = termNames.getOrDefault(s.termId(), "") + " · Swap with Room "
                    + (other == null ? "?" : other.room() + " · Bed " + other.bed());
            boolean open = iAmB && s.status().equals("INVITED") && s.expiresAt().isAfter(now);
            boolean canChange = !iAmB && (s.status().equals("INVITED") || s.status().equals("PENDING"))
                    && context.window(s.termId()).map(w -> w.filing(now)).orElse(false);
            return new RoomChangeService.StudentItem(s.code(), "Swap", summary, s.createdAt(), STATUSES.get(s.status()),
                    s.decidedAt() == null ? null : new RoomChangeService.StudentDecision(
                            s.decisionReason() != null ? s.decisionReason() : STATUSES.get(s.status()), s.decidedAt()),
                    null, open ? s.code() : null, canChange);
        }).toList();
    }

    /** Invitations still unanswered at M3 (their expiry) expire. */
    @Transactional
    public int expire() {
        Timestamp now = Timestamp.from(Instant.now(clock));
        return jdbc.sql("""
                UPDATE req_swap SET status = 'EXPIRED', version = version + 1
                WHERE status = 'INVITED' AND expires_at <= :now
                """).param("now", now).update();
    }

    /** Open swaps of the Term (the requests window and its blockers). */
    long openCount(long termId) {
        return jdbc.sql("""
                SELECT count(*) FROM req_swap WHERE term_id = :t AND status IN ('PENDING', 'TO_MANAGER')
                """).param("t", termId).query(Long.class).single();
    }

    /**
     * A next-Term Allocation was cancelled (Assignment's transaction): swaps made from it close, an
     * invitation still waiting for an answer included.
     */
    void allocationCancelled(long allocationId, Instant now) {
        jdbc.sql("""
                UPDATE req_swap SET status = 'CANCELLED', decision_reason = 'The student does not continue next Term.',
                       decided_at = :now, version = version + 1
                WHERE (a_allocation_id = :a OR b_allocation_id = :a) AND status IN ('INVITED', 'PENDING', 'TO_MANAGER')
                """).param("now", Timestamp.from(now)).param("a", allocationId).update();
    }

    /** The Allocation moved to another Bed: the swaps made from it close (BE-2ND-06). */
    void allocationMoved(long allocationId, Instant now) {
        jdbc.sql("""
                UPDATE req_swap SET status = 'CANCELLED', decision_reason = 'The next-Term Bed changed.',
                       decided_at = :now, version = version + 1
                WHERE (a_allocation_id = :a OR b_allocation_id = :a) AND status IN ('INVITED', 'PENDING', 'TO_MANAGER')
                """).param("now", Timestamp.from(now)).param("a", allocationId).update();
    }

    // ---------------------------------------------------------------- helpers

    /** The student files in an open window and holds a Bed for the next Term. */
    private NextTermContext.Filing filing(long studentId) {
        return context.filing(studentId);
    }

    private Swap invite(AuthenticatedUser me, NextTermContext.Filing filing, Moves.Placement other, String reason) {
        if (utility.blockChangesWhenOverdue() && billing.hasOverdueInvoice(me.userId())) {
            throw ApiException.conflict("OVERDUE_INVOICE", "Pay your overdue Invoice before you ask for a swap.");
        }
        Moves.Placement mine = filing.placement();
        Instant now = Instant.now(clock);
        Instant expires = filing.window().closesAt(); // an invitation stays open until M3
        long id;
        try {
            id = jdbc.sql("""
                    INSERT INTO req_swap (term_id, kind, a_student_id, a_allocation_id, b_allocation_id, cross_block,
                                          price_difference, reason, expires_at, a_building_id, b_building_id, created_at)
                    VALUES (:term, 'DIRECT', :me, :a, :b, :cross, 0, :reason, :expires, :aBlock, :bBlock, :now)
                    RETURNING id
                    """)
                    .param("term", mine.termId()).param("me", me.userId())
                    .param("a", mine.allocationId()).param("b", other.allocationId())
                    .param("cross", mine.buildingId() != other.buildingId()).param("reason", reason)
                    .param("expires", Timestamp.from(expires)).param("aBlock", mine.buildingId())
                    .param("bBlock", other.buildingId()).param("now", Timestamp.from(now))
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("ALREADY_FILED", ONE_SENT);
        }
        events.publishEvent(new SwapInvited(id, code(id), other.studentId(), me.name(), expires));
        return find(String.valueOf(id), false).orElseThrow();
    }

    /** The student sent a swap invitation in the Term, whatever became of it (one per Term). */
    private boolean sent(long studentId, long termId) {
        return jdbc.sql("SELECT count(*) FROM req_swap WHERE a_student_id = :s AND term_id = :t")
                .param("s", studentId).param("t", termId).query(Long.class).single() > 0;
    }

    /** The student accepted a swap of the Term that is still waiting for a decision. */
    private boolean agreed(long studentId, long termId) {
        List<Long> mine = moves.allocationsOf(studentId);
        return !mine.isEmpty() && jdbc.sql("""
                SELECT count(*) FROM req_swap
                WHERE term_id = :t AND b_allocation_id IN (:mine) AND status IN ('PENDING', 'TO_MANAGER')
                """).param("t", termId).param("mine", mine).query(Long.class).single() > 0;
    }

    /** The rule check Staff see: both still hold continuing next-Term Beds and owe nothing overdue. */
    private List<Check> checks(Moves.Placement a, Moves.Placement b) {
        boolean hold = a != null && b != null && a.active() && b.active();
        Map<Long, Stays.NextTerm> next = hold ? stays.nextTerms(List.of(a.allocationId(), b.allocationId())) : Map.of();
        boolean continuing = hold && next.size() == 2;
        boolean noOverdue = a != null && b != null && !billing.hasOverdueInvoice(a.studentId())
                && !billing.hasOverdueInvoice(b.studentId());
        return List.of(new Check("Both students still hold their next-Term Beds", hold),
                new Check("Both students continue next Term", continuing),
                new Check("No overdue Invoice", noOverdue));
    }

    private void notifyBoth(Swap s, Moves.Placement a, Moves.Placement b, String decision) {
        for (Moves.Placement p : new Moves.Placement[] { a, b }) {
            if (p != null) {
                events.publishEvent(new SwapDecided(s.id(), s.code(), p.studentId(), decision));
            }
        }
    }

    private long price(Moves.Placement p) {
        return fees.termPrice(p.termId(), p.roomTypeId(), p.roomClassId()).orElse(0);
    }

    private Side side(Moves.Placement p) {
        if (p == null) {
            return null;
        }
        RoomChangeService.Names names = roomChanges.names();
        return new Side(p.room(), p.bed(), names.type(p.roomTypeId()), names.roomClass(p.roomClassId()),
                "Block " + p.block(), price(p));
    }

    private static Person person(Moves.Placement p, Map<Long, UserDirectory.Student> students,
            RoomChangeService.Names names) {
        if (p == null) {
            return null;
        }
        UserDirectory.Student s = students.get(p.studentId());
        return new Person(s == null ? null : s.name(), s == null ? null : s.studentCode(), p.room(), p.bed(),
                names.type(p.roomTypeId()), names.roomClass(p.roomClassId()));
    }

    private Optional<Swap> find(String id, boolean lock) {
        return parseId(id == null ? null : id.trim().replaceFirst("(?i)^SW-", ""))
                .flatMap(n -> jdbc.sql("SELECT * FROM req_swap WHERE id = :id" + (lock ? " FOR UPDATE" : ""))
                        .param("id", n).query(SwapService::swap).optional());
    }

    private static Optional<Long> parseId(String value) {
        if (value == null || value.isBlank() || value.length() > 18 || !value.chars().allMatch(Character::isDigit)) {
            return Optional.empty();
        }
        return Optional.of(Long.parseLong(value));
    }

    private static String code(Map<String, String> labels, String value, String field, String message) {
        return labels.entrySet().stream().filter(e -> e.getValue().equalsIgnoreCase(value.trim())
                || e.getKey().equalsIgnoreCase(value.trim().replace(' ', '_'))).map(Map.Entry::getKey).findFirst()
                .orElseThrow(() -> FieldErrors.single(field, message));
    }

    static String code(long id) {
        return "SW-" + String.format(Locale.ROOT, "%06d", id);
    }

    private static ApiException notFound() {
        return ApiException.notFound("This swap does not exist.");
    }

    private static Swap swap(ResultSet rs, int i) throws SQLException {
        return new Swap(rs.getLong("id"), rs.getLong("term_id"), rs.getString("kind"), rs.getLong("a_student_id"),
                rs.getLong("a_allocation_id"), rs.getLong("b_allocation_id"), rs.getString("status"),
                rs.getBoolean("cross_block"), rs.getString("reason"),
                instant(rs, "expires_at"), instant(rs, "agreed_at"), rs.getObject("decided_by", Long.class),
                instant(rs, "decided_at"), rs.getString("decision_reason"), rs.getLong("a_building_id"),
                rs.getLong("b_building_id"), instant(rs, "created_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
