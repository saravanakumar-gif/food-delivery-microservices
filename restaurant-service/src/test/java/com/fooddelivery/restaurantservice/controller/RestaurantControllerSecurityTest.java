package com.fooddelivery.restaurantservice.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Date;
import java.util.UUID;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fooddelivery.restaurantservice.model.MenuItem;
import com.fooddelivery.restaurantservice.model.Restaurant;
import com.fooddelivery.restaurantservice.repository.MenuItemRepository;
import com.fooddelivery.restaurantservice.repository.RestaurantRepository;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RestaurantControllerSecurityTest {
	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private ObjectMapper objectMapper;
	@Autowired
	private RestaurantRepository restaurantRepository;
	@Autowired
	private MenuItemRepository menuItemRepository;
	@Value("${jwt.secret}")
	private String jwtSecret;

	@BeforeEach
	void setUp() {
		menuItemRepository.deleteAll();
		restaurantRepository.deleteAll();
	}

	@AfterEach
	void cleanUp() {
		menuItemRepository.deleteAll();
		restaurantRepository.deleteAll();
	}

	@Test
	void publicReadsRemainOpenAndOwnerMutationsRequireAuthenticationAndRole() throws Exception {
		mockMvc.perform(get("/api/restaurants"))
				.andExpect(status().isOk());
		mockMvc.perform(post("/api/restaurants")
						.contentType(MediaType.APPLICATION_JSON)
						.content(validRestaurantJson()))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(post("/api/restaurants")
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_CUSTOMER"))
						.contentType(MediaType.APPLICATION_JSON)
						.content(validRestaurantJson()))
				.andExpect(status().isForbidden());
		mockMvc.perform(post("/api/restaurants")
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_RESTAURANT_OWNER"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\":\"\",\"cuisineType\":\"\",\"address\":\"\"}"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void ownerCanCreateAndUpdateRestaurantButAnotherOwnerIsRejected() throws Exception {
		UUID ownerId = UUID.randomUUID();
		MvcResult createResult = mockMvc.perform(post("/api/restaurants")
						.header("Authorization", bearer(ownerId, "ROLE_RESTAURANT_OWNER"))
						.contentType(MediaType.APPLICATION_JSON)
						.content(validRestaurantJson()))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.ownerId").value(ownerId.toString()))
				.andReturn();
		JsonNode created = objectMapper.readTree(createResult.getResponse().getContentAsString());
		UUID restaurantId = UUID.fromString(created.path("data").path("id").asText());

		mockMvc.perform(put("/api/restaurants/{id}", restaurantId)
						.contentType(MediaType.APPLICATION_JSON)
						.content(validRestaurantJson()))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(put("/api/restaurants/{id}", restaurantId)
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_CUSTOMER"))
						.contentType(MediaType.APPLICATION_JSON)
						.content(validRestaurantJson()))
				.andExpect(status().isForbidden());

		mockMvc.perform(put("/api/restaurants/{id}", restaurantId)
						.header("Authorization", bearer(ownerId, "ROLE_RESTAURANT_OWNER"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\":\"Updated Restaurant\",\"cuisineType\":\"Thai\","
								+ "\"address\":\"2 Test Road\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.name").value("Updated Restaurant"));

		Restaurant restaurant = restaurantRepository.findById(restaurantId).orElseThrow();
		MenuItem menuItem = new MenuItem();
		menuItem.setRestaurant(restaurant);
		menuItem.setName("Test Meal");
		menuItem.setPrice(12.5);
		menuItem.setAvailable(true);
		menuItem.setVeg(true);
		menuItem = menuItemRepository.saveAndFlush(menuItem);

		UUID nonOwnerId = UUID.randomUUID();
		String nonOwnerAuthorization = bearer(nonOwnerId, "ROLE_RESTAURANT_OWNER");
		String validMenuItemJson = "{\"name\":\"Updated Meal\",\"description\":\"Test description\","
				+ "\"price\":15.0,\"category\":\"Main\",\"available\":true,\"veg\":true}";

		assertForbiddenWithoutDetails(mockMvc.perform(put("/api/restaurants/{id}", restaurantId)
						.header("Authorization", nonOwnerAuthorization)
						.contentType(MediaType.APPLICATION_JSON)
						.content(validRestaurantJson()))
				.andReturn());
		assertForbiddenWithoutDetails(mockMvc.perform(patch("/api/restaurants/{id}/status", restaurantId)
						.header("Authorization", nonOwnerAuthorization))
				.andReturn());
		assertForbiddenWithoutDetails(mockMvc.perform(post("/api/restaurants/{id}/menu", restaurantId)
						.header("Authorization", nonOwnerAuthorization)
						.contentType(MediaType.APPLICATION_JSON)
						.content(validMenuItemJson))
				.andReturn());
		assertForbiddenWithoutDetails(mockMvc.perform(put(
								"/api/restaurants/{id}/menu/{itemId}", restaurantId, menuItem.getId())
						.header("Authorization", nonOwnerAuthorization)
						.contentType(MediaType.APPLICATION_JSON)
						.content(validMenuItemJson))
				.andReturn());
		assertForbiddenWithoutDetails(mockMvc.perform(delete(
								"/api/restaurants/{id}/menu/{itemId}", restaurantId, menuItem.getId())
						.header("Authorization", nonOwnerAuthorization))
				.andReturn());
	}

	private void assertForbiddenWithoutDetails(MvcResult result) throws Exception {
		assertEquals(403, result.getResponse().getStatus());
		String body = result.getResponse().getContentAsString();
		assertFalse(body.contains("Access denied"));
		assertFalse(body.contains("AccessDeniedException"));
		assertFalse(body.contains("Unauthorized!"));
	}

	private String validRestaurantJson() {
		return "{\"name\":\"Test Restaurant\",\"cuisineType\":\"Thai\",\"address\":\"1 Test Road\","
				+ "\"city\":\"Test City\",\"pincode\":\"12345\"}";
	}

	private String bearer(UUID userId, String role) {
		SecretKey key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtSecret));
		String token = Jwts.builder()
				.issuer("food-delivery")
				.id(UUID.randomUUID().toString())
				.subject(userId.toString())
				.claim("userId", userId.toString())
				.claim("role", role)
				.claim("token_type", "access")
				.issuedAt(new Date())
				.expiration(new Date(System.currentTimeMillis() + 60_000))
				.signWith(key)
				.compact();
		return "Bearer " + token;
	}
}
