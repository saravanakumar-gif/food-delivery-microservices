package com.fooddelivery.paymentservice.config;

import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;

@Component
public class FeignResilienceExecutor {
	private final CircuitBreakerRegistry circuitBreakerRegistry;
	private final RetryRegistry retryRegistry;

	public FeignResilienceExecutor(CircuitBreakerRegistry circuitBreakerRegistry, RetryRegistry retryRegistry) {
		this.circuitBreakerRegistry = circuitBreakerRegistry;
		this.retryRegistry = retryRegistry;
	}

	public <T> T execute(String serviceName, Supplier<T> request) {
		Retry retry = retryRegistry.retry(serviceName);
		CircuitBreaker circuitBreaker = circuitBreakerRegistry.circuitBreaker(serviceName);
		Supplier<T> retriedRequest = Retry.decorateSupplier(retry, request);
		return CircuitBreaker.decorateSupplier(circuitBreaker, retriedRequest).get();
	}
}
