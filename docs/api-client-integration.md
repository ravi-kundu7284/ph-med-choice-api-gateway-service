# API Client Integration Guide

All MedChoice client applications (Patient React Native, Partner React Native, Admin Web, Lab Portal) must communicate exclusively through the API Gateway over HTTPS.

## Required Headers
- `Authorization: Bearer <access_jwt>` — required on all non-public endpoints.
- `X-Correlation-Id: <uuid>` — optional; if omitted or invalid, the gateway generates one and echoes it back in every response for support/debugging.
- `Idempotency-Key: <unique-key>` — required for order creation, booking, and payment mutations (the gateway never auto-retries non-idempotent requests).

## Standard Error Format
```json
{
  "success": false,
  "error": {
    "code": "SERVICE_UNAVAILABLE",
    "message": "The requested service is temporarily unavailable",
    "correlationId": "550e8400-e29b-41d4-a716-446655440000"
  },
  "timestamp": "2027-01-01T15:00:00Z"
}
```
Clients should inspect `error.code`, respect `Retry-After` on HTTP `429`, and display `error.correlationId` for user-facing support escalation.

## Never Send Untrusted Identity Headers
Do not attempt to pass `X-User-Id`, `X-Role`, `X-Partner-Id`, or similar headers from clients; the gateway unconditionally strips them.
