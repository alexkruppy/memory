package com.enterprise.memory.ai.resilience;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class RetryExecutorTest {

    @Test
    @DisplayName("При таймауте зависшая попытка прерывается и не блокирует следующий запрос")
    void cancelsTimedOutAttemptBeforeRetry() throws Exception {
        CountDownLatch interrupted = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        RetryExecutor retry = new RetryExecutor(2, Duration.ZERO, 1.0, Duration.ofMillis(150));
        try {
            String result = retry.execute("test", () -> {
                if (calls.incrementAndGet() == 1) {
                    try {
                        Thread.sleep(10_000);
                    } catch (InterruptedException e) {
                        interrupted.countDown();
                        throw e;
                    }
                }
                return "ok";
            }, error -> true);

            assertThat(result).isEqualTo("ok");
            assertThat(calls.get()).isEqualTo(2);
            assertThat(interrupted.await(1, TimeUnit.SECONDS)).isTrue();
        } finally {
            retry.close();
        }
    }

    @Test
    @DisplayName("Неретрайбельная ошибка не повторяется")
    void doesNotRetryNonRetryableFailure() {
        AtomicInteger calls = new AtomicInteger();
        RetryExecutor retry = new RetryExecutor(3, Duration.ZERO, 1.0, Duration.ofSeconds(1));
        try {
            try {
                retry.execute("test", () -> {
                    calls.incrementAndGet();
                    throw new IllegalStateException("boom");
                }, error -> false);
            } catch (IllegalStateException expected) {
                assertThat(expected).hasMessage("boom");
            }
            assertThat(calls.get()).isEqualTo(1);
        } finally {
            retry.close();
        }
    }
}
