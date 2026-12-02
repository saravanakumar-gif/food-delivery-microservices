package com.fooddelivery.paymentservice.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.fooddelivery.paymentservice.dto.response.ApiResponse;

import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;

@RestControllerAdvice
public class CommunicationExceptionHandler {
	private static final Logger LOGGER = LoggerFactory.getLogger(CommunicationExceptionHandler.class);

	@ExceptionHandler(FeignException.class)
	public ResponseEntity<ApiResponse<Void>> handleFeignException(FeignException exception) {
		LOGGER.warn("Downstream service request failed with status {}", exception.status());
		return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
				.body(ApiResponse.error("A dependent service could not complete the request."));
	}

	@ExceptionHandler(CallNotPermittedException.class)
	public ResponseEntity<ApiResponse<Void>> handleOpenCircuitBreaker(CallNotPermittedException exception) {
		LOGGER.warn("Downstream service circuit breaker is open");
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
				.body(ApiResponse.error("A dependent service is temporarily unavailable."));
	}
}
