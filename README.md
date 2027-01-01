# ph-med-choice-api-gateway-service

Production-oriented reactive **Spring Cloud Gateway (WebFlux / Netty)** serving as the single public entry point for the MedChoice diagnostic marketplace platform.

## Exact Technology Versions
- **Java:** 21
- **Spring Boot:** `3.3.5`
- **Spring Cloud:** `2023.0.3` (WebFlux Gateway + Resilience4j Reactive Circuit Breaker — pinned to avoid `ForwardedHeadersFilter` `HttpHeaders.headerSet()` incompatibility with Spring Framework 6.1.x in `2023.0.4`)
- **Springdoc OpenAPI WebFlux UI:** `2.6.0`
- **MockWebServer (test):** `4.12.0`
- **Redis Rate Limiting:** Spring Data Redis Reactive (`spring-boot-starter-data-redis-reactive`)
- **Observability:** Spring Boot Actuator, Micrometer Prometheus, OpenTelemetry (`micrometer-tracing-bridge-otel`, `opentelemetry-exporter-otlp`)

## Integrated Backend Services
| Public Route | Target Service |
| --- | --- |
| `/api/v1/identity/**` | `ph-med-choice-identity-partner-service` (`:8081`) |
| `/api/v1/marketplace/**`, `/api/v1/orders/**`, `/api/v1/payments/**`, `/api/v1/collections/**` | `ph-med-choice-marketplace-order-service` (`:8082`) |
| `/api/v1/reports/**`, `/api/v1/settlements/**` | `ph-med-choice-report-settlement-service` (`:8083`) |
| `/api/v1/ai/**` | `ph-med-choice-ai-processing-service` FastAPI (`:8084`) |

## Documentation
- [Architecture](docs/architecture.md)
- [Routing & Resilience](docs/routing.md)
- [Security](docs/security.md)
- [Deployment](docs/deployment.md)
- [Client Integration](docs/api-client-integration.md)

## Quick Start (Local)
```bash
cp .env.example .env
./gradlew clean build
SPRING_PROFILES_ACTIVE=dev java -jar build/libs/ph-med-choice-api-gateway-1.0.0.jar
```
*(Windows: `gradlew.bat clean build`)*
