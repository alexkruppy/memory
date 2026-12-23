package com.enterprise.memory.ai.resilience;

import com.enterprise.memory.domain.error.AiInvocationException;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

/**
 * Повторные попытки с экспоненциальной задержкой и общим таймаутом на попытку.
 * Использует виртуальные потоки Java 25, что позволяет корректно прерывать вызов LLM.
 */
public class RetryExecutor implements AutoCloseable {

    private final int maxAttempts;
    private final Duration initialBackoff;
    private final double multiplier;
    private final Duration timeout;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public RetryExecutor(int maxAttempts, Duration initialBackoff, double multiplier, Duration timeout) {
        this.maxAttempts = Math.max(1, maxAttempts);
        this.initialBackoff = initialBackoff == null ? Duration.ZERO : initialBackoff;
        this.multiplier = multiplier <= 0 ? 1.0 : multiplier;
        this.timeout = timeout == null ? Duration.ofSeconds(60) : timeout;
    }

    public static RetryExecutor defaults() {
        return new RetryExecutor(3, Duration.ofMillis(300), 2.0, Duration.ofSeconds(60));
    }

    public <T> T execute(String operation, Callable<T> action, Predicate<Throwable> retryable) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            Future<T> future = null;
            try {
                future = executor.submit(action);
                return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                // Важно прервать зависшую попытку, иначе виртуальный поток продолжает
                // держать HTTP-соединение к LLM и следующие запросы встают в очередь.
                if (future != null) {
                    future.cancel(true);
                }
                last = new AiInvocationException(
                        "Таймаут операции '" + operation + "' (попытка " + attempt + ", лимит " + timeout + ")", e, true);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                last = cause instanceof RuntimeException runtime
                        ? runtime
                        : new AiInvocationException(
                                "Ошибка операции '" + operation + "': " + cause.getMessage(), cause, true);
            } catch (InterruptedException e) {
                if (future != null) {
                    future.cancel(true);
                }
                Thread.currentThread().interrupt();
                throw new AiInvocationException("Операция '" + operation + "' прервана", e, false);
            }
            if (!retryable.test(last)) {
                throw last;
            }
            if (attempt < maxAttempts) {
                sleep(backoff(attempt));
            }
        }
        throw last == null
                ? new AiInvocationException("Операция '" + operation + "' не выполнена", null, false)
                : last;
    }

    private Duration backoff(int attempt) {
        long millis = (long) (initialBackoff.toMillis() * Math.pow(multiplier, attempt - 1.0));
        return Duration.ofMillis(Math.min(millis, 10_000));
    }

    private void sleep(Duration duration) {
        if (duration.isZero() || duration.isNegative()) {
            return;
        }
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public Duration timeout() {
        return timeout;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
