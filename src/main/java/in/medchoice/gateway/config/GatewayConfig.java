package in.medchoice.gateway.config;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4JCircuitBreakerFactory;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JConfigBuilder;
import org.springframework.cloud.client.circuitbreaker.Customizer;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.cloud.gateway.support.RouteMetadataUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

import java.time.Duration;

/**
 * Defines all public MedChoice API Gateway routes, per-service circuit breakers,
 * Redis distributed rate limiters, and safe GET/HEAD-only retry policies.
 * Non-idempotent POST/PUT/PATCH/DELETE, payment, booking, OTP, and AI mutations are NEVER retried.
 */
@Configuration
public class GatewayConfig {

    @Bean
    public Customizer<ReactiveResilience4JCircuitBreakerFactory> circuitBreakerCustomizer(GatewayProperties props) {
        return factory -> {
            factory.configureDefault(id -> new Resilience4JConfigBuilder(id)
                    .circuitBreakerConfig(defaultCircuitBreakerConfig())
                    .timeLimiterConfig(TimeLimiterConfig.custom()
                            .timeoutDuration(props.timeouts().defaultResponseTimeout())
                            .build())
                    .build());

            configureService(factory, "identity-cb", props.services().identity().responseTimeout());
            configureService(factory, "marketplace-cb", props.services().marketplace().responseTimeout());
            configureService(factory, "report-cb", props.services().report().responseTimeout());
            configureService(factory, "ai-cb", props.services().ai().responseTimeout());
        };
    }

    private void configureService(ReactiveResilience4JCircuitBreakerFactory factory,
                                  String breakerId,
                                  Duration timeout) {
        factory.configure(builder -> builder
                        .circuitBreakerConfig(defaultCircuitBreakerConfig())
                        .timeLimiterConfig(TimeLimiterConfig.custom().timeoutDuration(timeout).build()),
                breakerId);
    }

    private CircuitBreakerConfig defaultCircuitBreakerConfig() {
        return CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(20)
                .minimumNumberOfCalls(10)
                .failureRateThreshold(50.0f)
                .waitDurationInOpenState(Duration.ofSeconds(15))
                .permittedNumberOfCallsInHalfOpenState(5)
                .slowCallDurationThreshold(Duration.ofSeconds(8))
                .slowCallRateThreshold(80.0f)
                .build();
    }

