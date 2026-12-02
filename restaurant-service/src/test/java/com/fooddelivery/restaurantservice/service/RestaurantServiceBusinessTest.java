package com.fooddelivery.restaurantservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.fooddelivery.restaurantservice.dto.request.MenuItemRequest;
import com.fooddelivery.restaurantservice.dto.request.RestaurantRequest;
import com.fooddelivery.restaurantservice.model.MenuItem;
import com.fooddelivery.restaurantservice.model.Restaurant;
import com.fooddelivery.restaurantservice.model.Restaurant.RestaurantStatus;
import com.fooddelivery.restaurantservice.repository.MenuItemRepository;
import com.fooddelivery.restaurantservice.repository.RestaurantRepository;

@ExtendWith(MockitoExtension.class)
class RestaurantServiceBusinessTest {
	@Mock private RestaurantRepository restaurantRepository;
	@Mock private MenuItemRepository menuItemRepository;
	@InjectMocks private RestaurantService restaurantService;

	private UUID ownerId;
	private UUID restaurantId;
	private Restaurant restaurant;

	@BeforeEach
	void setUp() {
		ownerId = UUID.randomUUID();
		restaurantId = UUID.randomUUID();
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(ownerId.toString(), null));
		restaurant = Restaurant.builder()
				.id(restaurantId)
				.ownerId(ownerId)
				.name("Test Restaurant")
				.cuisineType("Thai")
				.address("1 Test Road")
				.rating(0.0)
				.totalRatings(0)
				.status(RestaurantStatus.CLOSED)
				.active(true)
				.build();
	}

	@AfterEach
	void clearSecurityContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void createSetsOwnerAndInitialBusinessState() {
		RestaurantRequest request = new RestaurantRequest("New Restaurant", "Indian", "2 Main Road",
				"Test City", "12345", null, null, null, null);

		var response = restaurantService.creatRestaurantResponse(request);

		ArgumentCaptor<Restaurant> captor = ArgumentCaptor.forClass(Restaurant.class);
		verify(restaurantRepository).save(captor.capture());
		Restaurant saved = captor.getValue();
		assertEquals(ownerId, saved.getOwnerId());
		assertEquals(RestaurantStatus.CLOSED, saved.getStatus());
		assertTrue(saved.isActive());
		assertEquals(0.0, saved.getRating());
		assertEquals(0, saved.getTotalRatings());
		assertEquals("New Restaurant", response.getName());
	}

	@Test
	void statusToggleAlternatesOpenAndClosedForTheOwner() {
		when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(restaurant));

		var opened = restaurantService.toggleStatus(restaurantId);
		assertEquals(RestaurantStatus.OPEN, opened.getStatus());
		assertEquals(RestaurantStatus.OPEN, restaurant.getStatus());
		verify(restaurantRepository).save(restaurant);

		var closed = restaurantService.toggleStatus(restaurantId);
		assertEquals(RestaurantStatus.CLOSED, closed.getStatus());
		assertEquals(RestaurantStatus.CLOSED, restaurant.getStatus());
		verify(restaurantRepository, org.mockito.Mockito.times(2)).save(restaurant);
	}

	@Test
	void addingMenuItemAssociatesItWithTheRestaurantAndMapsItsFields() {
		when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(restaurant));
		MenuItemRequest request = new MenuItemRequest("Pad Thai", "Rice noodles", 12.5,
				"Main", null, true, false);

		var response = restaurantService.addMenuItem(restaurantId, request);

		ArgumentCaptor<MenuItem> captor = ArgumentCaptor.forClass(MenuItem.class);
		verify(menuItemRepository).save(captor.capture());
		MenuItem saved = captor.getValue();
		assertEquals(restaurant, saved.getRestaurant());
		assertEquals("Pad Thai", saved.getName());
		assertEquals(12.5, saved.getPrice());
		assertTrue(saved.isAvailable());
		assertFalse(saved.isVeg());
		assertEquals(restaurantId, response.getRestaurantId());
	}

	@Test
	void updatingMenuItemUsesRestaurantScopedLookup() {
		UUID itemId = UUID.randomUUID();
		MenuItem item = new MenuItem();
		item.setRestaurant(restaurant);
		item.setName("Old Name");
		when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(restaurant));
		when(menuItemRepository.findByIdAndRestaurant(itemId, restaurant)).thenReturn(Optional.of(item));
		MenuItemRequest request = new MenuItemRequest("New Name", "Updated", 15.0,
				"Main", null, false, true);

		var response = restaurantService.updateMenuItem(restaurantId, itemId, request);

		assertEquals("New Name", item.getName());
		assertEquals(15.0, item.getPrice());
		assertFalse(item.isAvailable());
		assertTrue(item.isVeg());
		assertEquals("New Name", response.getName());
		verify(menuItemRepository).findByIdAndRestaurant(itemId, restaurant);
		verify(menuItemRepository).save(item);
	}

	@Test
	void updatingMenuItemFromAnotherRestaurantIsRejectedWithoutSaving() {
		UUID itemId = UUID.randomUUID();
		when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(restaurant));
		when(menuItemRepository.findByIdAndRestaurant(itemId, restaurant)).thenReturn(Optional.empty());

		assertThrows(RuntimeException.class, () -> restaurantService.updateMenuItem(restaurantId, itemId,
				new MenuItemRequest("Name", "Description", 10.0, "Main", null, true, true)));

		verify(menuItemRepository, never()).save(any(MenuItem.class));
	}
}
