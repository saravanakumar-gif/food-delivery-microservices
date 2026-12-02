# Project Validation Report

## Validation Scope

Final verification was performed by Maven for Eureka Server, API Gateway, User, Restaurant, Order, Payment, and Notification services. Docker Compose was checked only with `docker compose config -q`. No Docker containers were started, stopped, rebuilt, or restarted.

## Final Maven Results

| Service | Maven result | Tests | Failures | Errors | Skipped |
|---|---|---:|---:|---:|---:|
| Eureka Server | PASS | 1 | 0 | 0 | 0 |
| API Gateway | PASS | 1 | 0 | 0 | 0 |
| User Service | FAIL | 23 | 0 | 4 | 0 |
| Restaurant Service | FAIL | 11 | 0 | 3 | 0 |
| Order Service | FAIL | 31 | 0 | 5 | 0 |
| Payment Service | FAIL | 23 | 0 | 5 | 0 |
| Notification Service | PASS | 4 | 0 | 0 | 0 |

### Maven failure analysis

- User Service:
  - Three web-context tests fail because `JWT_SECRET` is unresolved.
  - The application context test fails because it attempts PostgreSQL on localhost and no PostgreSQL is available in the isolated run.
- Restaurant Service:
  - Two web-context tests fail because `JWT_SECRET` is unresolved.
  - The application context test attempts unavailable PostgreSQL.
- Order Service:
  - Four web-context tests fail because `JWT_SECRET` is unresolved.
  - The application context test attempts unavailable PostgreSQL.
- Payment Service:
  - Four web-context tests fail because `INTERNAL_SERVICE_TOKEN` is unresolved.
  - The application context test attempts unavailable PostgreSQL.

These failures are unresolved test-profile/context issues. They do not indicate assertion failures, and no production code or test configuration was changed during Phase 7.

## Actual JaCoCo Line Coverage

Coverage below is calculated from the generated `target/site/jacoco/jacoco.csv` reports after the final verification run.

| Service | Line coverage |
|---|---:|
| Eureka Server | No JaCoCo report |
| API Gateway | 33.33% |
| User Service | 78.71% |
| Restaurant Service | 74.71% |
| Order Service | 80.83% |
| Payment Service | 85.96% |
| Notification Service | 93.10% |

No coverage percentage was estimated or invented.

## Docker Compose Validation

`docker compose config -q` completed successfully and returned no syntax/interpolation errors. This validates Compose syntax and configuration only. It does not validate runtime startup or container health.

## Completed Features

- Database-per-service microservice architecture
- Eureka service discovery
- API Gateway routing
- JWT authentication and refresh-token handling
- Spring Security role and ownership authorization
- PostgreSQL persistence
- OpenFeign service-to-service communication
- Resilience4j circuit breakers and retries
- Internal credential protection for payment-status updates
- Kafka order-event publication and consumption
- Simulated payment initiation and PENDING verification state
- Console notification simulation
- H2/profile-based repository and security tests
- JaCoCo Maven verification
- Docker Compose deployment and isolated test Compose configuration

## Secret and Configuration Review

- `.gitignore` excludes `.env` and environment-specific `.env.*` files.
- Main application configuration uses environment placeholders for database, JWT, and internal-service secrets.
- Docker Compose requires the database, JWT, and internal-service variables.
- No secret values are duplicated in this report or the README.
- A local `.env` file was found; because it contains real local credentials, it must remain uncommitted and should be replaced with random deployment-specific values.

## Known Limitations

- Payment provider integration and verification are not complete.
- Notification output is console-only.
- Four services have Maven context/profile issues that prevent all tests from passing in a fresh isolated rerun.
- No Eureka JaCoCo report exists.
- No live Docker runtime validation was performed.
- No frontend is included.
- No managed production secret store is configured.

## Deferred Phase 5 and Phase 6 Work

### Razorpay - deferred

Razorpay sandbox integration is deferred. Sandbox account setup, API credentials, signature verification, webhooks, and end-to-end provider verification were not performed.

### Actual email delivery - deferred

SMTP or an external email provider is deferred. The Kafka listener currently logs notification text to the console.

The prior isolated E2E audit confirmed that an order event could be consumed through an isolated Kafka setup and that the notification log path executed. The `"Email sent"` text does not demonstrate actual email delivery.

## Setup and Execution

1. Install JDK 21 and Docker Desktop.
2. Create a root `.env` using placeholder-safe names and random deployment values.
3. Run `docker compose config -q`.
4. Run `docker compose up --build`.
5. Use `http://localhost:8090` as the API entry point.
6. Stop with `docker compose down`; use `docker compose down -v` only when deletion of database data is intentional.

## Portfolio Readiness Assessment

**Conditionally ready to showcase:** the project demonstrates a substantial microservices architecture, security, messaging, resilience, containers, tests, and API design. Before a fully polished portfolio release, the test-profile context failures should be repaired with test-only configuration and all services should pass a fresh isolated Maven verification. Razorpay and actual email delivery should remain visibly documented as future enhancements.
