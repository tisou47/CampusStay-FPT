package vn.fpt.campusstay.event;

import java.time.Instant;

/** A Not-placed student has not chosen Round 2 or a refund yet (spec 2026-12-04 §8). */
public record NotPlacedReminder(long applicationId, String applicationCode, long studentId, String termName,
        Instant chooseBy) {
}
