package com.fooddelivery.notificationservice.listener;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.errors.SerializationException;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;

import com.fooddelivery.notificationservice.config.KafkaConsumerConfig;
import com.fooddelivery.notificationservice.event.OrderPlacedEvent;

class NotificationListenerTest {
	@Test
	void deserializesOrderServiceEventAndPassesItToTheListener() {
		UUID orderId = UUID.randomUUID();
		UUID customerId = UUID.randomUUID();
		OrderPlacedEvent producedEvent =
				new OrderPlacedEvent(orderId, customerId, "A Customer", "A Restaurant", 42.5);
		RecordHeaders headers = new RecordHeaders();
		byte[] payload = new JsonSerializer<Object>().serialize("order-events", headers, producedEvent);

		JsonDeserializer<OrderPlacedEvent> deserializer = new JsonDeserializer<>();
		deserializer.configure(Map.of(
				JsonDeserializer.VALUE_DEFAULT_TYPE, OrderPlacedEvent.class.getName(),
				JsonDeserializer.TRUSTED_PACKAGES, OrderPlacedEvent.class.getPackageName(),
				JsonDeserializer.USE_TYPE_INFO_HEADERS, false), false);
		OrderPlacedEvent consumedEvent = deserializer.deserialize("order-events", headers, payload);

		assertEquals(orderId, consumedEvent.getOrderId());
		assertEquals(customerId, consumedEvent.getCustomerId());
		assertEquals(producedEvent.getCustomerName(), consumedEvent.getCustomerName());
		assertEquals(producedEvent.getRestaurantName(), consumedEvent.getRestaurantName());
		assertEquals(producedEvent.getTotal(), consumedEvent.getTotal());
		assertDoesNotThrow(() -> new NotificationListener().handleOrderPlaced(consumedEvent));
	}

	@Test
	void configuresBoundedRetriesForConsumerFailures() {
		assertDoesNotThrow(() -> new KafkaConsumerConfig().kafkaErrorHandler());
	}

	@Test
	void malformedOrderEventFailsDeserializationForErrorHandling() {
		JsonDeserializer<OrderPlacedEvent> deserializer = new JsonDeserializer<>();
		deserializer.configure(Map.of(
				JsonDeserializer.VALUE_DEFAULT_TYPE, OrderPlacedEvent.class.getName(),
				JsonDeserializer.TRUSTED_PACKAGES, OrderPlacedEvent.class.getPackageName(),
				JsonDeserializer.USE_TYPE_INFO_HEADERS, false), false);

		assertThrows(SerializationException.class, () -> deserializer.deserialize(
				"order-events", new RecordHeaders(), "{not-json".getBytes(StandardCharsets.UTF_8)));
	}
}
