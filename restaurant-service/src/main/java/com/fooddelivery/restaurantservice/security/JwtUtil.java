package com.fooddelivery.restaurantservice.security;

import java.util.Date;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import javax.crypto.SecretKey;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

@Component
public class JwtUtil {
	private static final String ISSUER = "food-delivery";
	private static final Set<String> ROLES = Set.of(
			"ROLE_CUSTOMER", "ROLE_RESTAURANT_OWNER", "ROLE_DELIVERY_BOY", "ROLE_ADMIN");

	@Value("${jwt.secret}")
	private String secret;

	@PostConstruct
	void validateConfiguration() {
		getSignKey();
	}

	public String extractUsername(String token) {
		return extractClaim(token, Claims::getSubject);
	}

	public String extractUserId(String token) {
		return extractClaim(token, claims -> claims.get("userId", String.class));
	}

	public String extractRole(String token) {
		return extractClaim(token, claims -> claims.get("role", String.class));
	}

	public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
		return claimsResolver.apply(extractAllClaims(token));
	}

	public boolean isTokenValid(String token) {
		try {
			Claims claims = extractAllClaims(token);
			Date expiration = claims.getExpiration();
			String role = claims.get("role", String.class);
			String userId = claims.get("userId", String.class);
			return ISSUER.equals(claims.getIssuer())
					&& expiration != null
					&& expiration.after(new Date())
					&& claims.getId() != null
					&& claims.getSubject() != null
					&& isUuid(userId)
					&& role != null
					&& ROLES.contains(role)
					&& "access".equals(claims.get("token_type", String.class));
		} catch (JwtException | IllegalArgumentException e) {
			return false;
		}
	}

	private Claims extractAllClaims(String token) {
		return Jwts.parser()
				.verifyWith(getSignKey())
				.build()
				.parseSignedClaims(token)
				.getPayload();
	}

	private boolean isUuid(String value) {
		if (value == null) {
			return false;
		}
		try {
			UUID.fromString(value);
			return true;
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	private SecretKey getSignKey() {
		byte[] keyBytes = Decoders.BASE64.decode(secret);
		if (keyBytes.length < 32) {
			throw new IllegalStateException("JWT_SECRET must decode to at least 256 bits");
		}
		return Keys.hmacShaKeyFor(keyBytes);
	}
}
