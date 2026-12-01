package vn.fpt.campusstay.service.setting;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;

import org.springframework.stereotype.Component;

import vn.fpt.campusstay.config.RealClock;

/**
 * The stage load running in the background, or the last one (Admin › Demo data shows it through
 * {@code GET /admin/demo/clock}). In memory only: a load cut by a restart rolls back, and nothing is left to show.
 */
@Component
public class DemoLoadProgress {

    /**
     * @param ok     null while it runs
     * @param counts what the stage holds once loaded
     */
    public record Load(String stage, int step, int steps, String label, String labelVi, Instant startedAt,
            Instant finishedAt, Boolean ok, String error, Map<String, Long> counts) {
    }

    private final Clock clock;
    private volatile Load current;

    DemoLoadProgress(@RealClock Clock clock) {
        this.clock = clock;
    }

    public Load current() {
        return current;
    }

    public boolean running() {
        Load load = current;
        return load != null && load.finishedAt() == null;
    }

    /** Starts a load of {@code steps} steps; false when one runs. */
    public synchronized boolean start(String stage, int steps) {
        if (running()) {
            return false;
        }
        current = new Load(stage, 0, steps, "Starting", "Bắt đầu", clock.instant(), null, null, null, null);
        return true;
    }

    synchronized void step(int step, String label, String labelVi) {
        Load l = current;
        current = new Load(l.stage(), step, l.steps(), label, labelVi, l.startedAt(), null, null, null, null);
    }

    synchronized void finish(Map<String, Long> counts) {
        Load l = current;
        current = new Load(l.stage(), l.steps(), l.steps(), l.label(), l.labelVi(), l.startedAt(), clock.instant(),
                true, null, counts);
    }

    public synchronized void fail(String error) {
        Load l = current;
        current = new Load(l.stage(), l.step(), l.steps(), l.label(), l.labelVi(), l.startedAt(), clock.instant(),
                false, error, null);
    }
}
