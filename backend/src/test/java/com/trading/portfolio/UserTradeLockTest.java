package com.trading.portfolio;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UserTradeLockTest {

    private final UserTradeLock lock = new UserTradeLock();

    @Test
    @DisplayName("tryRun runs the body and returns true when the lock is free")
    void tryRun_free_runs() {
        AtomicBoolean ran = new AtomicBoolean();
        assertThat(lock.tryRun(1L, Duration.ZERO, () -> ran.set(true))).isTrue();
        assertThat(ran).isTrue();
    }

    @Test
    @DisplayName("tryRun returns false without running when another thread holds the user's lock")
    void tryRun_busy_skips() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            pool.submit(() -> lock.tryRun(1L, Duration.ZERO, () -> {
                held.countDown();
                await(release);
            }));
            assertThat(held.await(2, TimeUnit.SECONDS)).isTrue();

            AtomicBoolean ran = new AtomicBoolean();
            assertThat(lock.tryRun(1L, Duration.ofMillis(50), () -> ran.set(true))).isFalse();
            assertThat(ran).isFalse();
            // a different user is not blocked
            assertThat(lock.tryRun(2L, Duration.ZERO, () -> ran.set(true))).isTrue();
        } finally {
            release.countDown();
            pool.shutdown();
        }
    }

    @Test
    @DisplayName("callOrThrow throws TradeLockBusyException after the wait when busy")
    void callOrThrow_busy_throws() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            pool.submit(() -> lock.tryRun(1L, Duration.ZERO, () -> {
                held.countDown();
                await(release);
            }));
            assertThat(held.await(2, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> lock.callOrThrow(1L, Duration.ofMillis(50), () -> 1))
                    .isInstanceOf(TradeLockBusyException.class);
        } finally {
            release.countDown();
            pool.shutdown();
        }
    }

    @Test
    @DisplayName("the lock is reentrant for the same thread (bulk trade → placeOrderForSignal)")
    void reentrant_sameThread() {
        Integer result = lock.callOrThrow(1L, Duration.ZERO,
                () -> lock.callOrThrow(1L, Duration.ZERO, () -> 42));
        assertThat(result).isEqualTo(42);
    }

    @Test
    @DisplayName("callOrThrow propagates the body's exception and releases the lock")
    void callOrThrow_bodyThrows_releases() throws Exception {
        assertThatThrownBy(() -> lock.callOrThrow(1L, Duration.ZERO, () -> {
            throw new IllegalStateException("boom");
        })).hasMessage("boom");

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> other = pool.submit(() -> lock.tryRun(1L, Duration.ZERO, () -> { }));
            assertThat(other.get(2, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdown();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