    @Bean
    public RouteLocator medchoiceRoutes(RouteLocatorBuilder builder,
                                        GatewayProperties props,
                                        KeyResolver userOrIpKeyResolver,
                                        KeyResolver otpPhoneAndIpKeyResolver,
                                        KeyResolver ipKeyResolver,
                                        RedisRateLimiter otpSendRateLimiter,
                                        RedisRateLimiter otpVerifyRateLimiter,
                                        RedisRateLimiter authRateLimiter,
                                        RedisRateLimiter searchRateLimiter,
                                        RedisRateLimiter bookingRateLimiter,
                                        RedisRateLimiter reportRateLimiter,
                                        RedisRateLimiter aiRateLimiter,
                                        RedisRateLimiter adminRateLimiter) {
        boolean rl = props.rateLimits().enabled();
        String identityUri = props.services().identity().uri();
        String marketplaceUri = props.services().marketplace().uri();
        String reportUri = props.services().report().uri();
        String aiUri = props.services().ai().uri();

        return builder.routes()
                // 1. Identity OTP send (strict per HMAC(phone+ip), NO retry)
                .route("identity-otp-send", r -> r
                        .path("/api/v1/identity/auth/send-otp")
                        .and().method(HttpMethod.POST)
                        .filters(f -> {
                            f.cacheRequestBody(String.class);
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(otpSendRateLimiter)
                                    .setKeyResolver(otpPhoneAndIpKeyResolver).setDenyEmptyKey(true));
                            return f.circuitBreaker(c -> c.setName("identity-cb")
                                    .setFallbackUri("forward:/internal/fallback/identity"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().identity().responseTimeout().toMillis())
                        .uri(identityUri))

                // 2. Identity OTP verify (strict per HMAC(phone+ip), NO retry)
                .route("identity-otp-verify", r -> r
                        .path("/api/v1/identity/auth/verify-otp")
                        .and().method(HttpMethod.POST)
                        .filters(f -> {
                            f.cacheRequestBody(String.class);
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(otpVerifyRateLimiter)
                                    .setKeyResolver(otpPhoneAndIpKeyResolver).setDenyEmptyKey(true));
                            return f.circuitBreaker(c -> c.setName("identity-cb")
                                    .setFallbackUri("forward:/internal/fallback/identity"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().identity().responseTimeout().toMillis())
                        .uri(identityUri))

                // 3. Identity auth refresh / login (abuse protection, NO retry)
                .route("identity-auth", r -> r
                        .path("/api/v1/identity/auth/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(authRateLimiter)
                                    .setKeyResolver(ipKeyResolver).setDenyEmptyKey(true));
                            return f.circuitBreaker(c -> c.setName("identity-cb")
                                    .setFallbackUri("forward:/internal/fallback/identity"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().identity().responseTimeout().toMillis())
                        .uri(identityUri))

                // 3b. Direct backend auth & partner routes (matches identity-partner-service paths)
                .route("identity-auth-direct", r -> r
                        .path("/api/v1/auth/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(authRateLimiter)
                                    .setKeyResolver(ipKeyResolver).setDenyEmptyKey(true));
                            return f.circuitBreaker(c -> c.setName("identity-cb")
                                    .setFallbackUri("forward:/internal/fallback/identity"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().identity().responseTimeout().toMillis())
                        .uri(identityUri))

                .route("identity-me-direct", r -> r
                        .path("/api/v1/me/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(searchRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            return f.circuitBreaker(c -> c.setName("identity-cb")
                                    .setFallbackUri("forward:/internal/fallback/identity"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().identity().responseTimeout().toMillis())
                        .uri(identityUri))

                .route("identity-partners-direct", r -> r
                        .path("/api/v1/partners/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(searchRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            f.retry(rc -> rc.setRetries(2)
                                    .setMethods(HttpMethod.GET, HttpMethod.HEAD)
                                    .setStatuses(HttpStatus.BAD_GATEWAY, HttpStatus.SERVICE_UNAVAILABLE, HttpStatus.GATEWAY_TIMEOUT)
                                    .setBackoff(Duration.ofMillis(100), Duration.ofMillis(400), 2, true));
                            return f.circuitBreaker(c -> c.setName("identity-cb")
                                    .setFallbackUri("forward:/internal/fallback/identity"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().identity().responseTimeout().toMillis())
                        .uri(identityUri))

                // 4. Identity admin (stricter limit, NO retry on mutations)
                .route("identity-admin", r -> r
                        .path("/api/v1/identity/admin/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(adminRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            return f.circuitBreaker(c -> c.setName("identity-cb")
                                    .setFallbackUri("forward:/internal/fallback/identity"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().identity().responseTimeout().toMillis())
                        .uri(identityUri))

                // 5. Identity general
                .route("identity-service", r -> r
                        .path("/api/v1/identity/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(searchRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            f.retry(rc -> rc.setRetries(2)
                                    .setMethods(HttpMethod.GET, HttpMethod.HEAD)
                                    .setStatuses(HttpStatus.BAD_GATEWAY, HttpStatus.SERVICE_UNAVAILABLE, HttpStatus.GATEWAY_TIMEOUT)
                                    .setBackoff(Duration.ofMillis(100), Duration.ofMillis(400), 2, true));
                            return f.circuitBreaker(c -> c.setName("identity-cb")
                                    .setFallbackUri("forward:/internal/fallback/identity"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().identity().responseTimeout().toMillis())
                        .uri(identityUri))

                // 6. Orders / Bookings (stricter limit, NEVER auto-retried on POST/PUT/PATCH/DELETE)
                .route("marketplace-orders-write", r -> r
                        .path("/api/v1/orders/**")
                        .and().method(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE)
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(bookingRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            return f.circuitBreaker(c -> c.setName("marketplace-cb")
                                    .setFallbackUri("forward:/internal/fallback/marketplace"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().marketplace().responseTimeout().toMillis())
                        .uri(marketplaceUri))

                .route("marketplace-orders-read", r -> r
                        .path("/api/v1/orders/**")
                        .and().method(HttpMethod.GET, HttpMethod.HEAD)
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(searchRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            f.retry(rc -> rc.setRetries(2)
                                    .setMethods(HttpMethod.GET, HttpMethod.HEAD)
                                    .setStatuses(HttpStatus.BAD_GATEWAY, HttpStatus.SERVICE_UNAVAILABLE, HttpStatus.GATEWAY_TIMEOUT)
                                    .setBackoff(Duration.ofMillis(100), Duration.ofMillis(400), 2, true));
                            return f.circuitBreaker(c -> c.setName("marketplace-cb")
                                    .setFallbackUri("forward:/internal/fallback/marketplace"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().marketplace().responseTimeout().toMillis())
                        .uri(marketplaceUri))

                // 7. Payments (strict rate limit, ZERO automatic retries)
                .route("marketplace-payments", r -> r
                        .path("/api/v1/payments/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(bookingRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            return f.circuitBreaker(c -> c.setName("marketplace-cb")
                                    .setFallbackUri("forward:/internal/fallback/marketplace"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().marketplace().responseTimeout().toMillis())
                        .uri(marketplaceUri))

                // 8. Collections
                .route("marketplace-collections", r -> r
                        .path("/api/v1/collections/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(searchRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            f.retry(rc -> rc.setRetries(1)
                                    .setMethods(HttpMethod.GET, HttpMethod.HEAD)
                                    .setStatuses(HttpStatus.BAD_GATEWAY, HttpStatus.SERVICE_UNAVAILABLE, HttpStatus.GATEWAY_TIMEOUT)
                                    .setBackoff(Duration.ofMillis(100), Duration.ofMillis(300), 2, true));
                            return f.circuitBreaker(c -> c.setName("marketplace-cb")
                                    .setFallbackUri("forward:/internal/fallback/marketplace"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().marketplace().responseTimeout().toMillis())
                        .uri(marketplaceUri))

                // 9. Marketplace general / search
                .route("marketplace-admin", r -> r
                        .path("/api/v1/marketplace/admin/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(adminRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            return f.circuitBreaker(c -> c.setName("marketplace-cb")
                                    .setFallbackUri("forward:/internal/fallback/marketplace"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().marketplace().responseTimeout().toMillis())
                        .uri(marketplaceUri))

                .route("marketplace-service", r -> r
                        .path("/api/v1/marketplace/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(searchRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            f.retry(rc -> rc.setRetries(2)
                                    .setMethods(HttpMethod.GET, HttpMethod.HEAD)
                                    .setStatuses(HttpStatus.BAD_GATEWAY, HttpStatus.SERVICE_UNAVAILABLE, HttpStatus.GATEWAY_TIMEOUT)
                                    .setBackoff(Duration.ofMillis(100), Duration.ofMillis(400), 2, true));
                            return f.circuitBreaker(c -> c.setName("marketplace-cb")
                                    .setFallbackUri("forward:/internal/fallback/marketplace"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().marketplace().responseTimeout().toMillis())
                        .uri(marketplaceUri))

                // 9b. Direct catalog & prescription routes (matches marketplace-order-service paths)
                .route("marketplace-prescriptions-direct", r -> r
                        .path("/api/v1/prescriptions/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(bookingRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            return f.circuitBreaker(c -> c.setName("marketplace-cb")
                                    .setFallbackUri("forward:/internal/fallback/marketplace"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().marketplace().responseTimeout().toMillis())
                        .uri(marketplaceUri))

                .route("marketplace-catalog-direct", r -> r
                        .path("/api/v1/catalog/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(searchRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            f.retry(rc -> rc.setRetries(2)
                                    .setMethods(HttpMethod.GET, HttpMethod.HEAD)
                                    .setStatuses(HttpStatus.BAD_GATEWAY, HttpStatus.SERVICE_UNAVAILABLE, HttpStatus.GATEWAY_TIMEOUT)
                                    .setBackoff(Duration.ofMillis(100), Duration.ofMillis(400), 2, true));
                            return f.circuitBreaker(c -> c.setName("marketplace-cb")
                                    .setFallbackUri("forward:/internal/fallback/marketplace"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().marketplace().responseTimeout().toMillis())
                        .uri(marketplaceUri))

                // 10. Reports (controlled download limits, safe GET retry only)
                .route("report-service", r -> r
                        .path("/api/v1/reports/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(reportRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            f.retry(rc -> rc.setRetries(1)
                                    .setMethods(HttpMethod.GET, HttpMethod.HEAD)
                                    .setStatuses(HttpStatus.BAD_GATEWAY, HttpStatus.SERVICE_UNAVAILABLE, HttpStatus.GATEWAY_TIMEOUT)
                                    .setBackoff(Duration.ofMillis(150), Duration.ofMillis(450), 2, true));
                            return f.circuitBreaker(c -> c.setName("report-cb")
                                    .setFallbackUri("forward:/internal/fallback/report"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().report().responseTimeout().toMillis())
                        .uri(reportUri))

                // 11. Settlements (strict admin limit, ZERO automatic retries)
                .route("settlement-service", r -> r
                        .path("/api/v1/settlements/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(adminRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            return f.circuitBreaker(c -> c.setName("report-cb")
                                    .setFallbackUri("forward:/internal/fallback/report"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().report().responseTimeout().toMillis())
                        .uri(reportUri))

                // 12. AI Processing (FastAPI — longer timeout, per-user quota, NO retry on mutations)
                .route("ai-service", r -> r
                        .path("/api/v1/ai/**")
                        .filters(f -> {
                            if (rl) f.requestRateLimiter(c -> c.setRateLimiter(aiRateLimiter)
                                    .setKeyResolver(userOrIpKeyResolver).setDenyEmptyKey(true));
                            return f.circuitBreaker(c -> c.setName("ai-cb")
                                    .setFallbackUri("forward:/internal/fallback/ai"));
                        })
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, props.services().ai().responseTimeout().toMillis())
                        .uri(aiUri))
                .build();
    }
}
