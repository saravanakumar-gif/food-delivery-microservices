package com.fooddelivery.paymentservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.fooddelivery.paymentservice.FeignClient.OrderServiceClient;
import com.fooddelivery.paymentservice.config.FeignResilienceExecutor;
import com.fooddelivery.paymentservice.dto.request.PaymentInitiateRequest;
import com.fooddelivery.paymentservice.dto.response.FeignApiResponse;
import com.fooddelivery.paymentservice.dto.response.OrderResponse;
import com.fooddelivery.paymentservice.model.Payment;
import com.fooddelivery.paymentservice.model.Payment.PaymentStatus;
import com.fooddelivery.paymentservice.repository.PaymentRepository;

@ExtendWith(MockitoExtension.class)
class PaymentServiceBusinessTest {
	@Mock private PaymentRepository paymentRepository;
	@Mock private OrderServiceClient orderServiceClient;
	@Mock private FeignResilienceExecutor feignResilienceExecutor;
	@InjectMocks private PaymentService paymentService;

	private UUID customerId;
	private UUID orderId;

	@BeforeEach
	void setUp() {
		customerId = UUID.randomUUID();
		orderId = UUID.randomUUID();
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				customerId.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
	}

	@AfterEach
	void clearSecurityContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void initiationUsesTheOwnedOrderAmountAndCreatesPendingOnlinePayment() {
		stubOrder(order(customerId, "PENDING", 42.75));
		when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.empty());

		var response = paymentService.initiatePayment(request());

		assertEquals(orderId, response.getOrderId());
		assertEquals(42.75, response.getAmount());
		assertEquals(Payment.PaymentMethod.ONLINE, response.getMethod());
		assertEquals(PaymentStatus.PENDING, response.getStatus());
		assertTrue(response.getTransactionRef().startsWith("SIM-"));
		verify(feignResilienceExecutor).execute(eq("order-service"), any());

		ArgumentCaptor<Payment> captor = ArgumentCaptor.forClass(Payment.class);
		verify(paymentRepository).save(captor.capture());
		Payment saved = captor.getValue();
		assertEquals(customerId, saved.getCustomerId());
		assertEquals(orderId, saved.getOrderId());
		assertEquals(PaymentStatus.PENDING, saved.getStatus());
	}

	@Test
	void repeatedInitiationReturnsTheExistingPendingPayment() {
		stubOrder(order(customerId, "PENDING", 42.75));
		Payment existing = new Payment();
		existing.setId(UUID.randomUUID());
		existing.setOrderId(orderId);
		existing.setCustomerId(customerId);
		existing.setAmount(42.75);
		existing.setMethod(Payment.PaymentMethod.ONLINE);
		existing.setStatus(PaymentStatus.PENDING);
		existing.setTransactionRef("SIM-existing");
		when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(existing));

		var response = paymentService.initiatePayment(request());

		assertEquals(existing.getId(), response.getId());
		assertEquals(existing.getTransactionRef(), response.getTransactionRef());
		assertEquals(PaymentStatus.PENDING, response.getStatus());
		verify(paymentRepository, never()).save(any(Payment.class));
	}

	@Test
	void pendingPaymentWithMismatchedCustomerIsNotReturned() {
		stubOrder(order(customerId, "PENDING", 42.75));
		Payment existing = new Payment();
		existing.setId(UUID.randomUUID());
		existing.setOrderId(orderId);
		existing.setCustomerId(UUID.randomUUID());
		existing.setAmount(42.75);
		existing.setStatus(PaymentStatus.PENDING);
		when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(existing));

		assertThrows(AccessDeniedException.class, () -> paymentService.initiatePayment(request()));

		verify(paymentRepository, never()).save(any(Payment.class));
	}

	@Test
	void initiationRejectsOrdersOwnedByAnotherCustomerBeforePersistence() {
		stubOrder(order(UUID.randomUUID(), "PENDING", 42.75));

		assertThrows(AccessDeniedException.class,
				() -> paymentService.initiatePayment(request()));

		verify(paymentRepository, never()).save(any(Payment.class));
		verify(paymentRepository, never()).findByOrderId(orderId);
	}

	@Test
	void initiationRejectsAlreadyPaidOrdersBeforePersistence() {
		stubOrder(order(customerId, "PAID", 42.75));

		RuntimeException exception = assertThrows(RuntimeException.class,
				() -> paymentService.initiatePayment(request()));

		assertEquals("Order already paid!", exception.getMessage());
		verify(paymentRepository, never()).save(any(Payment.class));
	}

	@Test
	void initiationRejectsMissingOrdersBeforePersistence() {
		stubResilienceExecutor();
		FeignApiResponse<OrderResponse> envelope = new FeignApiResponse<>();
		when(orderServiceClient.getOrderById(orderId)).thenReturn(envelope);

		RuntimeException exception = assertThrows(RuntimeException.class,
				() -> paymentService.initiatePayment(request()));

		assertEquals("Order not found!", exception.getMessage());
		verify(paymentRepository, never()).save(any(Payment.class));
	}

	@Test
	void paymentHistoryIsQueriedOnlyForTheAuthenticatedCustomer() {
		paymentService.getPaymentHistory();

		verify(paymentRepository).findByCustomerId(customerId);
	}

	private void stubOrder(OrderResponse order) {
		stubResilienceExecutor();
		FeignApiResponse<OrderResponse> envelope = new FeignApiResponse<>();
		envelope.setSuccess(true);
		envelope.setData(order);
		when(orderServiceClient.getOrderById(orderId)).thenReturn(envelope);
	}

	private void stubResilienceExecutor() {
		doAnswer(invocation -> ((Supplier<?>) invocation.getArgument(1)).get())
				.when(feignResilienceExecutor).execute(anyString(), any());
	}

	private PaymentInitiateRequest request() {
		PaymentInitiateRequest request = new PaymentInitiateRequest();
		request.setOrderId(orderId);
		return request;
	}

	private OrderResponse order(UUID ownerId, String status, double amount) {
		OrderResponse order = new OrderResponse();
		order.setId(orderId);
		order.setCustomerId(ownerId);
		order.setTotal(amount);
		order.setPaymentStatus(status);
		return order;
	}
}
