package com.fooddelivery.restaurantservice.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

class JwtUtilSecurityTest {
	private static final String SECRET = Base64.getEncoder().encodeToString(new byte[32]);
	private JwtUtil jwtUtil;

	@BeforeEach
	void setUp() {
		jwtUtil = new JwtUtil();
		ReflectionTestUtils.setField(jwtUtil, "secret", SECRET);
	}

	@Test
	void rejectsRefreshTokensAndTokensWithoutRoleClaims() {
		assertTrue(jwtUtil.isTokenValid(token("access", true)));
		assertFalse(jwtUtil.isTokenValid(token("refresh", true)));
		assertFalse(jwtUtil.isTokenValid(token("access", false)));
	}

	private String token(String tokenType, boolean includeRole) {
		SecretKey key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET));
		var builder = Jwts.builder()
				.issuer("food-delivery")
				.id(UUID.randomUUID().toString())
				.subject("test@example.com")
				.claim("userId", UUID.randomUUID().toString())
				.claim("token_type", tokenType)
				.issuedAt(new Date())
				.expiration(new Date(System.currentTimeMillis() + 60_000))
				.signWith(key);
		if (includeRole) {
			builder.claim("role", "ROLE_CUSTOMER");
		}
		return builder.compact();
	}
}
