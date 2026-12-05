package vn.fpt.campusstay.service.setting;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import vn.fpt.campusstay.dto.setting.TermSummary;

/** Settings public API for Terms. */
public interface TermCatalog {

    /** Published Terms, newest stay first. */
    List<TermSummary> publishedTerms();

    Optional<TermSummary> findPublished(long termId);

    /** The published Term whose registration window is open now, if any (one at a time by design). */
    Optional<TermSummary> openForRegistration();

    /**
     * The renewal milestones of a published Term N+1 (spec §5.1, M1–M7) with the published Term N just before it,
     * whose residents continue into it.
     *
     * @param previousCheckOutBy the day leavers of N must have checked out
     * @param reservedNewPercent the share of the Term's Beds kept for new students (D-29)
     */
    record Renewal(long termId, String name, String code, LocalDate stayStart, LocalDate checkInStart,
            long previousTermId, String previousName, LocalDate previousStayEnd, LocalDate previousCheckOutBy,
            Instant publishAt, Instant requestsOpenAt, Instant requestsCloseAt, Instant decisionsDueAt,
            Instant reconciliationDueAt, Instant feesIssueAt, Instant feesDueAt, BigDecimal reservedNewPercent) {
    }

    /**
     * Marks a round (1 or 2) of the Term's assignment published, in the caller's transaction; the row lock it takes
     * makes two publications of one round wait for each other. @return false when the round was already published
     */
    boolean markRoundPublished(long termId, int round, Instant at);

    /** Marks the Managers warned that a round's results are due, once. @return false when already warned */
    boolean markRoundWarned(long termId, int round, Instant at);

    /** The renewal milestones of a published Term; empty when it has none (the first Term) or none runs before it. */
    Optional<Renewal> renewal(long termId);

    /** Every published Term with renewal milestones, the latest stay first. */
    List<Renewal> renewals();
}
