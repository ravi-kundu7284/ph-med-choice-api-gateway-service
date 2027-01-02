# MedChoice Platform — Master Engineering Documentation

Single consolidated reference for the entire **MedChoice** microservice platform (**Java 21**, **Spring Boot 3.3.5**, **Spring Cloud 2023.0.3**, **Gradle 8.5**, **PostgreSQL 18**, **Liquibase** on schema **`dev`**, **RabbitMQ**, **Redis**).

---

## 1. Services Overview

| Service Repository | Port | Database (`localhost:5433`) | Schema | Migration Tool | Primary Role |
| --- | ---: | --- | --- | --- | --- |
| `ph-med-choice-api-gateway-service` | `8080` | None *(Redis for rate limits)* | — | — | Single public entry point (WebFlux/Netty), JWT validation, routing, RBAC, circuit breakers, CORS, tracing |
| `ph-med-choice-identity-partner-service` | `8081` | `ph_identity_partner_db` | `dev` | Liquibase | Auth, RS256 JWT/JWKS issuance, rotating refresh tokens, partner onboarding & commissions |
| `ph-med-choice-marketplace-order-service` | `8082` | `ph_marketplace_order_db` | `dev` | Liquibase | Catalog CRUD, atomic inventory reservation, server-side `BigDecimal` pricing, order lifecycle |
| `ph-med-choice-report-settlement-service` | `8083` | `ph_report_settlement_db` | `dev` | Liquibase | Immutable ledger, reversal entries, maker-checker settlement batches, partner reports, reconciliation |
| `ph-med-choice-ai-processing-service` *(FastAPI)* | `8084` | External *(repo not in workspace)* | — | — | Diagnostic report AI processing (routed via `/api/v1/ai/**`) |

---

## 2. High-Level Architecture

```mermaid
flowchart LR
    Clients["Patient / Partner / Admin / Lab Clients"] --> ALB["AWS ALB / HTTPS"]
    ALB --> GW["API Gateway :8080\n(WebFlux + Resilience4j + Redis RL)"]
    GW --> ID["Identity & Partner :8081"]
    GW --> MP["Marketplace & Order :8082"]
    GW --> RS["Report & Settlement :8083"]
    GW --> AI["AI Processing FastAPI :8084"]

    ID --> DB1[("PostgreSQL\nph_identity_partner_db.dev")]
    MP --> DB2[("PostgreSQL\nph_marketplace_order_db.dev")]
    RS --> DB3[("PostgreSQL\nph_report_settlement_db.dev")]
    GW -.-> Redis[("Redis\nHMAC Rate Limit Keys")]

    ID -. "partner.approved/suspended.v1" .-> MQ(("RabbitMQ\nmedchoice.events"))
    MP -. "order.placed/confirmed/fulfilled/cancelled.v1" .-> MQ
    MQ -. "partner.#" .-> MP
    MQ -. "partner.#, order.#" .-> RS
    RS -. "settlement.batch.*.v1" .-> MQ
```

---

## 3. Authentication, Roles & Header Propagation

- **Token signing:** `identity-partner-service` signs **RS256** JWTs (`iss`, `aud`, `sub`, `email`, `roles`, optional `partner_id`) and publishes public keys at `GET /.well-known/jwks.json`.
- **Verification:** Downstream services and API Gateway validate signature, `iss`, `aud`, `exp`, and `nbf` strictly via JWKS URI (zero private keys outside identity service).
- **Approved Gateway Roles:** `PATIENT`, `CUSTOMER`, `PARTNER`, `FINANCE_OPS`, `COLLECTOR`, `LAB_ADMIN`, `LAB_STAFF`, `SUPPORT_AGENT`, `ADMIN`, `SUPER_ADMIN`.
- **Spoofing prevention:** `IdentityHeaderSanitizerFilter` removes all 14 untrusted client identity headers before forwarding and injects trusted headers strictly from verified JWT claims.
- **Public routes (Gateway):** `POST /api/v1/identity/auth/send-otp`, `POST /api/v1/identity/auth/verify-otp`, `POST /api/v1/identity/auth/refresh`, `GET /actuator/health/**`. Payment webhooks are **not** globally exempted.

---

## 4. Database Strategy & Flow

See full ER diagrams and event/data lifecycle in [DATABASE_FLOW.md](DATABASE_FLOW.md).

