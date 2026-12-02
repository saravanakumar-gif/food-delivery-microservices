package com.fooddelivery.paymentservice.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import com.fooddelivery.paymentservice.model.Payment;
import com.fooddelivery.paymentservice.model.Payment.PaymentMethod;
import com.fooddelivery.paymentservice.model.Payment.PaymentStatus;

@DataJpaTest
@ActiveProfiles("test")
class PaymentRepositoryIntegrationTest {
	@Autowired private PaymentRepository paymentRepository;

	@Test
	void persistsPaymentAndFindersScopeByOrderAndCustomer() {
		UUID customerId = UUID.randomUUID();
		Payment payment = new Payment();
		payment.setOrderId(UUID.randomUUID());
		payment.setCustomerId(customerId);
		payment.setAmount(42.5);
		payment.setMethod(PaymentMethod.ONLINE);
		payment.setStatus(PaymentStatus.PENDING);
		payment.setTransactionRef("SIM-test");
		Payment persisted = paymentRepository.saveAndFlush(payment);

		assertEquals(persisted.getId(), paymentRepository.findByOrderId(persisted.getOrderId())
				.orElseThrow().getId());
		assertEquals(1, paymentRepository.findByCustomerId(customerId).size());
		assertTrue(paymentRepository.findByCustomerId(UUID.randomUUID()).isEmpty());
	}
}
