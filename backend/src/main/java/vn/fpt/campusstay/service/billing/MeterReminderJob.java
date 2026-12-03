package vn.fpt.campusstay.service.billing;

import java.util.List;

import vn.fpt.campusstay.common.job.CatchUpJob;
import vn.fpt.campusstay.common.job.ScheduledJobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Hourly: opens this month's meter periods and reminds Staff of months not closed ({@link MeterReminders}). */
@Component
class MeterReminderJob implements CatchUpJob.Source {

    private static final Logger log = LoggerFactory.getLogger(MeterReminderJob.class);

    private final MeterReminders reminders;

    private final ScheduledJobs jobs;

    MeterReminderJob(ScheduledJobs jobs, MeterReminders reminders) {
        this.jobs = jobs;
        this.reminders = reminders;
    }

    @Scheduled(fixedDelayString = "${campusstay.bil.meter-interval:1h}",
            initialDelayString = "${campusstay.bil.meter-interval:1h}")
    void run() {
        jobs.runCounting("bil.meter-reminder", this::remind);
    }

    @Override
    public List<CatchUpJob> catchUpJobs() {
        return List.of(new CatchUpJob("bil.meter-reminder", 80, "Nhắc chốt chỉ số điện nước", "Meter reading reminders", this::remind));
    }

    private int remind() {
        int late = reminders.run();
        if (late > 0) {
            log.info("{} meter periods not closed: Staff reminded", late);
        }
        return late;
    }
}
