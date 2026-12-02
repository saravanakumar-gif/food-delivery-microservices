package com.fooddelivery.userservice.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fooddelivery.userservice.model.Address;
import com.fooddelivery.userservice.model.User;
import com.fooddelivery.userservice.repository.AddressRepository;
import com.fooddelivery.userservice.repository.RefreshTokenRepository;
import com.fooddelivery.userservice.repository.UserRepository;
import com.fooddelivery.userservice.security.JwtUtil;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserControllerSecurityTest {
	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private ObjectMapper objectMapper;
	@Autowired
	private UserRepository userRepository;
	@Autowired
	private AddressRepository addressRepository;
	@Autowired
	private RefreshTokenRepository refreshTokenRepository;
	@Autowired
	private PasswordEncoder passwordEncoder;
	@Autowired
	private UserDetailsService userDetailsService;
	@Autowired
	private JwtUtil jwtUtil;

	private User owner;
	private User otherUser;

	@BeforeEach
	void setUp() {
		refreshTokenRepository.deleteAll();
		addressRepository.deleteAll();
		userRepository.deleteAll();
		owner = userRepository.saveAndFlush(user("owner"));
		otherUser = userRepository.saveAndFlush(user("other"));
	}

	@AfterEach
	void cleanUp() {
		refreshTokenRepository.deleteAll();
		addressRepository.deleteAll();
		userRepository.deleteAll();
	}

	@Test
	void profileRequiresAValidJwtAndEnforcesUserOwnership() throws Exception {
		mockMvc.perform(get("/api/users/profile"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/users/profile").header("Authorization", "Bearer invalid"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/users/profile").header("Authorization", bearer(owner)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.id").value(owner.getId().toString()));
		mockMvc.perform(get("/api/users/{id}", otherUser.getId())
						.header("Authorization", bearer(owner)))
				.andExpect(status().isForbidden());
	}

	@Test
	void registrationRejectsInvalidPayloadAndIgnoresRequestedPrivilegedRole() throws Exception {
		mockMvc.perform(post("/api/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\":\"\",\"email\":\"not-an-email\",\"password\":\"x\","
								+ "\"phone\":\"123\",\"role\":\"ADMIN\"}"))
				.andExpect(status().isBadRequest());

		mockMvc.perform(post("/api/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsBytes(java.util.Map.of(
								"name", "New Customer",
								"email", "new-customer@example.test",
								"password", "test-password",
								"phone", "5555550123",
								"role", "ADMIN"))))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.role").value("CUSTOMER"));
	}

	@Test
	void addressEndpointsRequireAuthenticationAndScopeReadsAndDeletesToOwner() throws Exception {
		Address foreignAddress = addressRepository.saveAndFlush(new Address(
				null, otherUser, "Other Street", "Test City", "12345", null, null, false));

		mockMvc.perform(get("/api/users/addresses"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/users/addresses")
						.header("Authorization", bearer(owner)))
				.andExpect(status().isOk());
		mockMvc.perform(get("/api/users/addresses/{id}", foreignAddress.getId())
						.header("Authorization", bearer(owner)))
				.andExpect(status().isNotFound());
		mockMvc.perform(delete("/api/users/addresses/{id}", foreignAddress.getId())
						.header("Authorization", bearer(owner)))
				.andExpect(status().isNotFound());
	}

	private User user(String suffix) {
		return User.builder()
				.name("Test " + suffix)
				.email(suffix + "-" + UUID.randomUUID() + "@example.test")
				.password(passwordEncoder.encode("test-password"))
				.phone(String.format("%010d", Math.abs(UUID.randomUUID().getLeastSignificantBits() % 1_000_000_000L)))
				.role(User.Role.CUSTOMER)
				.enabled(true)
				.build();
	}

	private String bearer(User user) {
		return "Bearer " + jwtUtil.generateToken(
				userDetailsService.loadUserByUsername(user.getEmail()), user.getId());
	}
}
