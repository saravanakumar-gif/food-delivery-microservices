package com.fooddelivery.api_gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import reactor.core.publisher.Mono;

@SpringBootTest
class ApiGatewayApplicationTests {
	@Autowired
	private RouteLocator routeLocator;

	@Test
	void routesPreserveApiPathsAndUseTheExpectedEurekaServices() {
		Map<String, String> expectedServices = Map.of(
				"user-service", "USER-SERVICE",
				"restaurant-service", "RESTAURANT-SERVICE",
				"order-service", "ORDER-SERVICE",
				"payment-service", "PAYMENT-SERVICE");
		Map<String, Route> routes = routeLocator.getRoutes()
				.collectMap(Route::getId)
				.block();

		assertNotNull(routes);
		assertEquals(expectedServices.keySet(), routes.keySet());
		expectedServices.forEach((routeId, serviceId) ->
				assertEquals(URI.create("lb://" + serviceId), routes.get(routeId).getUri()));

		assertMatches(routes.get("user-service"), "/api/auth/login");
		assertMatches(routes.get("user-service"), "/api/users/profile");
		assertMatches(routes.get("restaurant-service"), "/api/restaurants");
		assertMatches(routes.get("order-service"), "/api/orders");
		assertMatches(routes.get("payment-service"), "/api/payments");
		assertFalse(matches(routes.get("order-service"), "/api/payments"));
	}

	private void assertMatches(Route route, String path) {
		assertTrue(matches(route, path), () -> route.getId() + " should match " + path);
	}

	private boolean matches(Route route, String path) {
		return Boolean.TRUE.equals(Mono.from(route.getPredicate().apply(
				MockServerWebExchange.from(MockServerHttpRequest.get(path).build()))).block());
	}
}
