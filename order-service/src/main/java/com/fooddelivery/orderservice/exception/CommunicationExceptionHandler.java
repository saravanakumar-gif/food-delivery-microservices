package com.fooddelivery.orderservice.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;

import com.fooddelivery.orderservice.dto.response.ApiResponse;
import com.fooddelivery.orderservice.event.OrderEventPublishException;

import feign.FeignException;
import feign.Request;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;

@RestControllerAdvice
public class CommunicationExceptionHandler {
	private static final Logger LOGGER = LoggerFactory.getLogger(CommunicationExceptionHandler.class);

	@ExceptionHandler(FeignException.class)
	public ResponseEntity<ApiResponse<Void>> handleFeignException(FeignException exception) {
		Request request = exception.request();
		String method = request == null || request.httpMethod() == null
				? "unknown"
				: request.httpMethod().name();
		String target = request == null ? "unavailable" : sanitizedTarget(request.url());
		Throwable rootCause = exception;
		while (rootCause.getCause() != null && rootCause.getCause() != rootCause) {
			rootCause = rootCause.getCause();
		}
		String rootCauseClass = rootCause == exception
				? "unavailable"
				: rootCause.getClass().getName();

		LOGGER.warn("Downstream Feign request failed: feignException={}, rootCause={}, method={}, target={}, status={}",
				exception.getClass().getName(), rootCauseClass, method, target, exception.status());
		return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
				.body(ApiResponse.error("A dependent service could not complete the request."));
	}

	@ExceptionHandler(CallNotPermittedException.class)
	public ResponseEntity<ApiResponse<Void>> handleOpenCircuitBreaker(CallNotPermittedException exception) {
		LOGGER.warn("Downstream service circuit breaker is open");
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
				.body(ApiResponse.error("A dependent service is temporarily unavailable."));
	}

	private String sanitizedTarget(String url) {
		try {
			URI uri = URI.create(url);
			String host = uri.getHost();
			if (host == null || host.isBlank()) {
				return "unavailable";
			}
			String authority = uri.getPort() < 0 ? host : host + ":" + uri.getPort();
			String path = uri.getRawPath();
			return authority + (path == null || path.isEmpty() ? "/" : path);
		} catch (IllegalArgumentException exception) {
			return "unavailable";
		}
	}

	@ExceptionHandler(OrderEventPublishException.class)
	public ResponseEntity<ApiResponse<Void>> handleOrderEventPublishException(
			OrderEventPublishException exception) {
		LOGGER.error("Unable to publish order event", exception);
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
				.body(ApiResponse.error("The order could not be completed because event delivery is temporarily unavailable."));
	}
}
