# MedChoice API Gateway Architecture

## Overview
`ph-med-choice-api-gateway` is a reactive **Spring Cloud Gateway (WebFlux / Netty)** service serving as the single public entry point for MedChoice patient, partner, lab portal, and admin web clients. It connects zero databases and contains zero business logic.

## Request Pipeline
1. **AWS ALB / TLS Termination** — terminates HTTPS (TLS 1.2/1.3), redirects HTTP to HTTPS, enforces HSTS at the edge.
2. **`CorrelationIdFilter` (Order: `HIGHEST_PRECEDENCE`)** — accepts validated `X-Correlation-Id` or generates a UUID; forwards downstream and echoes back in response.
3. **`RequestValidationFilter` (+5)** — rejects path traversal (`..`, `%2e%2e`, `%00`, `\`), oversized paths (>2048), excessive headers (>100), and external access to `/internal/**`.
4. **`SecurityHeadersFilter` (+10)** — sets `X-Content-Type-Options`, `Referrer-Policy`, `X-Frame-Options`, `Permissions-Policy`, `CSP`, and `Cache-Control: no-store` on auth, payment, report, settlement, and AI routes.
5. **`RequestLoggingFilter` (+15)** — records Micrometer latency/error/429 counters and emits structured JSON logs with sanitized paths (UUIDs and phone numbers masked).
6. **Spring WebFlux Security** — stateless RS256 JWT validation (signature, `iss`, `aud`, `exp`, `nbf`), public allowlist enforcement, coarse RBAC.
7. **`IdentityHeaderSanitizerFilter` (+20 GlobalFilter)** — strips all untrusted client identity headers and injects verified `X-User-Id`, `X-Role`, `X-Roles`, `X-Partner-Id`, `X-Lab-Id`, and `X-Auth-Source`.
8. **Rate Limiting** — Redis-backed `RedisRateLimiter` using HMAC-SHA256 derived keys (no raw phone numbers or IPs stored in Redis).
9. **Resilience** — per-service Resilience4j circuit breakers (`identity-cb`, `marketplace-cb`, `report-cb`, `ai-cb`), bounded Netty pool, explicit timeouts, GET/HEAD-only retries on 502/503/504, and standardized fallback JSON responses.

## Backend Services
| Service Key | Default URI | Timeout | Purpose |
| --- | --- | --- | --- |
| `identity` | `http://identity-service:8081` | 8s | Identity, OTP, JWT/JWKS, partner onboarding |
| `marketplace` | `http://marketplace-service:8082` | 10s | Catalog, orders, payments, collections |
| `report` | `http://report-service:8083` | 15s | Reports, ledger, settlements |
| `ai` | `http://ai-service:8084` | 30s | FastAPI diagnostic report AI processing |
