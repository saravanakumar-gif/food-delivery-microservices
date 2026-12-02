package com.fooddelivery.paymentservice.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import feign.RequestTemplate;

class FeignConfigTest {
	private static final String SERVICE_TOKEN = "this-is-a-test-only-internal-service-token";

	@AfterEach
	void clearRequestContext() {
		RequestContextHolder.resetRequestAttributes();
	}

	@Test
	void propagatesJwtAndAddsInternalServiceCredential() {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.addHeader("Authorization", "Bearer user-jwt");
		request.addHeader("X-Internal-Service-Token", "untrusted-incoming-token");
		RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
		FeignConfig config = new FeignConfig();
		ReflectionTestUtils.setField(config, "internalServiceToken", SERVICE_TOKEN);
		RequestTemplate template = new RequestTemplate();
		template.header("X-Internal-Service-Token", "stale-token");

		config.requestInterceptor().apply(template);

		assertEquals("Bearer user-jwt", template.headers().get("Authorization").iterator().next());
		assertEquals(SERVICE_TOKEN,
				template.headers().get("X-Internal-Service-Token").iterator().next());
		assertEquals(1, template.headers().get("X-Internal-Service-Token").size());
	}

	@Test
	void sendsOnlyInternalCredentialWhenThereIsNoIncomingHttpRequest() {
		FeignConfig config = new FeignConfig();
		ReflectionTestUtils.setField(config, "internalServiceToken", SERVICE_TOKEN);
		RequestTemplate template = new RequestTemplate();

		config.requestInterceptor().apply(template);

		assertEquals(SERVICE_TOKEN,
				template.headers().get("X-Internal-Service-Token").iterator().next());
		org.junit.jupiter.api.Assertions.assertFalse(template.headers().containsKey("Authorization"));
	}
}
