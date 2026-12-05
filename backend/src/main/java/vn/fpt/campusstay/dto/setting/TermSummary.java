package vn.fpt.campusstay.dto.setting;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Settings public view of a published Term for other modules (Applications checks the
 * registration window with it). {@code GET /terms} maps it to its contract
 * item, which carries the id as a string (ADR-15).
 *
 * @param current          the Term the apps should show by default: the published Term whose stay
 *                         includes today, otherwise the next one to start
 * @param registrationOpen published and now inside the registration window
 * @param code             short internal code, e.g. {@code SP27}; used in Application and Invoice codes
 * @param roommateHours    how long an invited roommate has to answer
 */
public record TermSummary(
        long id,
        String name,
        boolean current,
        boolean registrationOpen,
        LocalDate stayStart,
        LocalDate stayEnd,
        Instant registrationOpensAt,
        Instant registrationClosesAt,
        Instant resultsPublishedAt,
        Instant balanceDueAt,
        LocalDate checkInStart,
        LocalDate checkInEnd,
        int depositWindowHours,
        String code,
        int roommateHours,
        Instant round2ClosesAt,
        Instant round2ResultsBy,
        Instant round1PublishedAt,
        Instant round2PublishedAt) {

    /** The round an Application made at {@code at} belongs to: Round 2 from Round-1 results on (spec 2026-12-04 §4). */
    public int roundAt(Instant at) {
        return round2ClosesAt != null && !at.isBefore(resultsPublishedAt) ? 2 : 1;
    }

    /** When registration of the round closes: nothing of the round is created or cancelled after it. */
    public Instant closesAt(int round) {
        return round == 2 && round2ClosesAt != null ? round2ClosesAt : registrationClosesAt;
    }

    public TermSummary withCurrent(boolean value) {
        return new TermSummary(id, name, value, registrationOpen, stayStart, stayEnd, registrationOpensAt,
                registrationClosesAt, resultsPublishedAt, balanceDueAt, checkInStart, checkInEnd, depositWindowHours,
                code, roommateHours, round2ClosesAt, round2ResultsBy, round1PublishedAt, round2PublishedAt);
    }
}
