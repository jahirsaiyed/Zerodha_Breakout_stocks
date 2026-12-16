package com.trading.portfolio;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * One order-placement / position-reconcile run per user at a time.
 *
 * <p>Why this is needed: Spring's default scheduler is single-threaded, so {@code @Scheduled}
 * jobs never overlap each other. The overlap comes from the other callers — async event-driven
 * trade runs, startup catch-up, and manual/bulk Trade HTTP requests — which could otherwise
 * pass the duplicate-position checks together and double-order a signal.
 *
 * <p><b>Keep it that way:</b> if a scheduler thread pool is ever configured, every scheduled
 * job that touches positions must take this lock too.
 *
 * <p>In-memory: assumes a single backend instance (true on the current Render deployment).
 * Locks are reentrant, so a bulk request may call per-signal placement while holding it.
 */
@Component
public class UserTradeLock {

    private final ConcurrentHashMap<Long, ReentrantLock> locks = new ConcurrentHashMap<>();

    /** Runs {@code body} if the user's lock is acquired within {@code wait}; returns false (not run) otherwise. */
    public boolean tryRun(Long userId, Duration wait, Runnable body) {
        ReentrantLock lock = lockFor(userId);
        if (!acquire(lock, wait)) {
            return false;
        }
        try {
            body.run();
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** Runs {@code body} under the user's lock, or throws {@link TradeLockBusyException} if not acquired within {@code wait}. */
    public <T> T callOrThrow(Long userId, Duration wait, Supplier<T> body) {
        ReentrantLock lock = lockFor(userId);
        if (!acquire(lock, wait)) {
            throw new TradeLockBusyException();
        }
        try {
            return body.get();
        } finally {
            lock.unlock();
        }
    }

    private ReentrantLock lockFor(Long userId) {
        return locks.computeIfAbsent(userId, id -> new ReentrantLock());
    }

    private static boolean acquire(ReentrantLock lock, Duration wait) {
        try {
            return lock.tryLock(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
