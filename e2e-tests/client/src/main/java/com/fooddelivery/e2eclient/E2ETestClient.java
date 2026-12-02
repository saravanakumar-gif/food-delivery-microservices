package com.fooddelivery.e2eclient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class E2ETestClient {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private E2ETestClient() {
    }

    public static void main(String[] args) {
        int exitCode;
        try {
            if (args.length == 1 && args[0].equals("--check-registry")) {
                waitForRegistry();
                exitCode = 0;
            } else if (args.length == 1 && args[0].equals("--check-order")) {
                waitForOrder();
                exitCode = 0;
            } else if (args.length == 0) {
                exitCode = submitOnce();
            } else {
                throw new IllegalArgumentException("Unexpected test-client arguments");
            }
        } catch (Exception error) {
            emit(Map.of("result", "FAIL", "reason", safeMessage(error)));
            exitCode = 1;
        }
        System.exit(exitCode);
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isEmpty()) {
            throw new IllegalStateException("Required test setting is missing: " + name);
        }
        return value;
    }

    private static String accessToken() throws Exception {
        byte[] secret = Base64.getDecoder().decode(required("E2E_JWT_SECRET"));
        String customerId = required("E2E_CUSTOMER_ID");
        long now = System.currentTimeMillis() / 1000;

        Map<String, Object> header = Map.of("alg", "HS256", "typ", "JWT");
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "food-delivery");
        claims.put("sub", customerId);
        claims.put("userId", customerId);
        claims.put("role", "ROLE_CUSTOMER");
        claims.put("token_type", "access");
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("iat", now);
        claims.put("exp", now + 300);

        String signingInput = base64Url(JSON.writeValueAsBytes(header)) + "."
                + base64Url(JSON.writeValueAsBytes(claims));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret, "HmacSHA256"));
        return signingInput + "." + base64Url(mac.doFinal(signingInput.getBytes(StandardCharsets.US_ASCII)));
    }

    private static String base64Url(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static HttpResponse<String> send(String url, String token, String method,
                                              JsonNode body, int timeoutSeconds)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .header("Accept", "application/json");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static JsonNode json(HttpResponse<String> response) throws IOException {
        return JSON.readTree(response.body());
    }

    private static JsonNode getJson(String url, String context, int timeoutSeconds) {
        try {
            HttpResponse<String> response = send(url, null, "GET", null, timeoutSeconds);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException(context + ": HTTP " + response.statusCode());
            }
            JsonNode payload = json(response);
            if (payload == null || !payload.isObject()) {
                throw new IllegalStateException(context + ": expected a JSON object");
            }
            return payload;
        } catch (HttpTimeoutException error) {
            throw new IllegalStateException(context + ": request timed out", error);
        } catch (IOException error) {
            throw new IllegalStateException(context + ": " + error.getMessage(), error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(context + ": request interrupted", error);
        }
    }

    private static List<JsonNode> applicationInstances(JsonNode registry, String service) {
        JsonNode applications = registry.path("applications");
        if (!applications.isObject()) {
            throw new IllegalStateException("Eureka response has no applications object");
        }
        JsonNode registeredApplications = applications.path("application");
        List<JsonNode> matches = new ArrayList<>();
        if (registeredApplications.isArray()) {
            registeredApplications.forEach(app -> addMatchingApplication(matches, app, service));
        } else if (registeredApplications.isObject()) {
            addMatchingApplication(matches, registeredApplications, service);
        } else if (!registeredApplications.isMissingNode() && !registeredApplications.isNull()) {
            throw new IllegalStateException("Eureka response has an invalid applications list");
        }
        if (matches.isEmpty()) {
            throw new IllegalStateException("Eureka has no registration for " + service);
        }

        List<JsonNode> instances = new ArrayList<>();
        for (JsonNode application : matches) {
            JsonNode registered = application.path("instance");
            if (registered.isArray()) {
                registered.forEach(instance -> addObject(instances, instance));
            } else if (registered.isObject()) {
                instances.add(registered);
            }
        }
        if (instances.isEmpty()) {
            throw new IllegalStateException("Eureka registration for " + service + " has no instances");
        }
        return instances;
    }

    private static void addMatchingApplication(List<JsonNode> matches, JsonNode application, String service) {
        if (application.isObject()
                && application.path("name").asText("").toUpperCase(Locale.ROOT).equals(service)) {
            matches.add(application);
        }
    }

    private static void addObject(List<JsonNode> values, JsonNode value) {
        if (value.isObject()) {
            values.add(value);
        }
    }

    private static String instanceHost(JsonNode instance, String service) {
        String host = instance.path("ipAddr").asText("");
        if (host.isEmpty()) {
            host = instance.path("hostName").asText("");
        }
        host = host.trim();
        if (host.isEmpty()) {
            throw new IllegalStateException(service + " UP instance has no registered host");
        }
        if (host.equalsIgnoreCase("localhost") || host.chars().anyMatch(c -> "/?#@".indexOf(c) >= 0)) {
            throw new IllegalStateException(service + " UP instance has invalid registered host");
        }
        return host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
    }

    private static int instancePort(JsonNode instance, String service) {
        JsonNode port = instance.path("port");
        JsonNode value = port.isObject() ? port.path("$") : port;
        if (!value.canConvertToInt()) {
            throw new IllegalStateException("Eureka " + service + " UP instance has an invalid port");
        }
        return value.asInt();
    }

    private static Map.Entry<String, Integer> validateService(String service, int expectedPort,
                                                               JsonNode registry) {
        List<JsonNode> instances = applicationInstances(registry, service);
        List<JsonNode> upInstances = instances.stream()
                .filter(instance -> instance.path("status").asText("").equals("UP"))
                .toList();
        if (upInstances.isEmpty()) {
            String statuses = instances.stream()
                    .map(instance -> instance.path("status").asText("missing"))
                    .reduce((left, right) -> left + ", " + right)
                    .orElse("");
            throw new IllegalStateException("Eureka " + service + " instances are not UP (statuses: "
                    + statuses + ")");
        }
        for (JsonNode instance : upInstances) {
            int port = instancePort(instance, service);
            if (port != expectedPort) {
                throw new IllegalStateException("Eureka " + service + " instance port is " + port
                        + "; expected " + expectedPort);
            }
        }

        JsonNode instance = upInstances.getFirst();
        String host = instanceHost(instance, service);
        int port = instancePort(instance, service);
        if (service.equals("USER-SERVICE")) {
            validateUserFixtures(host, port);
        } else {
            validateRestaurantFixtures(host, port);
        }
        return Map.entry(host, port);
    }

    private static void validateApiResponse(String service, String endpoint, JsonNode payload,
                                            Map<String, ?> expectedData) {
        if (!payload.isObject() || !payload.path("success").isBoolean()
                || !payload.path("success").booleanValue() || !payload.path("message").isTextual()) {
            throw new IllegalStateException(service + " fixture endpoint " + endpoint
                    + ": expected successful ApiResponse");
        }
        JsonNode data = payload.path("data");
        if (!data.isObject()) {
            throw new IllegalStateException(service + " fixture endpoint " + endpoint
                    + ": ApiResponse.data is not an object");
        }
        for (Map.Entry<String, ?> expected : expectedData.entrySet()) {
            if (!matches(data.path(expected.getKey()), expected.getValue())) {
                throw new IllegalStateException(service + " fixture endpoint " + endpoint
                        + ": data." + expected.getKey() + " does not match the expected DTO");
            }
        }
    }

    private static boolean matches(JsonNode actual, Object expected) {
        if (expected instanceof String value) {
            return actual.isTextual() && actual.textValue().equals(value);
        }
        if (expected instanceof Boolean value) {
            return actual.isBoolean() && actual.booleanValue() == value;
        }
        return false;
    }

    private static void validateUserFixtures(String host, int port) {
        String base = "http://" + host + ":" + port;
        String customerId = required("E2E_CUSTOMER_ID");
        String addressId = required("E2E_ADDRESS_ID");
        String userEndpoint = "/api/users/" + pathSegment(customerId);
        JsonNode user = getJson(base + userEndpoint, "USER-SERVICE fixture endpoint " + userEndpoint, 3);
        validateApiResponse("USER-SERVICE", userEndpoint, user, Map.of(
                "id", customerId,
                "name", "E2E Synthetic Customer",
                "email", "e2e-customer@example.invalid"));

        String addressEndpoint = "/api/users/addresses/" + pathSegment(addressId);
        JsonNode address = getJson(base + addressEndpoint,
                "USER-SERVICE fixture endpoint " + addressEndpoint, 3);
        Map<String, String> expectedAddress = Map.of(
                "id", addressId,
                "userId", customerId,
                "street", "42 E2E Test Lane",
                "city", "E2E Test City",
                "pincode", "000000");
        for (Map.Entry<String, String> expected : expectedAddress.entrySet()) {
            if (!address.has(expected.getKey()) || !address.path(expected.getKey()).isTextual()
                    || !address.path(expected.getKey()).textValue().equals(expected.getValue())) {
                throw new IllegalStateException("USER-SERVICE fixture endpoint " + addressEndpoint
                        + ": " + expected.getKey() + " does not match AddressResponse");
            }
        }
    }

    private static void validateRestaurantFixtures(String host, int port) {
        String base = "http://" + host + ":" + port;
        String restaurantId = required("E2E_RESTAURANT_ID");
        String menuItemId = required("E2E_MENU_ITEM_ID");
        String ownerId = required("E2E_RESTAURANT_OWNER_ID");
        String restaurantEndpoint = "/api/restaurants/" + pathSegment(restaurantId);
        JsonNode restaurant = getJson(base + restaurantEndpoint,
                "RESTAURANT-SERVICE fixture endpoint " + restaurantEndpoint, 3);
        validateApiResponse("RESTAURANT-SERVICE", restaurantEndpoint, restaurant, Map.of(
                "id", restaurantId,
                "name", "E2E Test Restaurant",
                "status", "OPEN",
                "ownerId", ownerId));

        String menuEndpoint = "/api/restaurants/menu-items/" + pathSegment(menuItemId);
        JsonNode menuItem = getJson(base + menuEndpoint,
                "RESTAURANT-SERVICE fixture endpoint " + menuEndpoint, 3);
        Map<String, Object> expectedMenu = new LinkedHashMap<>();
        expectedMenu.put("id", menuItemId);
        expectedMenu.put("restaurantId", restaurantId);
        expectedMenu.put("name", "E2E Synthetic Meal");
        expectedMenu.put("available", true);
        validateApiResponse("RESTAURANT-SERVICE", menuEndpoint, menuItem, expectedMenu);
        JsonNode price = menuItem.path("data").path("price");
        if (!price.isNumber()) {
            throw new IllegalStateException("RESTAURANT-SERVICE fixture endpoint " + menuEndpoint
                    + ": data.price is not numeric");
        }
    }

    private static String pathSegment(String value) {
        return value.replace("%", "%25").replace("/", "%2F")
                .replace("?", "%3F").replace("#", "%23");
    }

    private static void waitForRegistry() throws InterruptedException {
        String base = required("E2E_EUREKA_URL");
        long deadline = System.nanoTime() + Duration.ofSeconds(120).toNanos();
        String lastFailure = "Eureka registry has not been queried";
        while (System.nanoTime() < deadline) {
            try {
                JsonNode registry = getJson(base + "/apps", "Eureka registry", 5);
                Map.Entry<String, Integer> user = validateService("USER-SERVICE", 8087, registry);
                Map.Entry<String, Integer> restaurant = validateService("RESTAURANT-SERVICE", 8082, registry);
                emit(Map.of(
                        "registry", "PASS",
                        "USER-SERVICE", user.getKey() + ":" + user.getValue(),
                        "RESTAURANT-SERVICE", restaurant.getKey() + ":" + restaurant.getValue(),
                        "fixtures", "PASS"));
                return;
            } catch (IllegalStateException error) {
                lastFailure = safeMessage(error);
                Thread.sleep(3000);
            }
        }
        throw new IllegalStateException("E2E fixture readiness timed out after 120 seconds; last failure: "
                + lastFailure);
    }

    private static void waitForOrder() throws InterruptedException {
        String base = required("E2E_ORDER_URL").replaceAll("/+$", "");
        String token;
        try {
            token = accessToken();
        } catch (Exception error) {
            throw new IllegalStateException("Could not create authenticated Order readiness token", error);
        }
        long deadline = System.nanoTime() + Duration.ofSeconds(180).toNanos();
        while (System.nanoTime() < deadline) {
            try {
                HttpResponse<String> response = send(base + "/api/orders", token, "GET", null, 5);
                JsonNode body = json(response);
                if (response.statusCode() == 200 && body.path("success").asBoolean(false)) {
                    emit(Map.of("order_service", "PASS", "read_only_probe", true));
                    return;
                }
            } catch (IOException error) {
                // Retry only the read-only readiness probe.
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for Order Service", error);
            }
            Thread.sleep(3000);
        }
        throw new IllegalStateException("Timed out waiting for authenticated Order Service read-only probe");
    }

    private static int submitOnce() throws Exception {
        String base = required("E2E_ORDER_URL").replaceAll("/+$", "");
        String token = accessToken();
        HttpResponse<String> preflight = send(base + "/api/orders", token, "GET", null, 10);
        if (preflight.statusCode() != 200) {
            throw new IllegalStateException("Read-only authenticated preflight returned HTTP "
                    + preflight.statusCode());
        }
        JsonNode preflightBody = json(preflight);
        if (!preflightBody.path("success").asBoolean(false)) {
            throw new IllegalStateException("Read-only authenticated preflight was unsuccessful");
        }

        Map<String, Object> item = Map.of("menuItemId", required("E2E_MENU_ITEM_ID"), "quantity", 1);
        Map<String, Object> payload = Map.of(
                "restaurantId", required("E2E_RESTAURANT_ID"),
                "addressId", required("E2E_ADDRESS_ID"),
                "paymentMethod", "CASH_ON_DELIVERY",
                "items", List.of(item));
        HttpResponse<String> response;
        try {
            response = send(base + "/api/orders", token, "POST", JSON.valueToTree(payload), 20);
        } catch (HttpTimeoutException error) {
            emit(Map.of("preflight", "PASS", "post", "TIMEOUT", "retried", false));
            return 3;
        } catch (IOException error) {
            if (error.getCause() instanceof HttpTimeoutException) {
                emit(Map.of("preflight", "PASS", "post", "TIMEOUT", "retried", false));
                return 3;
            }
            throw error;
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            emit(Map.of(
                    "preflight", "PASS",
                    "post", "HTTP_ERROR",
                    "http_status", response.statusCode(),
                    "retried", false));
            return 4;
        }

        JsonNode result = json(response);
        JsonNode data = result.path("data");
        if (!data.isObject()) {
            data = JSON.createObjectNode();
        }
        JsonNode orderId = data.path("id");
        String customerName = System.getenv("E2E_CUSTOMER_NAME");
        String restaurantName = System.getenv("E2E_RESTAURANT_NAME");
        boolean matches = response.statusCode() == 201
                && result.path("success").asBoolean(false)
                && textEquals(data.path("customerId"), required("E2E_CUSTOMER_ID"))
                && textEquals(data.path("customerName"), customerName)
                && textEquals(data.path("restaurantName"), restaurantName)
                && textEquals(data.path("paymentMethod"), "CASH_ON_DELIVERY")
                && orderId.isTextual();

        ObjectNode output = JSON.createObjectNode();
        output.put("preflight", "PASS");
        output.put("post", matches ? "PASS" : "RESPONSE_MISMATCH");
        output.put("http_status", response.statusCode());
        if (!orderId.isMissingNode() && !orderId.isNull()) {
            output.set("order_id", orderId);
        } else {
            output.putNull("order_id");
        }
        output.put("retried", false);
        emit(output);
        return matches ? 0 : 5;
    }

    private static boolean textEquals(JsonNode value, String expected) {
        return expected != null && value.isTextual() && value.textValue().equals(expected);
    }

    private static void emit(Object value) {
        try {
            System.out.println(JSON.writeValueAsString(value));
        } catch (IOException error) {
            throw new IllegalStateException("Could not serialize test-client output", error);
        }
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) {
            return error.getClass().getSimpleName();
        }
        return message.replaceAll("(?i)Bearer\\s+\\S+", "Bearer [redacted]");
    }
}
