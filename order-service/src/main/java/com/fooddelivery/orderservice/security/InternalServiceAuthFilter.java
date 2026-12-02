package com.fooddelivery.orderservice.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class InternalServiceAuthFilter extends OncePerRequestFilter {
	public static final String TOKEN_HEADER = "X-Internal-Service-Token";
	private static final Pattern PAYMENT_STATUS_PATH =
			Pattern.compile("/api/orders/[^/]+/payment-status");

	private final byte[] expectedToken;

	public InternalServiceAuthFilter(String serviceToken) {
		if (serviceToken == null || serviceToken.length() < 32) {
			throw new IllegalStateException("INTERNAL_SERVICE_TOKEN must contain at least 32 characters");
		}
		this.expectedToken = serviceToken.getBytes(StandardCharsets.UTF_8);
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !HttpMethod.PATCH.matches(request.getMethod())
				|| !PAYMENT_STATUS_PATH.matcher(request.getServletPath()).matches();
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String presentedToken = request.getHeader(TOKEN_HEADER);
		if (!matches(presentedToken)) {
			SecurityContextHolder.clearContext();
			response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Internal service authentication required");
			return;
		}

		UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
				"payment-service", null, List.of(new SimpleGrantedAuthority("ROLE_PAYMENT_SERVICE")));
		SecurityContextHolder.getContext().setAuthentication(authentication);
		chain.doFilter(request, response);
	}

	private boolean matches(String presentedToken) {
		if (presentedToken == null) {
			return false;
		}
		return MessageDigest.isEqual(expectedToken, presentedToken.getBytes(StandardCharsets.UTF_8));
	}
}
