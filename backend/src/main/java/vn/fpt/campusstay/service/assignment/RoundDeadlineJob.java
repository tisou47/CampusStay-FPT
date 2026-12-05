package vn.fpt.campusstay.service.assignment;

import java.util.List;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.common.job.CatchUpJob;
import vn.fpt.campusstay.common.job.ScheduledJobs;

/** Every 15 minutes: Managers are warned once before a round's results deadline (spec 2026-12-04 §8). */
@Component
class RoundDeadlineJob implements CatchUpJob.Source {

    private final ScheduledJobs jobs;
    private final RoundPublication rounds;

    RoundDeadlineJob(ScheduledJobs jobs, RoundPublication rounds) {
        this.jobs = jobs;
        this.rounds = rounds;
    }

    @Scheduled(fixedDelayString = "${campusstay.asg.round-deadline-interval:15m}",
            initialDelayString = "${campusstay.asg.round-deadline-interval:15m}")
    void run() {
        jobs.runCounting("asg.round-deadline", rounds::warnDue);
    }

    @Override
    public List<CatchUpJob> catchUpJobs() {
        return List.of(new CatchUpJob("asg.round-deadline", 11, "Hạn công bố kết quả đợt", "Round results deadlines",
                rounds::warnDue));
    }
}
