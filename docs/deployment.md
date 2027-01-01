# Deployment Guide

## Prerequisites
- Kubernetes 1.28+ cluster with AWS Load Balancer Controller (ALB), TLS ACM certificate, and NetworkPolicy support.
- Private managed Redis 7+ (TLS enabled, auth enabled) for distributed rate limiting.
- Deployed private backend services: `identity-partner-service` (8081), `marketplace-order-service` (8082), `report-settlement-service` (8083), `ai-processing-service` (8084).
- OTLP Collector / Prometheus / Grafana / centralized JSON log aggregation.

## Local Execution
```bash
cp .env.example .env
# Start Redis locally (or via Docker) and set service URLs
SPRING_PROFILES_ACTIVE=dev ./gradlew bootRun
```

## Docker Build
```bash
docker build -f docker/Dockerfile -t ghcr.io/ravi-kundu7284/ph-med-choice-api-gateway-service:1.0.0 .
```

## Kubernetes Apply Order
1. Replace placeholders in `k8s/configmap.yaml` (`Secret` values via External Secrets Operator / AWS Secrets Manager — never commit real secrets) and `k8s/ingress.yaml` (`REPLACE_WITH_ACM_CERTIFICATE_ARN`).
2. Apply manifests:
```bash
kubectl apply -f k8s/configmap.yaml
kubectl apply -f k8s/deployment.yaml
kubectl apply -f k8s/service.yaml
kubectl apply -f k8s/hpa.yaml
kubectl apply -f k8s/network-policy.yaml
kubectl apply -f k8s/ingress.yaml
```
3. Verify rollout:
```bash
kubectl -n medchoice rollout status deployment/medchoice-api-gateway
```

## Production Hardening Checklist
- Configure HSTS response header policy at AWS CloudFront / ALB TLS listener.
- Confirm `OPENAPI_ENABLED=false` and `REDIS_SSL_ENABLED=true`.
- Confirm backend services and Redis have no public Ingress and enforce `NetworkPolicy`.
- Move `/actuator/prometheus` to an internal management port or configure authenticated scraping before enabling Prometheus.
- Rotate `RATE_LIMIT_KEY_PEPPER` and RSA JWT signing keys via JWKS overlap window.
