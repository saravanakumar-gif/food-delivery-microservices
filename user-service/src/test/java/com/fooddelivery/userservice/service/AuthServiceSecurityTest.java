package com.fooddelivery.userservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import com.fooddelivery.userservice.dto.request.LoginRequest;
import com.fooddelivery.userservice.dto.request.RegisterRequest;
import com.fooddelivery.userservice.model.RefreshToken;
import com.fooddelivery.userservice.model.User;
import com.fooddelivery.userservice.repository.RefreshTokenRepository;
import com.fooddelivery.userservice.repository.UserRepository;
import com.fooddelivery.userservice.security.JwtUtil;

@ExtendWith(MockitoExtension.class)
class AuthServiceSecurityTest {
	@Mock private UserRepository userRepository;
	@Mock private RefreshTokenRepository refreshTokenRepository;
	@Mock private PasswordEncoder passwordEncoder;
	@Mock private JwtUtil jwtUtil;
	@Mock private AuthenticationManager authenticationManager;
	@Mock private UserDetailsService userDetailsService;
	@InjectMocks private AuthService authService;

	private UUID userId;
	private User user;
	private UserDetails userDetails;

	@BeforeEach
	void setUp() {
		userId = UUID.randomUUID();
		user = User.builder()
				.id(userId)
				.name("Test User")
				.email("test@example.com")
				.password("encoded")
				.phone("1234567890")
				.role(User.Role.CUSTOMER)
				.enabled(true)
				.build();
		userDetails = org.springframework.security.core.userdetails.User
				.withUsername(user.getEmail())
				.password(user.getPassword())
				.authorities("ROLE_CUSTOMER")
				.build();
	}

	@Test
	void registrationIgnoresRequestedPrivilegedRole() {
		RegisterRequest request = new RegisterRequest("Test User", user.getEmail(), "password",
				user.getPhone(), User.Role.ADMIN);
		when(userRepository.existsByEmail(user.getEmail())).thenReturn(false);
		when(userRepository.existsByPhone(user.getPhone())).thenReturn(false);
		when(passwordEncoder.encode("password")).thenReturn("encoded");
		when(userRepository.save(any(User.class))).thenReturn(user);
		when(userDetailsService.loadUserByUsername(user.getEmail())).thenReturn(userDetails);
		when(jwtUtil.generateToken(userDetails, userId)).thenReturn("access");
		when(jwtUtil.generateRefreshToken(userDetails, userId)).thenReturn("refresh");
		when(jwtUtil.getRefreshExpiration()).thenReturn(60_000L);

		assertEquals(User.Role.CUSTOMER, authService.register(request).getRole());

		ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
		verify(userRepository).save(userCaptor.capture());
		assertEquals(User.Role.CUSTOMER, userCaptor.getValue().getRole());
		verify(refreshTokenRepository).save(any(RefreshToken.class));
	}

	@Test
	void registrationRejectsAnExistingEmailBeforeEncodingOrSaving() {
		RegisterRequest request = new RegisterRequest("Test User", user.getEmail(), "password",
				user.getPhone(), User.Role.CUSTOMER);
		when(userRepository.existsByEmail(user.getEmail())).thenReturn(true);

		RuntimeException exception = assertThrows(RuntimeException.class, () -> authService.register(request));

		assertEquals("Email already registered!", exception.getMessage());
		verify(passwordEncoder, never()).encode(anyString());
		verify(userRepository, never()).save(any(User.class));
	}

	@Test
	void registrationRejectsAnExistingPhoneBeforeSaving() {
		RegisterRequest request = new RegisterRequest("Test User", "other@example.com", "password",
				user.getPhone(), User.Role.CUSTOMER);
		when(userRepository.existsByEmail("other@example.com")).thenReturn(false);
		when(userRepository.existsByPhone(user.getPhone())).thenReturn(true);

		RuntimeException exception = assertThrows(RuntimeException.class, () -> authService.register(request));

		assertEquals("Phone number already registered!", exception.getMessage());
		verify(passwordEncoder, never()).encode(anyString());
		verify(userRepository, never()).save(any(User.class));
	}

	@Test
	void loginRejectsBadCredentialsWithoutIssuingTokens() {
		doThrow(new BadCredentialsException("Bad credentials"))
				.when(authenticationManager).authenticate(any(UsernamePasswordAuthenticationToken.class));

		assertThrows(BadCredentialsException.class,
				() -> authService.login(new LoginRequest(user.getEmail(), "wrong-password")));

		verify(userRepository, never()).findByEmail(anyString());
		verifyNoTokenCreated();
	}

