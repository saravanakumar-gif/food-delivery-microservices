package com.fooddelivery.orderservice.event;

public class OrderEventPublishException extends RuntimeException {
	public OrderEventPublishException(Throwable cause) {
		super("Order event could not be published", cause);
	}
}
