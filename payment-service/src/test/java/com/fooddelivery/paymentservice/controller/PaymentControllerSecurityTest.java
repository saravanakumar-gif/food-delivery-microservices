package com.fooddelivery.paymentservice.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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

import com.fooddelivery.paymentservice.model.Payment;
import com.fooddelivery.paymentservice.model.Payment.PaymentMethod;
import com.fooddelivery.paymentservice.model.Payment.PaymentStatus;
import com.fooddelivery.paymentservice.repository.PaymentRepository;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentControllerSecurityTest {
	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private PaymentRepository paymentRepository;
	@Value("${jwt.secret}")
	private String jwtSecret;

	@BeforeEach
	void setUp() {
		paymentRepository.deleteAll();
	}

	@AfterEach
	void cleanUp() {
		paymentRepository.deleteAll();
	}

	@Test
	void paymentEndpointsRequireAValidJwt() throws Exception {
		mockMvc.perform(get("/api/payments/history"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/payments/history")
						.header("Authorization", "Bearer invalid"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(post("/api/payments/{id}/verify", UUID.randomUUID()))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void customerCanVerifyTheirOwnPendingPaymentButOtherUsersAreForbidden() throws Exception {
		UUID customerId = UUID.randomUUID();
		Payment payment = savePayment(customerId);

		mockMvc.perform(post("/api/payments/{id}/verify", payment.getId())
						.header("Authorization", bearer(customerId, "ROLE_CUSTOMER")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data.status").value("PENDING"));
		mockMvc.perform(post("/api/payments/{id}/verify", payment.getId())
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_RESTAURANT_OWNER")))
				.andExpect(status().isForbidden());
	}

	@Test
	void paymentHistoryIsScopedToTheAuthenticatedUser() throws Exception {
		UUID customerId = UUID.randomUUID();
		Payment ownPayment = savePayment(customerId);
		savePayment(UUID.randomUUID());

		mockMvc.perform(get("/api/payments/history")
						.header("Authorization", bearer(customerId, "ROLE_CUSTOMER")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.length()").value(1))
				.andExpect(jsonPath("$.data[0].id").value(ownPayment.getId().toString()));
	}

	@Test
	void initiationRejectsAnInvalidRequestBeforeCallingTheOrderService() throws Exception {
		mockMvc.perform(post("/api/payments/initiate")
						.header("Authorization", bearer(UUID.randomUUID(), "ROLE_CUSTOMER"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{}"))
				.andExpect(status().isBadRequest());
	}

	private Payment savePayment(UUID customerId) {
		Payment payment = new Payment();
		payment.setOrderId(UUID.randomUUID());
		payment.setCustomerId(customerId);
		payment.setAmount(42.0);
		payment.setMethod(PaymentMethod.ONLINE);
		payment.setStatus(PaymentStatus.PENDING);
		payment.setTransactionRef("TEST-" + UUID.randomUUID());
		return paymentRepository.saveAndFlush(payment);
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
