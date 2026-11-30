package vn.fpt.campusstay.service.request;

import java.util.List;

import vn.fpt.campusstay.common.job.CatchUpJob;
import vn.fpt.campusstay.common.job.ScheduledJobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every few minutes: requests past their Block's timers escalate, and escalations of closed requests close. */
@Component
class EscalationJob implements CatchUpJob.Source {

    private static final Logger log = LoggerFactory.getLogger(EscalationJob.class);

    private final EscalationService escalations;

    private final ScheduledJobs jobs;

    EscalationJob(ScheduledJobs jobs, EscalationService escalations) {
        this.jobs = jobs;
        this.escalations = escalations;
    }

    @Scheduled(fixedDelayString = "${campusstay.req.sla-interval:15m}",
            initialDelayString = "${campusstay.req.sla-interval:15m}")
    void run() {
        jobs.runCounting("req.escalation", this::scan);
    }

    @Override
    public List<CatchUpJob> catchUpJobs() {
        return List.of(new CatchUpJob("req.escalation", 90, "Yêu cầu quá SLA được leo thang", "Requests escalated past SLA", this::scan));
    }

    private int scan() {
        int opened = escalations.scan();
        if (opened > 0) {
            log.info("{} requests escalated", opened);
        }
        return opened;
    }
}
