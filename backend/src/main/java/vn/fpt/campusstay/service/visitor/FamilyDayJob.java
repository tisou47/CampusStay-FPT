package vn.fpt.campusstay.service.visitor;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.common.job.CatchUpJob;
import vn.fpt.campusstay.common.job.ScheduledJobs;

/** Cancels the Family Day registrations of students who left the Block (R11) and reminds of guests past their time (R14). */
@Component
class FamilyDayJob implements CatchUpJob.Source {

    private static final Logger log = LoggerFactory.getLogger(FamilyDayJob.class);

    private final ScheduledJobs jobs;
    private final VisitorDeskService desk;

    FamilyDayJob(ScheduledJobs jobs, VisitorDeskService desk) {
        this.jobs = jobs;
        this.desk = desk;
    }

    @Scheduled(fixedDelayString = "${campusstay.vis.family-day-interval:5m}",
            initialDelayString = "${campusstay.vis.family-day-initial-delay:2m}")
    void run() {
        jobs.runCounting("vis.family-day", this::upkeep);
    }

    @Override
    public List<CatchUpJob> catchUpJobs() {
        return List.of(new CatchUpJob("vis.family-day", 110, "Hủy đăng ký thăm thân của người đã rời, nhắc khách quá giờ",
                "Family Day registrations of leavers, overdue guests", this::upkeep));
    }

    private int upkeep() {
        int cancelled = desk.cancelOfLeavers();
        long reminded = desk.remindDue();
        if (cancelled + reminded > 0) {
            log.info("{} Family Day registrations of leavers cancelled, {} students reminded of guests", cancelled, reminded);
        }
        return cancelled + (int) reminded;
    }
}
