package com.fooddelivery.orderservice.event;

import java.util.concurrent.ExecutionException;

import org.apache.kafka.common.KafkaException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
public class OrderEventPublisher {
	private final KafkaTemplate<String, Object> kafkaTemplate;
	private final String orderEventsTopic;

	public OrderEventPublisher(
			KafkaTemplate<String, Object> kafkaTemplate,
			@Value("${app.kafka.topics.order-events}") String orderEventsTopic) {
		this.kafkaTemplate = kafkaTemplate;
		this.orderEventsTopic = orderEventsTopic;
	}

	public void publish(OrderPlacedEvent event) {
		try {
			kafkaTemplate.send(orderEventsTopic, event).get();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new OrderEventPublishException(exception);
		} catch (ExecutionException | KafkaException exception) {
			throw new OrderEventPublishException(exception);
		}
	}
}
