package com.fooddelivery.orderservice.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import feign.RequestTemplate;

class FeignConfigTest {
	@AfterEach
	void clearRequestContext() {
		RequestContextHolder.resetRequestAttributes();
	}

	@Test
	void propagatesIncomingBearerTokenToDownstreamFeignRequests() {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.addHeader("Authorization", "Bearer user-jwt");
		RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
		RequestTemplate template = new RequestTemplate();

		new FeignConfig().requestInterceptor().apply(template);

		assertEquals("Bearer user-jwt", template.headers().get("Authorization").iterator().next());
	}

	@Test
	void omitsAuthorizationWhenThereIsNoIncomingRequest() {
		RequestTemplate template = new RequestTemplate();

		new FeignConfig().requestInterceptor().apply(template);

		assertFalse(template.headers().containsKey("Authorization"));
	}
}
