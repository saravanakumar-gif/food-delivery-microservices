package com.fooddelivery.paymentservice.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;

class FeignResilienceExecutorTest {
	private FeignResilienceExecutor executor;
	private CircuitBreakerRegistry circuitBreakerRegistry;

	@BeforeEach
	void setUp() {
		CircuitBreakerConfig circuitBreakerConfig = CircuitBreakerConfig.custom()
				.slidingWindowSize(2)
				.minimumNumberOfCalls(2)
				.failureRateThreshold(50)
				.permittedNumberOfCallsInHalfOpenState(2)
				.build();
		RetryConfig retryConfig = RetryConfig.custom()
				.maxAttempts(3)
				.waitDuration(Duration.ZERO)
				.retryOnException(exception -> exception instanceof IllegalStateException)
				.build();
		circuitBreakerRegistry = CircuitBreakerRegistry.of(circuitBreakerConfig);
		executor = new FeignResilienceExecutor(circuitBreakerRegistry, RetryRegistry.of(retryConfig));
	}

	@Test
	void retriesTransientFailureAndReturnsSuccessfulResult() {
		AtomicInteger attempts = new AtomicInteger();

		String result = executor.execute("remote", () -> {
			if (attempts.incrementAndGet() == 1) {
				throw new IllegalStateException("temporary failure");
			}
			return "response";
		});

		assertEquals("response", result);
		assertEquals(2, attempts.get());
		assertEquals(CircuitBreaker.State.CLOSED,
				circuitBreakerRegistry.circuitBreaker("remote").getState());
	}

	@Test
	void stopsRetryingAfterConfiguredAttemptLimit() {
		AtomicInteger attempts = new AtomicInteger();

		assertThrows(IllegalStateException.class, () -> executor.execute("remote", () -> {
			attempts.incrementAndGet();
			throw new IllegalStateException("temporary failure");
		}));

		assertEquals(3, attempts.get());
	}

	@Test
	void opensAfterRepeatedFailuresAndRejectsCallsUntilHalfOpen() {
		assertThrows(IllegalStateException.class,
				() -> executor.execute("remote", () -> { throw new IllegalStateException(); }));
		assertThrows(IllegalStateException.class,
				() -> executor.execute("remote", () -> { throw new IllegalStateException(); }));

		CircuitBreaker breaker = circuitBreakerRegistry.circuitBreaker("remote");
		assertEquals(CircuitBreaker.State.OPEN, breaker.getState());
		assertThrows(CallNotPermittedException.class, () -> executor.execute("remote", () -> "blocked"));

		breaker.transitionToHalfOpenState();
		assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.getState());
		assertEquals("recovered", executor.execute("remote", () -> "recovered"));
		assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.getState());
		assertEquals("recovered", executor.execute("remote", () -> "recovered"));
		assertEquals(CircuitBreaker.State.CLOSED, breaker.getState());
	}
}
