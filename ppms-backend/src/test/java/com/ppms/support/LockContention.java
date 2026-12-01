package com.ppms.support;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Holds a lock in one transaction, starts a competitor, proves the competitor waits on that lock, then lets the
 * holder's write commit and returns how the competitor ended. Without the production lock the competitor would never
 * wait and the race test fails.
 */
public class LockContention {

    public record Outcome<T>(T value, Throwable failure) {}

    private final TransactionTemplate transactionTemplate;
    private final JdbcTemplate jdbcTemplate;

    public LockContention(TransactionTemplate transactionTemplate, JdbcTemplate jdbcTemplate) {
        this.transactionTemplate = transactionTemplate;
        this.jdbcTemplate = jdbcTemplate;
    }

    public <T> Outcome<T> competitorOf(Runnable takeLock, Runnable firstWrite, Callable<T> competitor) throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                takeLock.run();
                locked.countDown();
                awaitOrFail(release);
                firstWrite.run();
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).as("holder took the lock").isTrue();

            Future<T> competing = executor.submit(competitor);
            assertThat(waitUntilASessionIsBlockedOnALock()).as("competitor waits on the lock").isTrue();
            assertThat(competing.isDone()).isFalse();

            release.countDown();
            holder.get(30, TimeUnit.SECONDS);
            try {
                return new Outcome<>(competing.get(30, TimeUnit.SECONDS), null);
            } catch (ExecutionException e) {
                return new Outcome<>(null, e.getCause());
            }
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private boolean waitUntilASessionIsBlockedOnALock() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            Integer blocked = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM pg_stat_activity
                    WHERE datname = current_database() AND state = 'active' AND wait_event_type = 'Lock'
                    """, Integer.class);
            if (blocked != null && blocked > 0) {
                return true;
            }
            TimeUnit.MILLISECONDS.sleep(20);
        }
        return false;
    }

    private static void awaitOrFail(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Test never released the lock");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while holding the lock", e);
        }
    }
}
