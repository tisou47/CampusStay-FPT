package vn.fpt.campusstay.service.request;

import java.util.List;

import vn.fpt.campusstay.common.job.CatchUpJob;
import vn.fpt.campusstay.common.job.ScheduledJobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every few minutes: unanswered swap invitations expire and old swap-board posts come down. */
@Component
class SwapExpiryJob implements CatchUpJob.Source {

    private static final Logger log = LoggerFactory.getLogger(SwapExpiryJob.class);

    private final SwapService swaps;

    private final ScheduledJobs jobs;

    SwapExpiryJob(ScheduledJobs jobs, SwapService swaps) {
        this.jobs = jobs;
        this.swaps = swaps;
    }

    @Scheduled(fixedDelayString = "${campusstay.req.expiry-interval:5m}",
            initialDelayString = "${campusstay.req.expiry-interval:5m}")
    void run() {
        jobs.runCounting("req.swap-expiry", this::expire);
    }

    @Override
    public List<CatchUpJob> catchUpJobs() {
        return List.of(new CatchUpJob("req.swap-expiry", 20, "Lời mời hoán đổi hết hạn", "Swap invitations expired", this::expire));
    }

    private int expire() {
        int expired = swaps.expire();
        if (expired > 0) {
            log.info("{} swap invitations expired", expired);
        }
        return expired;
    }
}
