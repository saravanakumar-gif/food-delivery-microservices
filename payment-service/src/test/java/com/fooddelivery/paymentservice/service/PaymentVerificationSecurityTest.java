package com.fooddelivery.paymentservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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

import com.fooddelivery.paymentservice.FeignClient.OrderServiceClient;
import com.fooddelivery.paymentservice.config.FeignResilienceExecutor;
import com.fooddelivery.paymentservice.model.Payment;
import com.fooddelivery.paymentservice.model.Payment.PaymentStatus;
import com.fooddelivery.paymentservice.repository.PaymentRepository;

@ExtendWith(MockitoExtension.class)
class PaymentVerificationSecurityTest {
	@Mock private PaymentRepository paymentRepository;
	@Mock private OrderServiceClient orderServiceClient;
	@Mock private FeignResilienceExecutor feignResilienceExecutor;
	@InjectMocks private PaymentService paymentService;

	@AfterEach
	void clearSecurityContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void verificationKeepsPaymentPendingWithoutProviderProof() {
		UUID customerId = UUID.randomUUID();
		Payment payment = payment(customerId);
		when(paymentRepository.findById(payment.getId())).thenReturn(Optional.of(payment));
		authenticateAs(customerId);

		assertEquals(PaymentStatus.PENDING, paymentService.verifyPayment(payment.getId()).getStatus());
		assertEquals(PaymentStatus.PENDING, payment.getStatus());
		verify(paymentRepository, never()).save(payment);
		verify(orderServiceClient, never()).updatePaymentStatus(payment.getOrderId(), "PAID");
	}

	@Test
	void anotherCustomerCannotVerifyPayment() {
		UUID ownerId = UUID.randomUUID();
		Payment payment = payment(ownerId);
		when(paymentRepository.findById(payment.getId())).thenReturn(Optional.of(payment));
		authenticateAs(UUID.randomUUID());

		assertThrows(AccessDeniedException.class, () -> paymentService.verifyPayment(payment.getId()));
		verify(paymentRepository, never()).save(payment);
	}

	private Payment payment(UUID customerId) {
		Payment payment = new Payment();
		payment.setId(UUID.randomUUID());
		payment.setOrderId(UUID.randomUUID());
		payment.setCustomerId(customerId);
		payment.setAmount(42.0);
		payment.setMethod(Payment.PaymentMethod.ONLINE);
		payment.setStatus(PaymentStatus.PENDING);
		return payment;
	}

	private void authenticateAs(UUID userId) {
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				userId.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
	}
}
