package vn.fpt.campusstay.service.assignment;

import java.util.List;

import vn.fpt.campusstay.common.job.CatchUpJob;
import vn.fpt.campusstay.common.job.ScheduledJobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Residence jobs (spec §6.6, §6.8, §6.15): every 5 minutes Allocations whose Balance passed its deadline are
 * forfeited; every 15 minutes door codes are released to paid residents whose check-in start has come, and
 * terminations past their move-out date become overdue, check-in inventories past their deadline close and their
 * students are reminded before it. All idempotent.
 */
@Component
class ResidenceJobs implements CatchUpJob.Source {

    private static final Logger log = LoggerFactory.getLogger(ResidenceJobs.class);

    private final ForfeitService forfeits;
    private final DoorCodeRelease release;
    private final TerminationService terminations;
    private final NoCheckOutService noCheckOut;
    private final HandoverJobService handovers;

    private final ScheduledJobs jobs;

    ResidenceJobs(ScheduledJobs jobs, ForfeitService forfeits, DoorCodeRelease release, TerminationService terminations,
            NoCheckOutService noCheckOut,
            HandoverJobService handovers) {
        this.jobs = jobs;
        this.handovers = handovers;
        this.forfeits = forfeits;
        this.release = release;
        this.terminations = terminations;
        this.noCheckOut = noCheckOut;
    }

    @Scheduled(fixedDelayString = "${campusstay.asg.forfeit-interval:5m}",
            initialDelayString = "${campusstay.asg.forfeit-interval:5m}")
    void forfeit() {
        jobs.runCounting("asg.forfeit", this::forfeitDue);
    }

    @Override
    public List<CatchUpJob> catchUpJobs() {
        return List.of(new CatchUpJob("asg.forfeit", 40, "Giải phóng giường chưa trả tiền phòng", "Beds released: Balance not paid", this::forfeitDue),
                new CatchUpJob("asg.release", 50, "Phát mã cửa, chốt kiểm kê, chấm dứt quá hạn", "Door codes, inventories, overdue terminations", this::releaseDue));
    }

    private int forfeitDue() {
        return step("forfeit", () -> {
            int n = forfeits.forfeitDue();
            if (n > 0) {
                log.info("{} Allocations forfeited: Balance not paid by its deadline", n);
            }
            return n;
        });
    }

    @Scheduled(fixedDelayString = "${campusstay.asg.release-interval:15m}",
            initialDelayString = "${campusstay.asg.release-interval:15m}")
    void release() {
        jobs.runCounting("asg.release", this::releaseDue);
    }

    private int releaseDue() {
        int n = 0;
        n += step("door codes", () -> {
            int released = release.releaseDue();
            if (released > 0) {
                log.info("{} door codes released", released);
            }
            return released;
        });
        n += step("check-in inventories", () -> {
            int closed = handovers.closeDue();
            if (closed > 0) {
                log.info("{} check-in inventories closed by their deadline", closed);
            }
            return closed;
        });
        step("inventory reminders", () -> {
            handovers.remind();
            return 0;
        });
        n += step("terminations", () -> {
            int overdue = terminations.markOverdue();
            if (overdue > 0) {
                log.info("{} terminations overdue", overdue);
            }
            return overdue;
        });
        // After the terminations: an overdue one has had its door code rotated already.
        n += step("no check-out", () -> {
            int ended = noCheckOut.endDue();
            if (ended > 0) {
                log.info("{} stays ended without a check-out", ended);
            }
            return ended;
        });
        return n;
    }

    /** One failing step is logged and the next steps still run (BE-ASG-08); each step is its own transaction. */
    private static int step(String name, java.util.function.IntSupplier work) {
        try {
            return work.getAsInt();
        } catch (RuntimeException e) {
            log.error("Residence job step '{}' failed", name, e);
            return 0;
        }
    }
}
