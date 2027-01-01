# API Routing & Resilience Table

| Route ID | Public Path | Methods | Backend | Rate Limiter | Retry Policy | Circuit Breaker |
| --- | --- | --- | --- | --- | --- | --- |
| `identity-otp-send` | `/api/v1/identity/auth/send-otp` | `POST` | `identity` | `otpSend` (HMAC phone+IP) | None | `identity-cb` |
| `identity-otp-verify` | `/api/v1/identity/auth/verify-otp` | `POST` | `identity` | `otpVerify` (HMAC phone+IP) | None | `identity-cb` |
| `identity-auth` | `/api/v1/identity/auth/**` | Any | `identity` | `auth` (HMAC IP) | None | `identity-cb` |
| `identity-admin` | `/api/v1/identity/admin/**` | Any | `identity` | `admin` (HMAC user/IP) | None | `identity-cb` |
| `identity-service` | `/api/v1/identity/**` | Any | `identity` | `search` (HMAC user/IP) | `GET`/`HEAD` (2 retries, 502/503/504) | `identity-cb` |
| `marketplace-orders-write` | `/api/v1/orders/**` | `POST,PUT,PATCH,DELETE` | `marketplace` | `booking` (HMAC user/IP) | **None** | `marketplace-cb` |
| `marketplace-orders-read` | `/api/v1/orders/**` | `GET,HEAD` | `marketplace` | `search` (HMAC user/IP) | `GET`/`HEAD` (2 retries, 502/503/504) | `marketplace-cb` |
| `marketplace-payments` | `/api/v1/payments/**` | Any | `marketplace` | `booking` (HMAC user/IP) | **None** | `marketplace-cb` |
| `marketplace-collections` | `/api/v1/collections/**` | Any | `marketplace` | `search` (HMAC user/IP) | `GET`/`HEAD` (1 retry, 502/503/504) | `marketplace-cb` |
| `marketplace-admin` | `/api/v1/marketplace/admin/**` | Any | `marketplace` | `admin` (HMAC user/IP) | None | `marketplace-cb` |
| `marketplace-service` | `/api/v1/marketplace/**` | Any | `marketplace` | `search` (HMAC user/IP) | `GET`/`HEAD` (2 retries, 502/503/504) | `marketplace-cb` |
| `report-service` | `/api/v1/reports/**` | Any | `report` | `report` (HMAC user/IP) | `GET`/`HEAD` (1 retry, 502/503/504) | `report-cb` |
| `settlement-service` | `/api/v1/settlements/**` | Any | `report` | `admin` (HMAC user/IP) | **None** | `report-cb` |
| `ai-service` | `/api/v1/ai/**` | Any | `ai` | `ai` (HMAC user/IP) | **None** | `ai-cb` |

Non-idempotent operations (payments, bookings/orders mutations, OTP, settlements, AI processing) are **never** automatically retried.
