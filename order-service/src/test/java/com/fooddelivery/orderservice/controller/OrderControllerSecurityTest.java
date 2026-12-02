package com.fooddelivery.orderservice.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

import com.fooddelivery.orderservice.model.Order;
import com.fooddelivery.orderservice.model.Order.OrderStatus;
import com.fooddelivery.orderservice.model.Order.PaymentMethod;
import com.fooddelivery.orderservice.model.Order.PaymentStatus;
import com.fooddelivery.orderservice.repository.OrderRepository;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OrderControllerSecurityTest {
	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private OrderRepository orderRepository;
	@Value("${jwt.secret}")
	private String jwtSecret;
	@Value("${internal.service-token}")
	private String internalServiceToken;

	@BeforeEach
	void setUp() {
		orderRepository.deleteAll();
	}

	@AfterEach
	void cleanUp() {
		orderRepository.deleteAll();
	}

	@Test
	void customerCanReadAndCancelOnlyTheirOwnOrder() throws Exception {
		UUID customerId = UUID.randomUUID();
		Order order = saveOrder(customerId, UUID.randomUUID(), UUID.randomUUID());

		mockMvc.perform(get("/api/orders/{id}", order.getId()))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/orders/{id}", order.getId())
						.header("Authorization", "Bearer invalid"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/orders/{id}", order.getId())
						.header("Authorization", bearer(customerId, "ROLE_CUSTOMER")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.id").value(order.getId().toString()));
		mockMvc.perform(get("/api/orders/{id}", order.getId())
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_CUSTOMER")))
				.andExpect(status().isForbidden());
		mockMvc.perform(patch("/api/orders/{id}/cancel", order.getId())
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_CUSTOMER")))
				.andExpect(status().isForbidden());
		mockMvc.perform(patch("/api/orders/{id}/cancel", order.getId())
						.header("Authorization", bearer(customerId, "ROLE_CUSTOMER")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.status").value("CANCELLED"));
	}

	@Test
	void deliveryWorkerCanAccessAndUpdateOnlyAnAssignedOrder() throws Exception {
		UUID assignedWorker = UUID.randomUUID();
		Order order = saveOrder(UUID.randomUUID(), UUID.randomUUID(), assignedWorker);

		mockMvc.perform(get("/api/orders/{id}", order.getId())
						.header("Authorization", bearer(assignedWorker, "ROLE_DELIVERY_BOY")))
				.andExpect(status().isOk());
		mockMvc.perform(get("/api/orders/{id}", order.getId())
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_DELIVERY_BOY")))
				.andExpect(status().isForbidden());
		mockMvc.perform(patch("/api/orders/{id}/status", order.getId())
						.param("status", "DELIVERED")
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_DELIVERY_BOY")))
				.andExpect(status().isForbidden());
		mockMvc.perform(patch("/api/orders/{id}/status", order.getId())
						.param("status", "DELIVERED")
						.header("Authorization", bearer(assignedWorker, "ROLE_DELIVERY_BOY")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.status").value("DELIVERED"));
	}

	@Test
	void paymentStatusRequiresTheInternalServiceCredential() throws Exception {
		Order order = saveOrder(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

		mockMvc.perform(patch("/api/orders/{id}/payment-status", order.getId())
						.param("status", "PAID"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(patch("/api/orders/{id}/payment-status", order.getId())
						.param("status", "PAID")
						.header("X-Internal-Service-Token", "invalid-internal-token"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(patch("/api/orders/{id}/payment-status", order.getId())
						.param("status", "PAID")
						.header("X-Internal-Service-Token", internalServiceToken)
						.with(request -> {
							request.setServletPath("/api/orders/" + order.getId() + "/payment-status");
							return request;
						}))
				.andExpect(status().isOk());
	}

	@Test
	void placeOrderRejectsInvalidRequestBeforeCallingDownstreamServices() throws Exception {
		mockMvc.perform(post("/api/orders")
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_CUSTOMER"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"restaurantId\":null,\"addressId\":null,"
								+ "\"paymentMethod\":null,\"items\":[]}"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/orders")
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_CUSTOMER"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"restaurantId\":\"" + UUID.randomUUID()
								+ "\",\"addressId\":\"" + UUID.randomUUID()
								+ "\",\"paymentMethod\":\"CASH_ON_DELIVERY\",\"items\":[{\"menuItemId\":\""
								+ UUID.randomUUID() + "\",\"quantity\":0}]}"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/orders")
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_CUSTOMER"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"restaurantId\":\"" + UUID.randomUUID()
								+ "\",\"addressId\":\"" + UUID.randomUUID()
								+ "\",\"paymentMethod\":\"CASH_ON_DELIVERY\",\"items\":[{\"menuItemId\":null,"
								+ "\"quantity\":1}]}"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/orders")
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_CUSTOMER"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"restaurantId\":\"" + UUID.randomUUID()
								+ "\",\"addressId\":\"" + UUID.randomUUID()
								+ "\",\"paymentMethod\":\"CASH_ON_DELIVERY\",\"items\":[{\"menuItemId\":\""
								+ UUID.randomUUID() + "\",\"quantity\":null}]}"))
				.andExpect(status().isBadRequest());
	}

	private Order saveOrder(UUID customerId, UUID ownerId, UUID deliveryBoyId) {
		Order order = new Order();
		order.setCustomerId(customerId);
		order.setCustomerName("Test Customer");
		order.setRestaurantId(UUID.randomUUID());
		order.setRestaurantName("Test Restaurant");
		order.setRestaurantOwnerId(ownerId);
		order.setDeliveryAddressId(UUID.randomUUID());
		order.setDeliveryAddressText("Test Address");
		order.setDeliveryBoyId(deliveryBoyId);
		order.setStatus(OrderStatus.PLACED);
		order.setPaymentStatus(PaymentStatus.PENDING);
		order.setPaymentMethod(PaymentMethod.CASH_ON_DELIVERY);
		order.setSubtotal(10.0);
		order.setDeliveryFee(30.0);
		order.setTotal(40.0);
		return orderRepository.saveAndFlush(order);
	}

	private String bearer(UUID userId, String role) {
		SecretKey key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtSecret));
		return "Bearer " + Jwts.builder()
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
	}
}
