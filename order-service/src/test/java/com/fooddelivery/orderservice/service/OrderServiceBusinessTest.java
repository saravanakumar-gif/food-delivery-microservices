package com.fooddelivery.orderservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.fooddelivery.orderservice.dto.request.OrderItemRequest;
import com.fooddelivery.orderservice.dto.request.OrderRequest;
import com.fooddelivery.orderservice.dto.response.AddressResponse;
import com.fooddelivery.orderservice.dto.response.MenuItemResponse;
import com.fooddelivery.orderservice.dto.response.RestaurantResponse;
import com.fooddelivery.orderservice.dto.response.UserResponse;
import com.fooddelivery.orderservice.config.FeignResilienceExecutor;
import com.fooddelivery.orderservice.event.OrderEventPublisher;
import com.fooddelivery.orderservice.event.OrderPlacedEvent;
import com.fooddelivery.orderservice.feignclient.FeignApiResponse;
import com.fooddelivery.orderservice.feignclient.RestaurantServiceClient;
import com.fooddelivery.orderservice.feignclient.UserServiceClient;
import com.fooddelivery.orderservice.model.Order;
import com.fooddelivery.orderservice.model.Order.PaymentMethod;
import com.fooddelivery.orderservice.model.Order.PaymentStatus;
import com.fooddelivery.orderservice.repository.OrderItemRepository;
import com.fooddelivery.orderservice.repository.OrderRepository;

@ExtendWith(MockitoExtension.class)
class OrderServiceBusinessTest {
	@Mock private OrderRepository orderRepository;
	@Mock private OrderItemRepository orderItemRepository;
	@Mock private RestaurantServiceClient restaurantServiceClient;
	@Mock private UserServiceClient userServiceClient;
	@Mock private OrderEventPublisher orderEventPublisher;
	@Mock private FeignResilienceExecutor feignResilienceExecutor;
	@InjectMocks private OrderService orderService;

	private UUID customerId;
	private UUID restaurantId;
	private UUID addressId;
	private UUID orderId;

	@BeforeEach
	void setUp() {
		customerId = UUID.randomUUID();
		restaurantId = UUID.randomUUID();
		addressId = UUID.randomUUID();
		orderId = UUID.randomUUID();
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				customerId.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
	}

