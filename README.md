# Food Delivery Microservices

A Java 21 backend for a food-delivery platform, organized as independent Spring Boot microservices. The project demonstrates service discovery, API gateway routing, JWT security, database-per-service design, OpenFeign communication, Resilience4j fault tolerance, Apache Kafka event publication and consumption, Docker Compose deployment, and isolated testing.

## Architecture

```text
Client
  |
  v
API Gateway :8090
  |
  +--> Eureka Server :8571
  |
  +--> User Service :8087
  +--> Restaurant Service :8082
  +--> Order Service :8085
  +--> Payment Service :8084
  +--> Notification Service :8086

PostgreSQL :5433 (host) / :5432 (Docker network)
Kafka :9092 (Docker network)
```

PostgreSQL uses separate databases for User, Restaurant, Order, and Payment services. Eureka provides service discovery and the API Gateway routes external HTTP paths to registered services. Order Service calls User and Restaurant services through OpenFeign. Order events are published to Kafka and consumed by Notification Service.

## Microservices

| Service | Port | Responsibility |
|---|---:|---|
| Eureka Server | 8571 | Service registration and discovery |
| API Gateway | 8090 | External entry point and load-balanced route proxy |
| User Service | 8087 | Registration, login, refresh/logout, profiles, addresses |
| Restaurant Service | 8082 | Restaurants, search, status, and menu management |
| Order Service | 8085 | Order placement, status, cancellation, authorization, payment status updates |
| Payment Service | 8084 | Payment initiation, verification state, and payment history |
| Notification Service | 8086 | Kafka order-event consumption and notification console output |

## Technology Stack

- Java 21
- Spring Boot 4.1
- Spring Cloud 2025.1
- Spring Cloud Gateway
- Netflix Eureka
- Spring Security and JJWT
- Spring Data JPA / Hibernate
- PostgreSQL
- H2 for isolated service tests
- OpenFeign
- Resilience4j circuit breaker and retry
- Apache Kafka 4 in KRaft mode
- Maven Wrapper
- Docker and Docker Compose
- JaCoCo

## Prerequisites

- JDK 21
- Docker Desktop
- Maven is not required when using each service's `mvnw.cmd`; the wrapper supplies Maven
- PowerShell or another shell on Windows

## Environment Variable Setup

Docker Compose expects these variables in a local root `.env` file:

```dotenv
DB_PASSWORD=<database-password>
JWT_SECRET=<base64-encoded-key-with-at-least-32-random-bytes>
INTERNAL_SERVICE_TOKEN=<independent-random-service-token>
```

- `DB_PASSWORD` configures PostgreSQL and the service database connections.
- `JWT_SECRET` is Base64-encoded and shared by JWT-verifying services.
- `INTERNAL_SERVICE_TOKEN` authorizes internal payment-status communication.

Use distinct, randomly generated values. Never commit `.env`, real tokens, private keys, or credentials. The repository `.gitignore` excludes `.env` and environment-specific `.env.*` files, while preserving `.env.example` when present. Rotate any credential that was committed or shared previously.

## Local Setup

From the repository root:

```powershell
docker compose config -q
docker compose up --build
```

Docker Compose starts PostgreSQL, Kafka, Eureka, all services, and the API Gateway. The host database port is `5433`; service containers use PostgreSQL port `5432`.

Useful endpoints:

- Eureka dashboard: `http://localhost:8571`
- API entry point: `http://localhost:8090`
- Notification logs: `docker compose logs -f notification-service`

Stop the application while retaining database data:

```powershell
docker compose down
```

The database data volume can be deliberately removed with:

```powershell
docker compose down -v
```

## API Documentation

All API routes below are available through the API Gateway at `http://localhost:8090`.

### Authentication

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/auth/register` | Register a customer account |
| `POST` | `/api/auth/login` | Obtain access and refresh tokens |
| `POST` | `/api/auth/refresh-token` | Refresh an access token |
| `POST` | `/api/auth/logout` | Revoke the supplied refresh token |

### Users

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/users/profile` | Fetch the authenticated user's profile |
| `PUT` | `/api/users/profile` | Update the authenticated user's profile |
| `GET` | `/api/users/{id}` | Fetch a user by ID |
| `GET` | `/api/users/addresses/{id}` | Fetch an address owned by the caller |
| `GET` | `/api/users/addresses` | List the caller's addresses |
| `POST` | `/api/users/addresses` | Add an address |
| `DELETE` | `/api/users/addresses/{id}` | Delete an address |

