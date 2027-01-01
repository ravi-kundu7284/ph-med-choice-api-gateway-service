package in.medchoice.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

@ConfigurationProperties(prefix = "app")
public record GatewayProperties(
        Services services,
        Jwt jwt,
        Cors cors,
        RateLimits rateLimits,
        OpenApi openApi,
        Timeouts timeouts
) {
    public record Services(ServiceTarget identity, ServiceTarget marketplace, ServiceTarget report, ServiceTarget ai) {}
    public record ServiceTarget(String uri, Duration responseTimeout) {}
    public record Jwt(String issuer, String audience, String jwkSetUri, String publicKeyPem) {}
    public record Cors(List<String> allowedOrigins, boolean allowCredentials) {}
    public record OpenApi(boolean publicAccess) {}
    public record Timeouts(Duration connectTimeout, Duration defaultResponseTimeout) {}

    public record LimitSpec(int replenishRate, int burstCapacity) {}

    public record RateLimits(
            String keyPepper,
            boolean enabled,
            LimitSpec otpSend,
            LimitSpec otpVerify,
            LimitSpec auth,
            LimitSpec search,
            LimitSpec booking,
            LimitSpec report,
            LimitSpec ai,
            LimitSpec admin
    ) {}
}
