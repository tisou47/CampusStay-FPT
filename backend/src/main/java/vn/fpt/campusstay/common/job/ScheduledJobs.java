package vn.fpt.campusstay.common.job;

import vn.fpt.campusstay.config.RealClock;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.ReentrantLock;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import vn.fpt.campusstay.exception.ApiException;

/**
 * Runs every {@code @Scheduled} job (D1, D2). One server at a time: the job takes the PostgreSQL advisory lock
 * {@code pg_try_advisory_xact_lock(JOB_LOCKS, name.hashCode())} on a connection of its own, held until the job ends,
 * and a server that does not get it skips that run. On one server the jobs run one at a time. Each run that ran is
 * recorded in {@code sys_job_run} (in its own transaction, so a job that rolls back is still recorded), with the
 * error's class and code only.
 */
@Component
public class ScheduledJobs {

    /** First key of the jobs' advisory locks; the second is the job name's {@link String#hashCode} (stable by spec). */
    static final int JOB_LOCKS = 0x4A4F4253;
    private static final Duration KEEP = Duration.ofDays(7);
    private static final Logger log = LoggerFactory.getLogger(ScheduledJobs.class);

    public record LastRun(String job, Instant startedAt, Instant finishedAt, Boolean ok, String errorClass,
            String errorCode, long failedLast24h) {
    }

    private final DataSource dataSource;
    private final JdbcClient jdbc;
    private final TransactionTemplate own;
    private final Clock clock;
    /**
     * This server's jobs run one at a time: each holds two or three connections (its lock, its work, the listeners
     * after its commit), and in production several at once, after a jump of the demo clock, took the whole pool of 10
     * for minutes. Fair, so a job that waits long still gets its turn.
     */
    private final Semaphore oneAtATime = new Semaphore(1, true);
    private final ConcurrentHashMap<String, ReentrantLock> names = new ConcurrentHashMap<>();

    public ScheduledJobs(DataSource dataSource, JdbcClient jdbc, PlatformTransactionManager tx, @RealClock Clock clock) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.own = new TransactionTemplate(tx);
        this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /**
     * Runs the job unless another server (or thread) runs it now. An error is recorded and thrown again, so the
     * scheduler logs it as before.
     *
     * @return false when the run was skipped
     */
    public boolean run(String job, Runnable work) {
        return run(job, work, false);
    }

    /**
     * Runs the job once, waiting for a run that holds its lock to end first (the demo clock's catch-up: a stop's work
     * must not be skipped).
     *
     * @return how many records the job handled
     */
    public int runCountingWaiting(String job, java.util.function.IntSupplier work) {
        int[] count = {0};
        run(job, () -> count[0] = work.getAsInt(), true);
        return count[0];
    }

    private boolean run(String job, Runnable work, boolean wait) {
        // A second run of a job running here skips (or waits, for the catch-up) before it takes any connection.
        ReentrantLock name = names.computeIfAbsent(job, k -> new ReentrantLock());
        if (wait) {
            name.lock();
        } else if (!name.tryLock()) {
            log.debug("Job {} skipped: it runs now", job);
            return false;
        }
        try {
            oneAtATime.acquireUninterruptibly();
            try {
                return locked(job, work, wait);
            } finally {
                oneAtATime.release();
            }
        } finally {
            name.unlock();
        }
    }

    private boolean locked(String job, Runnable work, boolean wait) {
        try (Connection lock = dataSource.getConnection()) {
            lock.setAutoCommit(false);
            try {
                if (!tryLock(lock, job, wait)) {
                    log.debug("Job {} skipped: another server runs it", job);
                    return false;
                }
                long run = start(job);
                try {
                    work.run();
                } catch (RuntimeException | Error e) {
                    finish(run, e);
                    throw e;
                }
                finish(run, null);
                return true;
            } finally {
                lock.rollback(); // ends the transaction, which releases the lock
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Job " + job + " could not take its lock", e);
        }
    }

    /**
     * Work that replaces the data under the jobs (loading a demo stage): waits for the job running here and keeps the
     * others waiting until it ends. The work itself must not run a job.
     */
    public <T> T paused(java.util.function.Supplier<T> work) {
        oneAtATime.acquireUninterruptibly();
        try {
            return work.get();
        } finally {
            oneAtATime.release();
        }
    }

    /**
     * Like {@link #run} for work that counts what it did (the demo clock's catch-up shows the counts).
     *
     * @return the count, or -1 when the run was skipped because another run holds the lock
     */
    public int runCounting(String job, java.util.function.IntSupplier work) {
        int[] count = {0};
        return run(job, () -> count[0] = work.getAsInt()) ? count[0] : -1;
    }

    /** The last run of every job that ran, by name. */
    public List<LastRun> lastRuns() {
        Timestamp day = Timestamp.from(Instant.now(clock).minus(Duration.ofDays(1)));
        // The failures are counted once per job: counted in the select list, they were counted again for every row of
        // the week (28 000 rows: seconds each; Admin's work summary asks every minute, and on 03/12 nine such queries
        // held the whole pool).
        return jdbc.sql("""
                SELECT r.job, r.started_at, r.finished_at, r.ok, r.error_class, r.error_code, coalesce(f.failed, 0) AS failed
                FROM (SELECT DISTINCT ON (job) job, started_at, finished_at, ok, error_class, error_code
                      FROM sys_job_run ORDER BY job, started_at DESC) r
                LEFT JOIN (SELECT job, count(*) AS failed FROM sys_job_run WHERE ok = FALSE AND started_at > :day
                           GROUP BY job) f ON f.job = r.job
                ORDER BY r.job
                """).param("day", day)
                .query((rs, i) -> new LastRun(rs.getString("job"), instant(rs, "started_at"), instant(rs, "finished_at"),
                        (Boolean) rs.getObject("ok"), rs.getString("error_class"), rs.getString("error_code"),
                        rs.getLong("failed")))
                .list();
    }

    private static boolean tryLock(Connection c, String job, boolean wait) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(wait ? "SELECT true FROM (SELECT pg_advisory_xact_lock(?, ?)) l"
                : "SELECT pg_try_advisory_xact_lock(?, ?)")) {
            s.setInt(1, JOB_LOCKS);
            s.setInt(2, job.hashCode());
            try (ResultSet rs = s.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }

    private long start(String job) {
        Instant now = Instant.now(clock);
        return own.execute(s -> {
            jdbc.sql("DELETE FROM sys_job_run WHERE job = :job AND started_at < :old").param("job", job)
                    .param("old", Timestamp.from(now.minus(KEEP))).update();
            return jdbc.sql("INSERT INTO sys_job_run (job, started_at) VALUES (:job, :now) RETURNING id")
                    .param("job", job).param("now", Timestamp.from(now)).query(Long.class).single();
        });
    }

    private void finish(long run, Throwable error) {
        try {
            own.executeWithoutResult(s -> jdbc.sql("""
                    UPDATE sys_job_run SET finished_at = :now, ok = :ok, error_class = :class, error_code = :code
                    WHERE id = :id
                    """).param("now", Timestamp.from(Instant.now(clock))).param("ok", error == null)
                    .param("class", error == null ? null : error.getClass().getName())
                    .param("code", code(error)).param("id", run).update());
        } catch (DataAccessException e) {
            log.warn("Run {} of a job could not be recorded", run, e);
        }
    }

    /** A code that carries no personal data: the API error's code, else nothing (messages may name people). */
    private static String code(Throwable error) {
        return error instanceof ApiException api ? api.code() : null;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