	@AfterEach
	void clearSecurityContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void orderCreationSnapshotsRemoteDataCalculatesTotalsAndPublishesEvent() {
		UUID firstItemId = UUID.randomUUID();
		UUID secondItemId = UUID.randomUUID();
		stubOrderContext();
		when(restaurantServiceClient.getMenuItemById(firstItemId))
				.thenReturn(data(menuItem(firstItemId, restaurantId, "Item 0", 4.5, true)));
		when(restaurantServiceClient.getMenuItemById(secondItemId))
				.thenReturn(data(menuItem(secondItemId, restaurantId, "Item 1", 10.0, true)));
		when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
			Order order = invocation.getArgument(0);
			order.setId(orderId);
			return order;
		});
		OrderRequest request = new OrderRequest(restaurantId, addressId, PaymentMethod.CASH_ON_DELIVERY,
				"TEST10", List.of(new OrderItemRequest(firstItemId, 2),
						new OrderItemRequest(secondItemId, 1)));

		var response = orderService.placeOrder(request);

		assertEquals(orderId, response.getId());
		assertEquals(customerId, response.getCustomerId());
		assertEquals("Test Customer", response.getCustomerName());
		assertEquals("Test Restaurant", response.getRestaurantName());
		assertEquals("1 Main Street, Test City - 12345", response.getDeliveryAddress());
		assertEquals(19.0, response.getSubtotal());
		assertEquals(30.0, response.getDeliveryFee());
		assertEquals(49.0, response.getTotal());
		assertEquals("TEST10", response.getCouponCode());
		assertEquals(2, response.getOrderItems().size());

		ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
		verify(orderRepository).save(orderCaptor.capture());
		assertEquals(Order.OrderStatus.PLACED, orderCaptor.getValue().getStatus());
		assertEquals(restaurantId, orderCaptor.getValue().getRestaurantId());
		assertEquals(2, orderCaptor.getValue().getOrderItems().get(0).getQuantity());
		assertEquals(4.5, orderCaptor.getValue().getOrderItems().get(0).getPriceAtOrder());
		verify(orderItemRepository).saveAll(orderCaptor.getValue().getOrderItems());

		ArgumentCaptor<OrderPlacedEvent> eventCaptor = ArgumentCaptor.forClass(OrderPlacedEvent.class);
		verify(orderEventPublisher).publish(eventCaptor.capture());
		assertEquals(orderId, eventCaptor.getValue().getOrderId());
		assertEquals(customerId, eventCaptor.getValue().getCustomerId());
		assertEquals(49.0, eventCaptor.getValue().getTotal());
		verify(feignResilienceExecutor, times(3)).execute(eq("restaurant-service"), any());
		verify(feignResilienceExecutor, times(2)).execute(eq("user-service"), any());
	}

	@Test
	void orderCreationRejectsAnAddressOwnedByAnotherCustomerBeforePersistence() {
		UUID itemId = UUID.randomUUID();
		stubOrderContext();
		AddressResponse foreignAddress = addressResponse(addressId, UUID.randomUUID());
		when(userServiceClient.getAddressById(addressId)).thenReturn(foreignAddress);

		RuntimeException exception = assertThrows(RuntimeException.class,
				() -> orderService.placeOrder(orderRequest(itemId)));

		assertEquals("Unauthorized address!", exception.getMessage());
		verify(orderRepository, never()).save(any(Order.class));
		verify(orderItemRepository, never()).saveAll(any());
		verify(orderEventPublisher, never()).publish(any());
	}

	@Test
	void orderCreationRejectsUnavailableMenuItemsBeforePersistence() {
		UUID itemId = UUID.randomUUID();
		stubOrderContext();
		MenuItemResponse unavailable = menuItem(itemId, restaurantId, "Unavailable", 10.0, false);
		when(restaurantServiceClient.getMenuItemById(itemId)).thenReturn(data(unavailable));

		RuntimeException exception = assertThrows(RuntimeException.class,
				() -> orderService.placeOrder(orderRequest(itemId)));

		assertEquals("Unavailable is currently unavailable!", exception.getMessage());
		verify(orderRepository, never()).save(any(Order.class));
		verify(orderEventPublisher, never()).publish(any());
	}

	@Test
	void orderCreationRejectsMenuItemsFromAnotherRestaurantBeforePersistence() {
		UUID itemId = UUID.randomUUID();
		stubOrderContext();
		MenuItemResponse foreignItem = menuItem(itemId, UUID.randomUUID(), "Foreign", 10.0, true);
		when(restaurantServiceClient.getMenuItemById(itemId)).thenReturn(data(foreignItem));

		RuntimeException exception = assertThrows(RuntimeException.class,
				() -> orderService.placeOrder(orderRequest(itemId)));

		assertEquals("Menu item does not belong to this restaurant!", exception.getMessage());
		verify(orderRepository, never()).save(any(Order.class));
		verify(orderEventPublisher, never()).publish(any());
	}

	@Test
	void orderCreationRejectsZeroMenuItemPriceBeforePersistence() {
		assertInvalidMenuPrice(0.0);
	}

	@Test
	void orderCreationRejectsNegativeMenuItemPriceBeforePersistence() {
		assertInvalidMenuPrice(-0.01);
	}

	@Test
	void orderCreationRejectsMissingMenuItemPriceBeforePersistence() {
		assertInvalidMenuPrice(null);
	}

	@Test
	void paymentStatusAllowsPendingToPaidAndPaidToRefunded() {
		Order order = new Order();
		order.setId(orderId);
		when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));

		orderService.updatePaymentStatus(orderId, "PAID");
		assertEquals(PaymentStatus.PAID, order.getPaymentStatus());
		orderService.updatePaymentStatus(orderId, "REFUNDED");
		assertEquals(PaymentStatus.REFUNDED, order.getPaymentStatus());
		verify(orderRepository, org.mockito.Mockito.times(2)).save(order);
	}

	@Test
	void paymentStatusRejectsInvalidTransitionsAndNames() {
		Order order = new Order();
		order.setId(orderId);
		order.setPaymentStatus(PaymentStatus.PAID);
		when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));

		assertThrows(IllegalStateException.class, () -> orderService.updatePaymentStatus(orderId, "FAILED"));
		assertThrows(IllegalArgumentException.class, () -> orderService.updatePaymentStatus(orderId, "UNKNOWN"));
		assertThrows(IllegalArgumentException.class, () -> orderService.updatePaymentStatus(orderId, null));

		verify(orderRepository, never()).save(order);
	}

	private void stubOrderContext() {
		doAnswer(invocation -> ((Supplier<?>) invocation.getArgument(1)).get())
				.when(feignResilienceExecutor).execute(anyString(), any());
		RestaurantResponse restaurant = new RestaurantResponse();
		restaurant.setId(restaurantId);
		restaurant.setOwnerId(UUID.randomUUID());
		restaurant.setName("Test Restaurant");
		restaurant.setStatus("OPEN");
		when(restaurantServiceClient.getRestaurantById(restaurantId)).thenReturn(data(restaurant));

		UserResponse customer = new UserResponse();
		customer.setId(customerId);
		customer.setName("Test Customer");
		when(userServiceClient.getUserById(customerId)).thenReturn(data(customer));
		when(userServiceClient.getAddressById(addressId)).thenReturn(addressResponse(addressId, customerId));
	}

	private OrderRequest orderRequest(UUID itemId) {
		return new OrderRequest(restaurantId, addressId, PaymentMethod.CASH_ON_DELIVERY,
				null, List.of(new OrderItemRequest(itemId, 1)));
	}

	private AddressResponse addressResponse(UUID id, UUID ownerId) {
		AddressResponse address = new AddressResponse();
		address.setId(id);
		address.setUserId(ownerId);
		address.setStreet("1 Main Street");
		address.setCity("Test City");
		address.setPincode("12345");
		return address;
	}

	private MenuItemResponse menuItem(UUID id, UUID restaurant, String name, Double price, boolean available) {
		MenuItemResponse item = new MenuItemResponse();
		item.setId(id);
		item.setRestaurantId(restaurant);
		item.setName(name);
		item.setPrice(price);
		item.setAvailable(available);
		return item;
	}

	private void assertInvalidMenuPrice(Double price) {
		UUID itemId = UUID.randomUUID();
		stubOrderContext();
		when(restaurantServiceClient.getMenuItemById(itemId))
				.thenReturn(data(menuItem(itemId, restaurantId, "Invalid price", price, true)));

		assertThrows(IllegalArgumentException.class,
				() -> orderService.placeOrder(orderRequest(itemId)));

		verify(orderRepository, never()).save(any(Order.class));
		verify(orderItemRepository, never()).saveAll(any());
		verify(orderEventPublisher, never()).publish(any());
	}

	private <T> FeignApiResponse<T> data(T value) {
		FeignApiResponse<T> response = new FeignApiResponse<>();
		response.setSuccess(true);
		response.setData(value);
		return response;
	}
}