- Every database-backed service uses **PostgreSQL**, isolated DB-per-service, **Liquibase** (`classpath:db/changelog/db.changelog-master.yaml`), and schema **`dev`** (`hibernate.default_schema: dev`, `spring.liquibase.default-schema: dev`, `spring.liquibase.liquibase-schema: dev`, `hibernate.ddl-auto: validate`).
- No cross-service database reads or joins; projections sync asynchronously via transactional outbox (`outbox_events` with `FOR UPDATE SKIP LOCKED` + correlated RabbitMQ confirms) and idempotent inbox (`processed_events`).

---

## 5. API Documentation & Postman

- **Swagger UI:**
  - Gateway: `http://localhost:8080/swagger-ui.html`
  - Identity: `http://localhost:8081/swagger-ui.html`
  - Marketplace: `http://localhost:8082/swagger-ui.html`
  - Settlement: `http://localhost:8083/swagger-ui.html`
- **Downloadable Postman Files:**
  - Collection: `docs/postman/MedChoice-Microservices.postman_collection.json` (53 requests, auto-captures JWTs and IDs)
  - Environment: `docs/postman/MedChoice-Local.postman_environment.json`

---

## 6. Seeded Local Test Records (Created Live on PostgreSQL 18)

Seeded via REST APIs on `localhost:8081–8083` (projections synced locally because RabbitMQ is not installed locally):
- **Users** (`ph_identity_partner_db.dev.users`, password: `StrongPass123!`):
  - `admin.seed@medchoice.ph` (`ADMIN`)
  - `fin.maker@medchoice.ph` (`FINANCE_OPS`)
  - `fin.checker@medchoice.ph` (`FINANCE_OPS`)
  - `partner.seed@medchoice.ph` (`PARTNER`)
  - `patient.seed@medchoice.ph` (`CUSTOMER`)
- **Partner:** `MC-DIAG-01` (*MedChoice Diagnostics Hub Inc.*, `ACTIVE`, `1200 bps` = 12%, `PHP`)
- **Products:** `LAB-CBC-01` (*Complete Blood Count (CBC)*, `450.00 PHP`), `LAB-LIPID-01` (*Lipid Profile Panel*, `800.00 PHP`)
- **Orders:** 1 `FULFILLED` (`2x CBC + 1x Lipid - 100 discount = 1600.00`, `192.00 tax`, `1792.00 grandTotal`, `192.00 commission`, `1408.00 netPartner`), 1 `CANCELLED` (stock restored).
- **Settlement:** 1 `PAID` batch (`netPayoutAmount = 1408.00`, maker-checker approved by different `FINANCE_OPS` user), reconciliation report `balanced = true`.

---

## 7. Build, Test & Local Run

```bash
# Build & test any service
./gradlew clean build

# Run backend service locally against PostgreSQL (localhost:5433, schema dev)
./gradlew localRun

# Run API Gateway locally (without Redis rate limiting)
SPRING_PROFILES_ACTIVE=dev RATE_LIMIT_ENABLED=false \
  JWT_JWK_SET_URI=http://localhost:8081/.well-known/jwks.json \
  java -jar build/libs/ph-med-choice-api-gateway-1.0.0.jar
```

---

## 8. Externalized Configuration

Every service provides a complete `.env.example` documenting all environment variables (`DB_*`, `RABBITMQ_*`, `OUTBOX_*`, `JWT_*`, `CORS_*`, `IDEMPOTENCY_*`, `REDIS_*`, `OTEL_*`, business defaults, timeouts, rate limits, `SWAGGER_ENABLED`). Production configs never contain hardcoded passwords or signing keys.

---

## 9. Remaining Production Tasks
- Provision managed PostgreSQL 15+, TLS RabbitMQ 3.12+, TLS Redis 7+, Vault/External Secrets Operator for RSA JWT keys, `DB_PASSWORD`, and `RATE_LIMIT_KEY_PEPPER`.
- Build & Trivy-scan Docker images in CI (Docker CLI not installed on this workstation).
- Run `RedisRateLimiterIntegrationTest` with Docker/Testcontainers in CI.
- Validate Kubernetes manifests (`kubeconform` / `kubectl --dry-run=server`) and move `/actuator/prometheus` to an internal management port.
- Deploy `ph-med-choice-ai-processing-service` (FastAPI) behind `:8084`.
