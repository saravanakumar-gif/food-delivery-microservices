package com.fooddelivery.userservice.security;

import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import javax.crypto.SecretKey;

import jakarta.annotation.PostConstruct;
import io.jsonwebtoken.JwtException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

@Component
public class JwtUtil {
	private static final String ISSUER = "food-delivery";
	private static final String ACCESS_TOKEN = "access";
	private static final String REFRESH_TOKEN = "refresh";

	@Value("${jwt.secret}")
	private String secret;

	@Value("${jwt.expiration}")
	private long expiration;

	@Value("${jwt.refresh-expiration}")
	private long refreshExpiration;

	@PostConstruct
	void validateConfiguration() {
		if (expiration <= 0 || refreshExpiration <= 0) {
			throw new IllegalStateException("JWT token expirations must be positive");
		}
		getSignKey();
	}

	public String generateToken(UserDetails userDetails, UUID userId) {
		Map<String, Object> claims = new HashMap<>();
		String role = userDetails.getAuthorities().stream()
				.map(authority -> authority.getAuthority())
				.findFirst()
				.orElseThrow(() -> new IllegalArgumentException("User must have an authority"));
		claims.put("role", role);
		claims.put("userId", userId.toString());
		claims.put("token_type", ACCESS_TOKEN);
		return buildToken(claims, userDetails.getUsername(), expiration);
	}

	public String generateRefreshToken(UserDetails userDetails, UUID userId) {
		Map<String, Object> claims = new HashMap<>();
		claims.put("userId", userId.toString());
		claims.put("token_type", REFRESH_TOKEN);
		return buildToken(claims, userDetails.getUsername(), refreshExpiration);
	}

	private String buildToken(Map<String, Object> claims, String subject, long expiry) {
		return Jwts.builder()
				.claims(claims)
				.issuer(ISSUER)
				.id(UUID.randomUUID().toString())
				.subject(subject)
				.issuedAt(new Date())
				.expiration(new Date(System.currentTimeMillis() + expiry))
				.signWith(getSignKey())
				.compact();
	}

	public boolean validateAccessToken(String token, UserDetails userDetails) {
		try {
			Claims claims = extractAllClaims(token);
			String role = claims.get("role", String.class);
			return isCurrent(claims)
					&& ACCESS_TOKEN.equals(claims.get("token_type", String.class))
					&& userDetails.getUsername().equals(claims.getSubject())
					&& isUuid(claims.get("userId", String.class))
					&& role != null
					&& userDetails.getAuthorities().stream()
							.anyMatch(authority -> role.equals(authority.getAuthority()));
		} catch (JwtException | IllegalArgumentException e) {
			return false;
		}
	}

	public boolean validateRefreshToken(String token) {
		try {
			Claims claims = extractAllClaims(token);
			return isCurrent(claims)
					&& REFRESH_TOKEN.equals(claims.get("token_type", String.class))
					&& claims.getSubject() != null
					&& isUuid(claims.get("userId", String.class))
					&& claims.getId() != null;
		} catch (JwtException | IllegalArgumentException e) {
			return false;
		}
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
		final Claims claims = extractAllClaims(token);
		return claimsResolver.apply(claims);
	}

	private Claims extractAllClaims(String token) {
		return Jwts.parser()
				.verifyWith(getSignKey())
				.build()
				.parseSignedClaims(token)
				.getPayload();
	}

	public long getRefreshExpiration() {
		return refreshExpiration;
	}

	private boolean isCurrent(Claims claims) {
		Date expirationDate = claims.getExpiration();
		return ISSUER.equals(claims.getIssuer())
				&& expirationDate != null
				&& expirationDate.after(new Date());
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