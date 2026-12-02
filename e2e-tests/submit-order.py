import base64
import hashlib
import hmac
import json
import os
import sys
import time
import urllib.error
import urllib.request
import uuid
from urllib.parse import quote


def required(name):
    value = os.environ.get(name)
    if not value:
        raise RuntimeError(f"Required test setting is missing: {name}")
    return value


def b64url(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def create_access_token():
    secret = base64.b64decode(required("E2E_JWT_SECRET"), validate=True)
    now = int(time.time())
    customer_id = required("E2E_CUSTOMER_ID")
    header = {"alg": "HS256", "typ": "JWT"}
    claims = {
        "iss": "food-delivery",
        "sub": customer_id,
        "userId": customer_id,
        "role": "ROLE_CUSTOMER",
        "token_type": "access",
        "jti": str(uuid.uuid4()),
        "iat": now,
        "exp": now + 300,
    }
    signing_input = f"{b64url(json.dumps(header, separators=(',', ':')).encode())}.{b64url(json.dumps(claims, separators=(',', ':')).encode())}"
    signature = hmac.new(secret, signing_input.encode("ascii"), hashlib.sha256).digest()
    return f"{signing_input}.{b64url(signature)}"


def request_json(url, token, method="GET", body=None, timeout=15):
    data = None if body is None else json.dumps(body).encode("utf-8")
    headers = {"Authorization": f"Bearer {token}", "Accept": "application/json"}
    if data is not None:
        headers["Content-Type"] = "application/json"
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    return urllib.request.urlopen(request, timeout=timeout)


def registry_json(url, context, timeout=5):
    request = urllib.request.Request(url, headers={"Accept": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            payload = json.load(response)
            if not isinstance(payload, dict):
                raise RuntimeError(f"{context}: expected a JSON object")
            return payload
    except urllib.error.HTTPError as error:
        raise RuntimeError(f"{context}: HTTP {error.code}") from error
    except urllib.error.URLError as error:
        raise RuntimeError(f"{context}: {error.reason}") from error
    except (TimeoutError, json.JSONDecodeError) as error:
        raise RuntimeError(f"{context}: {error}") from error


def fixture_json(url, service, timeout=3):
    request = urllib.request.Request(url, headers={"Accept": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        raise RuntimeError(f"{service} fixture endpoint {url}: HTTP {error.code}") from error
    except urllib.error.URLError as error:
        raise RuntimeError(f"{service} fixture endpoint {url}: {error.reason}") from error
    except (TimeoutError, json.JSONDecodeError) as error:
        raise RuntimeError(f"{service} fixture endpoint {url}: {error}") from error


def response_host(instance, service):
    host = instance.get("ipAddr") or instance.get("hostName")
    if not isinstance(host, str) or not host.strip():
        raise RuntimeError(f"{service} UP instance has no registered host")
    host = host.strip()
    if host.lower() == "localhost" or any(char in host for char in "/?#@"):
        raise RuntimeError(f"{service} UP instance has invalid registered host {host!r}")
    return f"[{host}]" if ":" in host and not host.startswith("[") else host


def application_instances(registry, service):
    registry_applications = registry.get("applications")
    if not isinstance(registry_applications, dict):
        raise RuntimeError("Eureka response has no applications object")
    applications = registry_applications.get("application", [])
    if isinstance(applications, dict):
        applications = [applications]
    if not isinstance(applications, list):
        raise RuntimeError("Eureka response has an invalid applications list")

    matching = [
        application for application in applications
        if isinstance(application, dict)
        and str(application.get("name", "")).upper() == service
    ]
    if not matching:
        raise RuntimeError(f"Eureka has no registration for {service}")

    instances = []
    for application in matching:
        registered = application.get("instance", [])
        if isinstance(registered, dict):
            registered = [registered]
        if isinstance(registered, list):
            instances.extend(item for item in registered if isinstance(item, dict))
    if not instances:
        raise RuntimeError(f"Eureka registration for {service} has no instances")
    return instances


def validate_api_response(service, endpoint, payload, expected_data):
    if (
        not isinstance(payload, dict)
        or payload.get("success") is not True
        or not isinstance(payload.get("message"), str)
    ):
        raise RuntimeError(f"{service} fixture endpoint {endpoint}: expected successful ApiResponse")
    data = payload.get("data")
    if not isinstance(data, dict):
        raise RuntimeError(f"{service} fixture endpoint {endpoint}: ApiResponse.data is not an object")
    for key, expected in expected_data.items():
        if data.get(key) != expected:
            raise RuntimeError(
                f"{service} fixture endpoint {endpoint}: data.{key} does not match the expected DTO"
            )


def validate_user_fixtures(host, port):
    customer_id = required("E2E_CUSTOMER_ID")
    address_id = required("E2E_ADDRESS_ID")
    base = f"http://{host}:{port}"
    user_endpoint = f"/api/users/{quote(customer_id, safe='')}"
    user = fixture_json(base + user_endpoint, "USER-SERVICE")
    validate_api_response("USER-SERVICE", user_endpoint, user, {
        "id": customer_id,
        "name": "E2E Synthetic Customer",
        "email": "e2e-customer@example.invalid",
    })

    address_endpoint = f"/api/users/addresses/{quote(address_id, safe='')}"
    address = fixture_json(base + address_endpoint, "USER-SERVICE")
    expected_address = {
        "id": address_id,
        "userId": customer_id,
        "street": "42 E2E Test Lane",
        "city": "E2E Test City",
        "pincode": "000000",
    }
    if not isinstance(address, dict):
        raise RuntimeError(f"USER-SERVICE fixture endpoint {address_endpoint}: expected AddressResponse object")
    for key, expected in expected_address.items():
        if address.get(key) != expected:
            raise RuntimeError(
                f"USER-SERVICE fixture endpoint {address_endpoint}: {key} does not match AddressResponse"
            )


def validate_restaurant_fixtures(host, port):
    restaurant_id = required("E2E_RESTAURANT_ID")
    menu_item_id = required("E2E_MENU_ITEM_ID")
    owner_id = required("E2E_RESTAURANT_OWNER_ID")
    base = f"http://{host}:{port}"
    restaurant_endpoint = f"/api/restaurants/{quote(restaurant_id, safe='')}"
    restaurant = fixture_json(base + restaurant_endpoint, "RESTAURANT-SERVICE")
    validate_api_response("RESTAURANT-SERVICE", restaurant_endpoint, restaurant, {
        "id": restaurant_id,
        "name": "E2E Test Restaurant",
        "status": "OPEN",
        "ownerId": owner_id,
    })

    menu_endpoint = f"/api/restaurants/menu-items/{quote(menu_item_id, safe='')}"
    menu_item = fixture_json(base + menu_endpoint, "RESTAURANT-SERVICE")
    expected = {
        "id": menu_item_id,
        "restaurantId": restaurant_id,
        "name": "E2E Synthetic Meal",
        "available": True,
    }
    validate_api_response("RESTAURANT-SERVICE", menu_endpoint, menu_item, expected)
    data = menu_item["data"]
    for key, value in expected.items():
        if data.get(key) != value:
            raise RuntimeError(
                f"RESTAURANT-SERVICE fixture endpoint {menu_endpoint}: data.{key} does not match MenuItemResponse"
            )
    price = data.get("price")
    if isinstance(price, bool) or not isinstance(price, (int, float)):
        raise RuntimeError(
            f"RESTAURANT-SERVICE fixture endpoint {menu_endpoint}: data.price is not numeric"
        )


def validate_service(service, expected_port, registry):
    instances = application_instances(registry, service)
    up_instances = [instance for instance in instances if instance.get("status") == "UP"]
    if not up_instances:
        statuses = ", ".join(str(instance.get("status", "missing")) for instance in instances)
        raise RuntimeError(f"Eureka {service} instances are not UP (statuses: {statuses})")

    for instance in up_instances:
        port_data = instance.get("port")
        registered_port = port_data.get("$") if isinstance(port_data, dict) else port_data
        try:
            registered_port = int(registered_port)
        except (TypeError, ValueError) as error:
            raise RuntimeError(f"Eureka {service} UP instance has an invalid port") from error
        if registered_port != expected_port:
            raise RuntimeError(
                f"Eureka {service} UP instance port is {registered_port}; expected {expected_port}"
            )

    instance = up_instances[0]
    host = response_host(instance, service)
    port_data = instance.get("port")
    port = int(port_data.get("$") if isinstance(port_data, dict) else port_data)
    if service == "USER-SERVICE":
        validate_user_fixtures(host, port)
    else:
        validate_restaurant_fixtures(host, port)
    return host, port


def wait_for_registry():
    base = required("E2E_EUREKA_URL")
    deadline = time.monotonic() + 120
    last_failure = "Eureka registry has not been queried"
    while time.monotonic() < deadline:
        try:
            registry = registry_json(f"{base}/apps", "Eureka registry")
            user_host, user_port = validate_service("USER-SERVICE", 8087, registry)
            restaurant_host, restaurant_port = validate_service("RESTAURANT-SERVICE", 8082, registry)
            print(json.dumps({
                "registry": "PASS",
                "USER-SERVICE": f"{user_host}:{user_port}",
                "RESTAURANT-SERVICE": f"{restaurant_host}:{restaurant_port}",
                "fixtures": "PASS",
            }))
            return
        except RuntimeError as error:
            last_failure = str(error)
            time.sleep(3)
    raise RuntimeError(f"E2E fixture readiness timed out after 120 seconds; last failure: {last_failure}")


def wait_for_order():
    base = required("E2E_ORDER_URL").rstrip("/")
    token = create_access_token()
    deadline = time.monotonic() + 180
    while time.monotonic() < deadline:
        try:
            with request_json(f"{base}/api/orders", token, timeout=5) as response:
                body = json.load(response)
                if response.status == 200 and body.get("success"):
                    print(json.dumps({"order_service": "PASS", "read_only_probe": True}))
                    return
        except (urllib.error.URLError, TimeoutError, ValueError):
            time.sleep(3)
    raise RuntimeError("Timed out waiting for authenticated Order Service read-only probe")


def submit_once():
    base_url = required("E2E_ORDER_URL").rstrip("/")
    token = create_access_token()

    with request_json(f"{base_url}/api/orders", token, timeout=10) as response:
        if response.status != 200:
            raise RuntimeError(f"Read-only authenticated preflight returned HTTP {response.status}")
        preflight = json.load(response)
        if not preflight.get("success"):
            raise RuntimeError("Read-only authenticated preflight was unsuccessful")

    payload = {
        "restaurantId": required("E2E_RESTAURANT_ID"),
        "addressId": required("E2E_ADDRESS_ID"),
        "paymentMethod": "CASH_ON_DELIVERY",
        "items": [{"menuItemId": required("E2E_MENU_ITEM_ID"), "quantity": 1}],
    }
    try:
        with request_json(f"{base_url}/api/orders", token, "POST", payload, timeout=20) as response:
            status = response.status
            result = json.load(response)
    except urllib.error.HTTPError as error:
        print(json.dumps({
            "preflight": "PASS",
            "post": "HTTP_ERROR",
            "http_status": error.code,
            "retried": False,
        }))
        return 4
    except urllib.error.URLError as error:
        if isinstance(error.reason, TimeoutError):
            print(json.dumps({"preflight": "PASS", "post": "TIMEOUT", "retried": False}))
            return 3
        raise
    except TimeoutError:
        print(json.dumps({"preflight": "PASS", "post": "TIMEOUT", "retried": False}))
        return 3

    data = result.get("data") or {}
    order_id = data.get("id")
    matches = (
        status == 201
        and result.get("success") is True
        and data.get("customerId") == required("E2E_CUSTOMER_ID")
        and data.get("customerName") == os.environ.get("E2E_CUSTOMER_NAME")
        and data.get("restaurantName") == os.environ.get("E2E_RESTAURANT_NAME")
        and data.get("paymentMethod") == "CASH_ON_DELIVERY"
        and isinstance(order_id, str)
    )
    print(json.dumps({
        "preflight": "PASS",
        "post": "PASS" if matches else "RESPONSE_MISMATCH",
        "http_status": status,
        "order_id": order_id,
        "retried": False,
    }))
    return 0 if matches else 5


if __name__ == "__main__":
    try:
        if len(sys.argv) == 2 and sys.argv[1] == "--check-registry":
            wait_for_registry()
            sys.exit(0)
        if len(sys.argv) == 2 and sys.argv[1] == "--check-order":
            wait_for_order()
            sys.exit(0)
        if len(sys.argv) != 1:
            raise RuntimeError("Unexpected test-client arguments")
        sys.exit(submit_once())
    except (RuntimeError, urllib.error.URLError, TimeoutError, ValueError, OSError, KeyError, TypeError) as error:
        print(json.dumps({"result": "FAIL", "reason": str(error)}))
        sys.exit(1)
