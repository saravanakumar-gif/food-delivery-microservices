package com.fooddelivery.paymentservice.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.fooddelivery.paymentservice.dto.response.ApiResponse;

import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;

class CommunicationExceptionHandlerTest {
	@Test
	void returnsSanitizedApiEnvelopeForFeignFailures() {
		ResponseEntity<ApiResponse<Void>> response =
				new CommunicationExceptionHandler().handleFeignException(mock(FeignException.class));

		assertEquals(HttpStatus.BAD_GATEWAY, response.getStatusCode());
		assertFalse(response.getBody().isSuccess());
		assertEquals("A dependent service could not complete the request.", response.getBody().getMessage());
	}

	@Test
	void returnsSanitizedServiceUnavailableEnvelopeWhenCircuitIsOpen() {
		ResponseEntity<ApiResponse<Void>> response =
				new CommunicationExceptionHandler().handleOpenCircuitBreaker(mock(CallNotPermittedException.class));

		assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
		assertFalse(response.getBody().isSuccess());
		assertEquals("A dependent service is temporarily unavailable.", response.getBody().getMessage());
	}
}