### Restaurants

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/restaurants` | List restaurants; supports optional search/city query parameters |
| `GET` | `/api/restaurants/{id}` | Fetch a restaurant |
| `GET` | `/api/restaurants/{id}/menu` | Fetch a restaurant menu |
| `POST` | `/api/restaurants` | Create a restaurant as `RESTAURANT_OWNER` |
| `GET` | `/api/restaurants/my-restaurants` | List the owner's restaurants |
| `PUT` | `/api/restaurants/{id}` | Update an owned restaurant |
| `PATCH` | `/api/restaurants/{id}/status` | Toggle restaurant status |
| `GET` | `/api/restaurants/menu-items/{id}` | Fetch a menu item |
| `POST` | `/api/restaurants/{id}/menu` | Add a menu item |
| `PUT` | `/api/restaurants/{id}/menu/{itemId}` | Update a menu item |
| `DELETE` | `/api/restaurants/{id}/menu/{itemId}` | Delete a menu item |

### Orders

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/orders` | Place an order |
| `GET` | `/api/orders` | List the caller's orders |
| `GET` | `/api/orders/{id}` | Fetch an owned order |
| `PATCH` | `/api/orders/{id}/status` | Update order status |
| `PATCH` | `/api/orders/{id}/cancel` | Cancel an owned order |
| `PATCH` | `/api/orders/{id}/payment-status?status=<status>` | Internal payment-status update |

The internal payment-status route requires the service credential; user JWT authentication alone is not sufficient.

### Payments

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/payments/initiate` | Initiate a simulated payment |
| `POST` | `/api/payments/{id}/verify` | Read provider-verification state |
| `GET` | `/api/payments/history` | Fetch the caller's payment history |

Bearer access tokens are required for protected routes. Refresh tokens are separate from access tokens and are stored as hashes.

## Security Features

- Spring Security role and ownership enforcement
- Signed, typed JWT access tokens
- Refresh-token hashing and rotation
- JWT issuer, signature, expiry, subject, role, and token-type validation
- Internal-service credential for payment-status updates
- Token forwarding between services through OpenFeign
- Public registration restricted to customer accounts
- H2 and application-test isolation for service test profiles

## Resilience4j

Order and Payment services decorate downstream OpenFeign calls with bounded:

- Circuit breakers
- Retries
- 3-second connection and 5-second read timeouts
- Sanitized communication error responses

Transient Feign errors are the configured retry and circuit-breaker failure sources. Order event publication waits for Kafka acknowledgement and converts Kafka/publishing failures into an application exception.

## Kafka Event Flow

```text
Place order
  -> Order Service publishes OrderPlacedEvent
  -> Kafka order-events topic
  -> Notification Service consumer
  -> Console notification log
```

An isolated end-to-end test previously confirmed the order event consumed through Kafka in an isolated network with no host ports, plus database, Eureka, topic, consumer-group, and live-infrastructure isolation checks.

The `Email sent` text printed by the current listener is console simulation output. It does **not** mean an email was delivered.

## Testing

The isolated test profile uses H2 or profile-specific test configuration where present. Run verification from each service directory:

```powershell
.\mvnw.cmd verify
```

For all six application and infrastructure services:

```powershell
Set-Location user-service; .\mvnw.cmd verify
Set-Location ../restaurant-service; .\mvnw.cmd verify
Set-Location ../order-service; .\mvnw.cmd verify
Set-Location ../payment-service; .\mvnw.cmd verify
Set-Location ../notification-service; .\mvnw.cmd verify
Set-Location ../api-gateway; .\mvnw.cmd verify
Set-Location ../eureka-server; .\mvnw.cmd verify
```

Current final rerun results and actual JaCoCo percentages are recorded in [PROJECT_VALIDATION_REPORT.md](PROJECT_VALIDATION_REPORT.md).

To validate Compose without starting, stopping, rebuilding, or restarting containers:

```powershell
docker compose config -q
```

## Current Limitations

- Real payment-provider verification is not implemented.
- Notification output is simulated as a console log; no SMTP or external email provider is configured.
- Several service context-load tests do not activate the test profile and can fail due to missing environment placeholders or an unavailable PostgreSQL instance.
- Eureka currently has no JaCoCo report.
- API Gateway coverage is limited to application context coverage.
- The project does not yet include a frontend.
- Centralized gateway JWT validation is not implemented.
- Production secret rotation and a managed secret store are not configured.

## Deferred Enhancements

### Phase 5 - Razorpay sandbox integration

Razorpay sandbox integration remains deferred. Payment initiation and verification behavior currently remain simulation/PENDING state behavior. A Razorpay sandbox account, credentials, signature verification, webhook handling, and sandbox verification have not been completed or verified.

### Phase 6 - Actual email delivery

Actual SMTP or email-provider integration remains deferred. The Notification Service currently consumes Kafka events and prints console notification text only.

## Portfolio Validation

The project is suitable as a portfolio foundation for Java and microservices work, while the validation report documents the tests that pass and the profile/context issues that remain unresolved.
