package com.fooddelivery.orderservice.event;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

@ExtendWith(MockitoExtension.class)
class OrderEventPublisherTest {
	private static final String TOPIC = "order-events";

	@Mock
	private KafkaTemplate<String, Object> kafkaTemplate;

	@Test
	void waitsForSuccessfulBrokerAcknowledgement() {
		CompletableFuture<SendResult<String, Object>> brokerAcknowledgement = CompletableFuture.completedFuture(null);
		when(kafkaTemplate.send(eq(TOPIC), any(OrderPlacedEvent.class)))
				.thenReturn(brokerAcknowledgement);
		OrderEventPublisher publisher = new OrderEventPublisher(kafkaTemplate, TOPIC);
		OrderPlacedEvent event = new OrderPlacedEvent();

		publisher.publish(event);

		verify(kafkaTemplate).send(TOPIC, event);
	}

	@Test
	void surfacesPublishFailureToTheCallingTransaction() {
		CompletableFuture<SendResult<String, Object>> brokerFailure =
				CompletableFuture.failedFuture(new IllegalStateException("broker unavailable"));
		when(kafkaTemplate.send(eq(TOPIC), any(OrderPlacedEvent.class)))
				.thenReturn(brokerFailure);
		OrderEventPublisher publisher = new OrderEventPublisher(kafkaTemplate, TOPIC);

		assertThrows(OrderEventPublishException.class, () -> publisher.publish(new OrderPlacedEvent()));
	}
}
