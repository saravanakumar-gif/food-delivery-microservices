package com.fooddelivery.orderservice.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import com.fooddelivery.orderservice.model.Order;
import com.fooddelivery.orderservice.model.OrderItem;

@DataJpaTest
@ActiveProfiles("test")
class OrderRepositoryIntegrationTest {
	@Autowired private OrderRepository orderRepository;
	@Autowired private OrderItemRepository orderItemRepository;

	@Test
	void persistsOrderAndCascadesItsItemsAndOwnershipFinders() {
		UUID customerId = UUID.randomUUID();
		UUID restaurantOwnerId = UUID.randomUUID();
		UUID deliveryBoyId = UUID.randomUUID();
		Order order = order(customerId, restaurantOwnerId, deliveryBoyId);
		OrderItem item = new OrderItem();
		item.setOrder(order);
		item.setMenuItemId(UUID.randomUUID());
		item.setMenuItemName("Test Meal");
		item.setQuantity(2);
		item.setPriceAtOrder(12.5);
		order.setOrderItems(List.of(item));
		Order persisted = orderRepository.saveAndFlush(order);

		assertEquals(1, orderItemRepository.findAll().size());
		assertEquals(persisted.getId(), orderRepository.findByCustomerIdOrderByCreatedAtDesc(customerId).get(0).getId());
		assertEquals(persisted.getId(),
				orderRepository.findByRestaurantOwnerIdOrderByCreatedAtDesc(restaurantOwnerId).get(0).getId());
		assertEquals(persisted.getId(),
				orderRepository.findByDeliveryBoyIdOrderByCreatedAtDesc(deliveryBoyId).get(0).getId());
		assertEquals(2, orderRepository.findById(persisted.getId()).orElseThrow()
				.getOrderItems().get(0).getQuantity());
	}

	private Order order(UUID customerId, UUID ownerId, UUID deliveryBoyId) {
		Order order = new Order();
		order.setCustomerId(customerId);
		order.setCustomerName("Test Customer");
		order.setRestaurantId(UUID.randomUUID());
		order.setRestaurantName("Test Restaurant");
		order.setRestaurantOwnerId(ownerId);
		order.setDeliveryBoyId(deliveryBoyId);
		order.setDeliveryAddressId(UUID.randomUUID());
		order.setDeliveryAddressText("Test Address");
		order.setPaymentMethod(Order.PaymentMethod.CASH_ON_DELIVERY);
		order.setStatus(Order.OrderStatus.PLACED);
		order.setPaymentStatus(Order.PaymentStatus.PENDING);
		order.setSubtotal(25.0);
		order.setDeliveryFee(30.0);
		order.setTotal(55.0);
		return order;
	}
}
