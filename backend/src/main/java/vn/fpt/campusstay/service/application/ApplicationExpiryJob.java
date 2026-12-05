package vn.fpt.campusstay.service.application;

import java.util.List;

import vn.fpt.campusstay.common.job.CatchUpJob;
import vn.fpt.campusstay.common.job.ScheduledJobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every few minutes: unpaid Applications past their Deposit window, unanswered roommate invitations and
 * unanswered Round-2 offers expire, and the waitlists of Terms whose check-in started end.
 */
@Component
class ApplicationExpiryJob implements CatchUpJob.Source {

    private static final Logger log = LoggerFactory.getLogger(ApplicationExpiryJob.class);

    private final ApplicationService applications;
    private final Round2Service round2;

    private final ScheduledJobs jobs;

    ApplicationExpiryJob(ScheduledJobs jobs, ApplicationService applications, Round2Service round2) {
        this.jobs = jobs;
        this.applications = applications;
        this.round2 = round2;
    }

    @Scheduled(fixedDelayString = "${campusstay.app.expiry-interval:5m}",
            initialDelayString = "${campusstay.app.expiry-interval:5m}")
    void run() {
        jobs.runCounting("app.expiry", this::expire);
    }

    @Override
    public List<CatchUpJob> catchUpJobs() {
        return List.of(new CatchUpJob("app.expiry", 30, "Đơn và lựa chọn Vòng 2 hết hạn", "Applications and Round-2 offers expired", this::expire));
    }

    private int expire() {
        int expired = applications.expireOverdue();
        if (expired > 0) {
            log.info("{} Applications expired (Deposit window passed)", expired);
        }
        int offers = round2.expire();
        if (offers > 0) {
            log.info("{} Round-2 offers expired", offers);
        }
        int ended = round2.endWaitlists();
        if (ended > 0) {
            log.info("{} waitlisted Applications cancelled: check-in started", ended);
        }
        int notPlaced = applications.expireNotPlaced();
        if (notPlaced > 0) {
            log.info("{} Not-placed Applications cancelled: Round 2 registration closed without a choice", notPlaced);
        }
        int reminded = applications.remindNotPlaced();
        return expired + offers + ended + notPlaced + reminded;
    }
}
