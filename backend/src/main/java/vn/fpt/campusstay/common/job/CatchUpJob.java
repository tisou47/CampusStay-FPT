package vn.fpt.campusstay.common.job;

import java.util.List;
import java.util.function.IntSupplier;

/**
 * A scheduled job the demo clock runs once after a jump (spec "demo clock" §5.3), in {@code order}: it goes through
 * {@link ScheduledJobs#runCounting}, so it never runs beside the same job started by the scheduler.
 *
 * @param labelVi what the job does, for the audience of a demo (Admin › Demo data)
 * @param run the job's work (without its lock: the demo clock runs it through {@link ScheduledJobs#runCountingWaiting});
 *            returns how many records it handled
 */
public record CatchUpJob(String name, int order, String labelVi, String labelEn, IntSupplier run) {

    /** A bean whose scheduled jobs the demo clock catches up. */
    public interface Source {
        List<CatchUpJob> catchUpJobs();
    }
}
