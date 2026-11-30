package vn.fpt.campusstay.service.billing;

import java.util.List;

import vn.fpt.campusstay.common.job.CatchUpJob;
import vn.fpt.campusstay.common.job.ScheduledJobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Hourly: unpaid Invoices past their due date become Overdue, then the Utility debt rules run (warnings and the
 * termination trigger, spec §6.14; architecture §11).
 */
@Component
class OverdueJob implements CatchUpJob.Source {

    private static final Logger log = LoggerFactory.getLogger(OverdueJob.class);

    private final FinanceService finance;
    private final UtilityDebtService debts;

    private final ScheduledJobs jobs;

    OverdueJob(ScheduledJobs jobs, FinanceService finance, UtilityDebtService debts) {
        this.jobs = jobs;
        this.finance = finance;
        this.debts = debts;
    }

    @Scheduled(fixedDelayString = "${campusstay.bil.overdue-interval:1h}",
            initialDelayString = "${campusstay.bil.overdue-interval:1h}")
    void run() {
        jobs.runCounting("bil.overdue", this::overdue);
    }

    @Override
    public List<CatchUpJob> catchUpJobs() {
        return List.of(new CatchUpJob("bil.overdue", 60, "Hóa đơn quá hạn và nợ điện nước", "Overdue Invoices and Utility debt", this::overdue));
    }

    private int overdue() {
        int overdue = finance.markOverdue();
        if (overdue > 0) {
            log.info("{} Invoices became overdue", overdue);
        }
        int terminated = debts.evaluateAll();
        if (terminated > 0) {
            log.info("{} stays reached the Utility debt termination rule", terminated);
        }
        return overdue + terminated;
    }
}
