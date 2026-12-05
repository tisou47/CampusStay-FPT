package vn.fpt.campusstay.event;

import java.time.Instant;

/**
 * Round 1 found no roommates or suitable Room for the student (Notifications: "No Room for you in Round 1 yet"):
 * they choose Round 2 or a full Deposit refund by {@code chooseBy}, the Term's Round-2 registration close.
 */
public record ApplicationNotPlaced(long applicationId, String applicationCode, long studentId, String termName,
        String reason, Instant chooseBy) {
}
