package com.fooddelivery.orderservice.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

class InternalServiceAuthFilterTest {
	private static final String SERVICE_TOKEN = "this-is-a-test-only-internal-service-token";

	@AfterEach
	void clearSecurityContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void rejectsEndUserRequestWithoutInternalCredential() throws Exception {
		InternalServiceAuthFilter filter = new InternalServiceAuthFilter(SERVICE_TOKEN);
		MockHttpServletRequest request = paymentStatusRequest();
		request.addHeader("Authorization", "Bearer user-token");
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter.doFilter(request, response, new MockFilterChain());

		assertEquals(401, response.getStatus());
	}

	@Test
	void rejectsAnInvalidInternalServiceCredential() throws Exception {
		InternalServiceAuthFilter filter = new InternalServiceAuthFilter(SERVICE_TOKEN);
		MockHttpServletRequest request = paymentStatusRequest();
		request.addHeader(InternalServiceAuthFilter.TOKEN_HEADER, "incorrect-internal-token");
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter.doFilter(request, response, new MockFilterChain());

		assertEquals(401, response.getStatus());
	}

	@Test
	void acceptsTrustedServiceCredentialAndSetsServiceRole() throws Exception {
		InternalServiceAuthFilter filter = new InternalServiceAuthFilter(SERVICE_TOKEN);
		MockHttpServletRequest request = paymentStatusRequest();
		request.addHeader(InternalServiceAuthFilter.TOKEN_HEADER, SERVICE_TOKEN);
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter.doFilter(request, response, new MockFilterChain());

		assertEquals(200, response.getStatus());
		assertNotNull(SecurityContextHolder.getContext().getAuthentication());
		assertEquals("ROLE_PAYMENT_SERVICE", SecurityContextHolder.getContext()
				.getAuthentication().getAuthorities().iterator().next().getAuthority());
	}

	private MockHttpServletRequest paymentStatusRequest() {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setMethod("PATCH");
		request.setServletPath("/api/orders/" + UUID.randomUUID() + "/payment-status");
		return request;
	}
}
