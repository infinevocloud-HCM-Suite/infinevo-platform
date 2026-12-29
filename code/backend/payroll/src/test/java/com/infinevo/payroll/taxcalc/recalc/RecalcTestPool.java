package com.infinevo.payroll.taxcalc.recalc;

import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * A real {@code taxRecalc} pool for integration tests, in place of {@code PayrollTestApp}'s
 * {@code SyncTaskExecutor}. Run on the committing thread, inside its after-commit callback, a recalculation
 * joins the finished transaction and the tenant-bound datasource refuses the auto-commit connection, so
 * nothing is written (see {@code ProofTaxRecalcIT}).
 */
public final class RecalcTestPool {

    private RecalcTestPool() {}

    public static ThreadPoolTaskExecutor create(String threadNamePrefix) {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(1);
        ex.setMaxPoolSize(1);
        ex.setThreadNamePrefix(threadNamePrefix);
        ex.initialize();
        return ex;
    }

    /** Waits, at most 30 seconds, until every recalculation handed to the pool so far has finished. */
    public static void awaitIdle(ThreadPoolTaskExecutor pool) {
        ThreadPoolExecutor executor = pool.getThreadPoolExecutor();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        // Idle for ten checks in a row: a task just handed over is, for a moment, neither queued nor running.
        int idleChecks = 0;
        while (idleChecks < 10) {
            idleChecks = executor.getCompletedTaskCount() < executor.getTaskCount() ? 0 : idleChecks + 1;
            if (System.nanoTime() > deadline) {
                throw new AssertionError("tax recalculation still running after 30 seconds");
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted waiting for tax recalculation", e);
            }
        }
    }
}
