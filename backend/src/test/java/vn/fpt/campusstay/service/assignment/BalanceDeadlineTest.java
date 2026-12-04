package vn.fpt.campusstay.service.assignment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import vn.fpt.campusstay.dto.setting.TermSummary;

/** The Balance deadline given at a commit or a Round-2 placement (QA B01, TC-ASG-703…704). */
class BalanceDeadlineTest {

    private static final Instant NOW = Instant.parse("2026-11-29T06:40:00Z");

    private static TermSummary term(Instant balanceDueAt) {
        return new TermSummary(1, "Spring 2027", false, false, LocalDate.of(2027, 1, 4), LocalDate.of(2027, 4, 25),
                null, null, null, balanceDueAt, null, null, 48, "SP27", 48, null, null, null, null);
    }

    /** TC-ASG-703: a commit before the Term's milestone gets the milestone, not the commit time plus the policy's days. */
    @Test
    void theTermsMilestoneWhileItIsAhead() {
        Instant milestone = Instant.parse("2026-12-28T16:00:00Z");
        assertThat(AssignmentService.balanceDueAt(term(milestone), NOW, 14, 72)).isEqualTo(milestone);
    }

    /** TC-ASG-718: a commit hours before the milestone still leaves the minimum time to pay (audit 04/12/2026). */
    @Test
    void atLeastTheMinimumHoursBeforeANearMilestone() {
        assertThat(AssignmentService.balanceDueAt(term(NOW.plusSeconds(2 * 3600)), NOW, 14, 72))
                .isEqualTo(NOW.plusSeconds(72 * 3600));
    }

    /** TC-ASG-704: once the milestone has passed (Round 2, a late Block), or with none, the policy's days count. */
    @Test
    void thePolicysDaysAfterTheMilestone() {
        Instant later = Instant.parse("2026-12-13T06:40:00Z");
        assertThat(AssignmentService.balanceDueAt(term(Instant.parse("2026-11-01T00:00:00Z")), NOW, 14, 72)).isEqualTo(later);
        assertThat(AssignmentService.balanceDueAt(term(null), NOW, 14, 72)).isEqualTo(later);
    }
}
