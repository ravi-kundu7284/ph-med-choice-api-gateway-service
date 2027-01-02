# Service Guide — `ph-med-choice-api-gateway-service`

## Scope
Reactive Spring Cloud Gateway (WebFlux / Netty) providing the single public entry point for all MedChoice clients. Holds no relational DB and no business logic; uses Redis solely for distributed HMAC-SHA256 rate limiting.

## Quick Links
- [Platform Master Guide](PLATFORM_MASTER_GUIDE.md)
- [Database Architecture & Flow](DATABASE_FLOW.md)
- [Architecture](architecture.md)
- [Routing Table](routing.md)
- [Security Model](security.md)
- [Deployment Guide](deployment.md)
- [Client Integration](api-client-integration.md)
- [Postman Collection](postman/MedChoice-Microservices.postman_collection.json)
- [Postman Local Environment](postman/MedChoice-Local.postman_environment.json)

## Role Alignment Fix
Accepts both diagnostic marketplace roles (`PATIENT`, `COLLECTOR`, `LAB_ADMIN`, `LAB_STAFF`, `SUPPORT_AGENT`, `ADMIN`, `SUPER_ADMIN`) and backend service roles (`CUSTOMER`, `PARTNER`, `FINANCE_OPS`) in `JwtRoleConverter` and `SecurityConfig`.

## Run & Test
```bash
./gradlew clean build
SPRING_PROFILES_ACTIVE=dev java -jar build/libs/ph-med-choice-api-gateway-1.0.0.jar
```
