package com.fooddelivery.e2estubs;

import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class FixtureController {
	@Value("${e2e.customer-id}")
	private UUID customerId;

	@Value("${e2e.address-id}")
	private UUID addressId;

	@Value("${e2e.restaurant-id}")
	private UUID restaurantId;

	@Value("${e2e.menu-item-id}")
	private UUID menuItemId;

	@Value("${e2e.restaurant-owner-id}")
	private UUID restaurantOwnerId;

	@GetMapping("/api/users/{id}")
	public Map<String, Object> getUser(@PathVariable UUID id) {
		requireMatch(id, customerId);
		return Map.of(
				"success", true,
				"message", "Synthetic user fixture",
				"data", Map.of(
						"id", customerId,
						"name", "E2E Synthetic Customer",
						"email", "e2e-customer@example.invalid"));
	}

	@GetMapping("/api/users/addresses/{id}")
	public Map<String, Object> getAddress(@PathVariable UUID id) {
		requireMatch(id, addressId);
		return Map.of(
				"id", addressId,
				"userId", customerId,
				"street", "42 E2E Test Lane",
				"city", "E2E Test City",
				"pincode", "000000");
	}

	@GetMapping("/api/restaurants/{id}")
	public Map<String, Object> getRestaurant(@PathVariable UUID id) {
		requireMatch(id, restaurantId);
		return Map.of(
				"success", true,
				"message", "Synthetic restaurant fixture",
				"data", Map.of(
						"id", restaurantId,
						"name", "E2E Test Restaurant",
						"status", "OPEN",
						"ownerId", restaurantOwnerId));
	}

	@GetMapping("/api/restaurants/menu-items/{id}")
	public Map<String, Object> getMenuItem(@PathVariable UUID id) {
		requireMatch(id, menuItemId);
		return Map.of(
				"success", true,
				"message", "Synthetic menu fixture",
				"data", Map.of(
						"id", menuItemId,
						"restaurantId", restaurantId,
						"name", "E2E Synthetic Meal",
						"price", 12.34,
						"available", true));
	}

	private void requireMatch(UUID actual, UUID expected) {
		if (!expected.equals(actual)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		}
	}
}