	@Test
	void refreshRotatesAndRevokesThePreviousToken() {
		RefreshToken storedToken = new RefreshToken("stored-hash", userId,
				java.time.LocalDateTime.now().plusMinutes(10));
		when(jwtUtil.validateRefreshToken("old-refresh")).thenReturn(true);
		when(jwtUtil.extractUserId("old-refresh")).thenReturn(userId.toString());
		when(jwtUtil.extractUsername("old-refresh")).thenReturn(user.getEmail());
		when(refreshTokenRepository.findActiveByTokenHashForUpdate(anyString())).thenReturn(Optional.of(storedToken));
		when(userRepository.findById(userId)).thenReturn(Optional.of(user));
		when(userDetailsService.loadUserByUsername(user.getEmail())).thenReturn(userDetails);
		when(jwtUtil.generateToken(userDetails, userId)).thenReturn("new-access");
		when(jwtUtil.generateRefreshToken(userDetails, userId)).thenReturn("new-refresh");
		when(jwtUtil.getRefreshExpiration()).thenReturn(60_000L);

		assertEquals("new-refresh", authService.refreshToken("old-refresh").getRefreshToken());
		org.junit.jupiter.api.Assertions.assertNotNull(storedToken.getRevokedAt());
		verify(refreshTokenRepository, org.mockito.Mockito.times(2)).save(any(RefreshToken.class));
		ArgumentCaptor<RefreshToken> tokenCaptor = ArgumentCaptor.forClass(RefreshToken.class);
		verify(refreshTokenRepository, org.mockito.Mockito.times(2)).save(tokenCaptor.capture());
		RefreshToken rotatedToken = tokenCaptor.getAllValues().get(1);
		assertNotEquals("new-refresh", rotatedToken.getTokenHash());
		assertEquals(64, rotatedToken.getTokenHash().length());
	}

	@Test
	void refreshRejectsAnExpiredStoredToken() {
		RefreshToken expiredToken = new RefreshToken("expired-hash", userId,
				java.time.LocalDateTime.now().minusSeconds(1));
		when(jwtUtil.validateRefreshToken("expired-refresh")).thenReturn(true);
		when(refreshTokenRepository.findActiveByTokenHashForUpdate(anyString()))
				.thenReturn(Optional.of(expiredToken));

		ResponseStatusException exception = assertThrows(ResponseStatusException.class,
				() -> authService.refreshToken("expired-refresh"));

		assertEquals(401, exception.getStatusCode().value());
		verify(userRepository, never()).findById(userId);
		verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
	}

	@Test
	void refreshRejectsAStoredTokenBoundToAnotherUser() {
		RefreshToken tokenForAnotherUser = new RefreshToken("stored-hash", UUID.randomUUID(),
				java.time.LocalDateTime.now().plusMinutes(10));
		when(jwtUtil.validateRefreshToken("mismatched-refresh")).thenReturn(true);
		when(refreshTokenRepository.findActiveByTokenHashForUpdate(anyString()))
				.thenReturn(Optional.of(tokenForAnotherUser));
		when(jwtUtil.extractUserId("mismatched-refresh")).thenReturn(userId.toString());

		ResponseStatusException exception = assertThrows(ResponseStatusException.class,
				() -> authService.refreshToken("mismatched-refresh"));

		assertEquals(401, exception.getStatusCode().value());
		verify(userRepository, never()).findById(userId);
		verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
	}

	@Test
	void refreshRejectsAnInvalidJwtBeforeLookingUpStoredTokens() {
		when(jwtUtil.validateRefreshToken("malformed-refresh")).thenReturn(false);

		ResponseStatusException exception = assertThrows(ResponseStatusException.class,
				() -> authService.refreshToken("malformed-refresh"));

		assertEquals(401, exception.getStatusCode().value());
		verify(refreshTokenRepository, never()).findActiveByTokenHashForUpdate(anyString());
	}

	@Test
	void refreshRejectsRevokedOrUnknownToken() {
		when(jwtUtil.validateRefreshToken("replayed-refresh")).thenReturn(true);
		when(refreshTokenRepository.findActiveByTokenHashForUpdate(anyString())).thenReturn(Optional.empty());

		ResponseStatusException exception = assertThrows(ResponseStatusException.class,
				() -> authService.refreshToken("replayed-refresh"));
		assertEquals(401, exception.getStatusCode().value());
	}

	@Test
	void logoutRevokesTheStoredRefreshToken() {
		RefreshToken storedToken = new RefreshToken("stored-hash", userId,
				java.time.LocalDateTime.now().plusMinutes(10));
		when(jwtUtil.validateRefreshToken("refresh-to-revoke")).thenReturn(true);
		when(refreshTokenRepository.findActiveByTokenHashForUpdate(anyString())).thenReturn(Optional.of(storedToken));

		authService.revokeRefreshToken("refresh-to-revoke");

		org.junit.jupiter.api.Assertions.assertNotNull(storedToken.getRevokedAt());
		verify(refreshTokenRepository).save(storedToken);
	}

	private void verifyNoTokenCreated() {
		verify(jwtUtil, never()).generateToken(any(UserDetails.class), any(UUID.class));
		verify(jwtUtil, never()).generateRefreshToken(any(UserDetails.class), any(UUID.class));
		verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
	}
}
