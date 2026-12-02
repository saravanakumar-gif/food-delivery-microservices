package com.fooddelivery.orderservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.fooddelivery.orderservice.feignclient.RestaurantServiceClient;
import com.fooddelivery.orderservice.feignclient.UserServiceClient;
import com.fooddelivery.orderservice.config.FeignResilienceExecutor;
import com.fooddelivery.orderservice.event.OrderEventPublisher;
import com.fooddelivery.orderservice.model.Order;
import com.fooddelivery.orderservice.repository.OrderItemRepository;
import com.fooddelivery.orderservice.repository.OrderRepository;

@ExtendWith(MockitoExtension.class)
class OrderAuthorizationSecurityTest {
	@Mock private OrderRepository orderRepository;
	@Mock private OrderItemRepository orderItemRepository;
	@Mock private RestaurantServiceClient restaurantServiceClient;
	@Mock private UserServiceClient userServiceClient;
	@Mock private OrderEventPublisher orderEventPublisher;
	@Mock private FeignResilienceExecutor feignResilienceExecutor;
	@InjectMocks private OrderService orderService;

	@AfterEach
	void clearSecurityContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void deliveryWorkerCannotUpdateAnOrderAssignedToSomeoneElse() {
		UUID workerId = UUID.randomUUID();
		Order order = new Order();
		order.setId(UUID.randomUUID());
		order.setDeliveryBoyId(UUID.randomUUID());
		when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				workerId.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_DELIVERY_BOY"))));

		assertThrows(AccessDeniedException.class,
				() -> orderService.updateOrderStatus(order.getId(), "DELIVERED"));
	}

	@Test
	void assignedDeliveryWorkerCanUpdateOrderStatus() {
		UUID workerId = UUID.randomUUID();
		Order order = new Order();
		order.setId(UUID.randomUUID());
		order.setDeliveryBoyId(workerId);
		when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
		when(orderRepository.save(order)).thenReturn(order);
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				workerId.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_DELIVERY_BOY"))));

		assertEquals(Order.OrderStatus.DELIVERED,
				orderService.updateOrderStatus(order.getId(), "DELIVERED").getStatus());
	}
}
