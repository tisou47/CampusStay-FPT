package vn.fpt.campusstay.event;

import java.time.Instant;

/** A round of the assignment is not published close to its deadline (Notifications to the Managers). */
public record RoundResultsDue(long termId, String termName, int round, Instant deadline) {
}
