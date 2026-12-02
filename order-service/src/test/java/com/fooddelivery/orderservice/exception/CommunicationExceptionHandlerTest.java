package com.fooddelivery.orderservice.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.fooddelivery.orderservice.dto.response.ApiResponse;
import com.fooddelivery.orderservice.event.OrderEventPublishException;

import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;

class CommunicationExceptionHandlerTest {
	private final CommunicationExceptionHandler handler = new CommunicationExceptionHandler();

	@Test
	void returnsSanitizedApiEnvelopeForFeignFailures() {
		ResponseEntity<ApiResponse<Void>> response = handler.handleFeignException(mock(FeignException.class));

		assertEquals(HttpStatus.BAD_GATEWAY, response.getStatusCode());
		assertFalse(response.getBody().isSuccess());
		assertEquals("A dependent service could not complete the request.", response.getBody().getMessage());
	}

	@Test
	void returnsSanitizedServiceUnavailableEnvelopeWhenCircuitIsOpen() {
		ResponseEntity<ApiResponse<Void>> response =
				handler.handleOpenCircuitBreaker(mock(CallNotPermittedException.class));

		assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
		assertFalse(response.getBody().isSuccess());
		assertEquals("A dependent service is temporarily unavailable.", response.getBody().getMessage());
	}

	@Test
	void returnsServiceUnavailableEnvelopeWhenOrderEventCannotBePublished() {
		ResponseEntity<ApiResponse<Void>> response =
				handler.handleOrderEventPublishException(new OrderEventPublishException(new RuntimeException()));

		assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
		assertFalse(response.getBody().isSuccess());
		assertEquals("The order could not be completed because event delivery is temporarily unavailable.",
				response.getBody().getMessage());
	}
}
