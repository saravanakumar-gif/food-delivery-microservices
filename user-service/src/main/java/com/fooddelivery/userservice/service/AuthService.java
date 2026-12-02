package com.fooddelivery.userservice.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.fooddelivery.userservice.dto.request.LoginRequest;
import com.fooddelivery.userservice.dto.request.RegisterRequest;
import com.fooddelivery.userservice.dto.response.AuthResponse;
import com.fooddelivery.userservice.model.RefreshToken;
import com.fooddelivery.userservice.model.User;
import com.fooddelivery.userservice.repository.RefreshTokenRepository;
import com.fooddelivery.userservice.repository.UserRepository;
import com.fooddelivery.userservice.security.JwtUtil;

@Service
public class AuthService {
	private final UserRepository userRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final PasswordEncoder passwordEncoder;
	private final JwtUtil jwtUtil;
	private final AuthenticationManager authenticationManager;
	private final UserDetailsService userDetailsService;

	public AuthService(UserRepository userRepository, RefreshTokenRepository refreshTokenRepository,
			PasswordEncoder passwordEncoder, JwtUtil jwtUtil, AuthenticationManager authenticationManager,
			UserDetailsService userDetailsService) {
		this.userRepository = userRepository;
		this.refreshTokenRepository = refreshTokenRepository;
		this.passwordEncoder = passwordEncoder;
		this.jwtUtil = jwtUtil;
		this.authenticationManager = authenticationManager;
		this.userDetailsService = userDetailsService;
	}

	@Transactional
	public AuthResponse  register(RegisterRequest request) {
		if(userRepository.existsByEmail(request.getEmail())) {
			throw new RuntimeException("Email already registered!");
		}
		
		if(userRepository.existsByPhone(request.getPhone())) {
			throw new RuntimeException("Phone number already registered!");
		}
		
		User user =User.builder()
				.name(request.getName())
				.email(request.getEmail())
				.password(passwordEncoder.encode(request.getPassword()))
				.phone(request.getPhone())
				.role(User.Role.CUSTOMER)
				.enabled(true)
				.build();

		User savedUser = userRepository.save(user);
		return createAuthResponse(savedUser);
	}

	@Transactional
	public AuthResponse login(LoginRequest request) {
		authenticationManager.authenticate(new UsernamePasswordAuthenticationToken(
				request.getEmail(), request.getPassword()));

		User user = userRepository.findByEmail(request.getEmail())
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));
		return createAuthResponse(user);
	}

	@Transactional
	public AuthResponse refreshToken(String refreshToken) {
		if (!jwtUtil.validateRefreshToken(refreshToken)) {
			throw invalidRefreshToken();
		}

		String tokenHash = hashToken(refreshToken);
		RefreshToken storedToken = refreshTokenRepository.findActiveByTokenHashForUpdate(tokenHash)
				.orElseThrow(AuthService::invalidRefreshToken);
		if (!storedToken.getExpiresAt().isAfter(LocalDateTime.now())) {
			throw invalidRefreshToken();
		}

		UUID userId = UUID.fromString(jwtUtil.extractUserId(refreshToken));
		if (!storedToken.getUserId().equals(userId)) {
			throw invalidRefreshToken();
		}
		User user = userRepository.findById(userId)
				.filter(User::isEnabled)
				.orElseThrow(AuthService::invalidRefreshToken);
		if (!user.getEmail().equals(jwtUtil.extractUsername(refreshToken))) {
			throw invalidRefreshToken();
		}

		storedToken.revoke(LocalDateTime.now());
		refreshTokenRepository.save(storedToken);
		return createAuthResponse(user);
	}

	@Transactional
	public void revokeRefreshToken(String refreshToken) {
		if (!jwtUtil.validateRefreshToken(refreshToken)) {
			throw invalidRefreshToken();
		}
		RefreshToken token = refreshTokenRepository.findActiveByTokenHashForUpdate(hashToken(refreshToken))
				.orElseThrow(AuthService::invalidRefreshToken);
		token.revoke(LocalDateTime.now());
		refreshTokenRepository.save(token);
	}

	private AuthResponse createAuthResponse(User user) {
		UserDetails userDetails = userDetailsService.loadUserByUsername(user.getEmail());
		String accessToken = jwtUtil.generateToken(userDetails, user.getId());
		String refreshToken = jwtUtil.generateRefreshToken(userDetails, user.getId());
		refreshTokenRepository.save(new RefreshToken(
				hashToken(refreshToken),
				user.getId(),
				LocalDateTime.now().plusNanos(jwtUtil.getRefreshExpiration() * 1_000_000)));

		return AuthResponse.builder()
				.accessToken(accessToken)
				.refreshToken(refreshToken)
				.tokenType("Bearer")
				.userId(user.getId())
				.name(user.getName())
				.email(user.getEmail())
				.role(user.getRole())
				.build();
	}

	private static String hashToken(String token) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
					.digest(token.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 is unavailable", e);
		}
	}

	private static ResponseStatusException invalidRefreshToken() {
		return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or revoked refresh token");
	}

}
