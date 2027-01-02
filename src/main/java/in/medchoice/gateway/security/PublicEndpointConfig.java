package in.medchoice.gateway.security;

import java.util.List;

/**
 * Single source of truth for explicitly approved unauthenticated endpoints.
 * Payment webhooks are intentionally NOT exempted globally; each provider webhook
 * must enforce cryptographic signature verification before being added to an allowlist.
 */
public final class PublicEndpointConfig {
    private PublicEndpointConfig() {}

    public static final List<String> PUBLIC_POST_PATHS = List.of(
            "/api/v1/identity/auth/send-otp",
            "/api/v1/identity/auth/verify-otp",
            "/api/v1/identity/auth/refresh",
            "/api/v1/auth/register",
            "/api/v1/auth/login",
            "/api/v1/auth/refresh"
    );

    public static final List<String> PUBLIC_GET_PATHS = List.of(
            "/actuator/health",
            "/actuator/health/**",
            "/api/v1/catalog/labs",
            "/api/v1/catalog/products",
            "/api/v1/catalog/products/**"
    );

    public static final List<String> SWAGGER_PATHS = List.of(
            "/swagger-ui.html",
            "/swagger-ui/**",
            "/v3/api-docs/**",
            "/webjars/**"
    );

    public static final List<String> NO_STORE_PATH_PREFIXES = List.of(
            "/api/v1/identity/auth/",
            "/api/v1/auth/",
            "/api/v1/reports/",
            "/api/v1/settlements/",
            "/api/v1/payments/",
            "/api/v1/ai/"
    );
}
