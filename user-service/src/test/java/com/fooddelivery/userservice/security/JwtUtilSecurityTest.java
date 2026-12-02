package com.fooddelivery.userservice.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.util.ReflectionTestUtils;

class JwtUtilSecurityTest {
	private JwtUtil jwtUtil;
	private UserDetails userDetails;

	@BeforeEach
	void setUp() {
		jwtUtil = new JwtUtil();
		ReflectionTestUtils.setField(jwtUtil, "secret", Base64.getEncoder().encodeToString(new byte[32]));
		ReflectionTestUtils.setField(jwtUtil, "expiration", 60_000L);
		ReflectionTestUtils.setField(jwtUtil, "refreshExpiration", 120_000L);
		userDetails = org.springframework.security.core.userdetails.User
				.withUsername("test@example.com")
				.password("encoded")
				.authorities("ROLE_CUSTOMER")
				.build();
	}

	@Test
	void refreshTokenCannotAuthenticateAsAnAccessToken() {
		String accessToken = jwtUtil.generateToken(userDetails, UUID.randomUUID());
		String refreshToken = jwtUtil.generateRefreshToken(userDetails, UUID.randomUUID());

		assertTrue(jwtUtil.validateAccessToken(accessToken, userDetails));
		assertFalse(jwtUtil.validateAccessToken(refreshToken, userDetails));
		assertTrue(jwtUtil.validateRefreshToken(refreshToken));
		assertFalse(jwtUtil.validateRefreshToken(accessToken));
	}
}
