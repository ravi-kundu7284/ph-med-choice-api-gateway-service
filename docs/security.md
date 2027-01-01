# Security Model

## JWT Verification
- Algorithm: **RS256** only (`NimbusReactiveJwtDecoder`).
- Key distribution: JWKS URI (`JWT_JWK_SET_URI`) enables automatic zero-downtime key rotation. Static RSA PEM (`JWT_PUBLIC_KEY_PEM`) is supported for local/dev testing only.
- Validated claims: signature, `iss`, `aud`, `exp` (30s skew), and `nbf` (30s skew).

## Header Spoofing Prevention
Before forwarding any request, `IdentityHeaderSanitizerFilter` removes client-supplied values for:
`X-User-Id`, `X-Role`, `X-Roles`, `X-Partner-Id`, `X-Lab-Id`, `X-Tenant-Id`, `X-Auth-Source`, `X-Forwarded-User`, `X-Forwarded-Role`, `X-User-Email`, `X-Auth-Scope`, `X-Original-User`, `X-Consumer-Id`, `X-Consumer-Username`.

Trusted identity headers are injected solely from the verified JWT. Backend services MUST still independently validate authorization and resource ownership.

## Roles & Coarse Route Access
Supported roles: `PATIENT`, `COLLECTOR`, `LAB_ADMIN`, `LAB_STAFF`, `SUPPORT_AGENT`, `ADMIN`, `SUPER_ADMIN`.
- Public allowlist: `POST /api/v1/identity/auth/send-otp`, `POST /api/v1/identity/auth/verify-otp`, `POST /api/v1/identity/auth/refresh`, `GET /actuator/health/**`.
- Payment webhooks are **not** globally exempted; each provider webhook must implement cryptographic signature verification before being added to an allowlist.
- Production Swagger/OpenAPI is disabled (`OPENAPI_ENABLED=false`, `OPENAPI_PUBLIC_ACCESS=false`); when enabled in non-prod/admin environments, access requires `ADMIN` or `SUPER_ADMIN` unless `OPENAPI_PUBLIC_ACCESS=true`.

## Privacy-Preserving Rate Limiting & Logging
- Redis keys are HMAC-SHA256 digests (`rl:<namespace>:<128-bit hex>`) keyed with `RATE_LIMIT_KEY_PEPPER`. Raw phone numbers and IPs are never stored in Redis.
- Access logs emit only HTTP method, sanitized path (UUIDs and 8–15 digit sequences redacted), status, duration, route ID, and correlation ID. Headers, query strings, bodies, OTPs, tokens, and PII are never logged.
