package com.fooddelivery.restaurantservice.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import com.fooddelivery.restaurantservice.model.MenuItem;
import com.fooddelivery.restaurantservice.model.Restaurant;
import com.fooddelivery.restaurantservice.model.Restaurant.RestaurantStatus;

@DataJpaTest
@ActiveProfiles("test")
class RestaurantRepositoryIntegrationTest {
	@Autowired private RestaurantRepository restaurantRepository;
	@Autowired private MenuItemRepository menuItemRepository;

	@Test
	void restaurantSearchAndOwnerQueriesReturnOnlyMatchingActiveRows() {
		UUID ownerId = UUID.randomUUID();
		Restaurant active = restaurant(ownerId, "Curry House", "Indian", "Test City", true);
		Restaurant inactive = restaurant(ownerId, "Old Curry House", "Indian", "Test City", false);
		restaurantRepository.saveAndFlush(active);
		restaurantRepository.saveAndFlush(inactive);

		assertEquals(1, restaurantRepository.findByActiveTrue().size());
		assertEquals(2, restaurantRepository.findByOwnerId(ownerId).size());
		assertEquals(active.getId(), restaurantRepository.searchRestaurants("CURRY").get(0).getId());
		assertEquals(active.getId(), restaurantRepository.findByIdAndActiveTrue(active.getId())
				.orElseThrow().getId());
		assertTrue(restaurantRepository.findByIdAndActiveTrue(inactive.getId()).isEmpty());
		assertEquals(1, restaurantRepository.findByCity("Test City").size());
	}

	@Test
	void menuFindersPreserveRestaurantRelationshipAndAvailabilityFilters() {
		Restaurant restaurant = restaurantRepository.saveAndFlush(
				restaurant(UUID.randomUUID(), "Menu House", "Thai", "Test City", true));
		MenuItem available = menuItem(restaurant, "Noodles", "Main", true);
		MenuItem unavailable = menuItem(restaurant, "Tea", "Drinks", false);
		Restaurant otherRestaurant = restaurantRepository.saveAndFlush(
				restaurant(UUID.randomUUID(), "Other", "Other", "Other City", true));
		menuItemRepository.saveAndFlush(available);
		menuItemRepository.saveAndFlush(unavailable);

		assertEquals(2, menuItemRepository.findByRestaurant(restaurant).size());
		assertEquals(1, menuItemRepository.findByRestaurantAndAvailableTrue(restaurant).size());
		assertEquals(1, menuItemRepository.findByRestaurantAndCategory(restaurant, "Drinks").size());
		assertEquals(available.getId(), menuItemRepository.findByIdAndRestaurant(available.getId(), restaurant)
				.orElseThrow().getId());
		assertTrue(menuItemRepository.findByIdAndRestaurant(available.getId(), otherRestaurant).isEmpty());
	}

	private Restaurant restaurant(UUID ownerId, String name, String cuisine, String city, boolean active) {
		return Restaurant.builder()
				.ownerId(ownerId)
				.name(name)
				.cuisineType(cuisine)
				.address("1 Test Road")
				.city(city)
				.pincode("12345")
				.rating(0.0)
				.totalRatings(0)
				.status(RestaurantStatus.CLOSED)
				.active(active)
				.build();
	}

	private MenuItem menuItem(Restaurant restaurant, String name, String category, boolean available) {
		MenuItem item = new MenuItem();
		item.setRestaurant(restaurant);
		item.setName(name);
		item.setDescription("Test description");
		item.setPrice(10.0);
		item.setCategory(category);
		item.setAvailable(available);
		item.setVeg(true);
		return item;
	}
}
