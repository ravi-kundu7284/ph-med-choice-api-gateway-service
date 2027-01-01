package in.medchoice.gateway.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.medchoice.gateway.util.DerivedKeyHasher;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;

/**
 * Configures Redis-backed distributed rate limiters and privacy-preserving HMAC key resolvers.
 * No raw phone numbers, emails, user IDs, or IP addresses are stored in Redis keys.
 */
@Configuration
public class RedisConfig {

    @Bean
    public DerivedKeyHasher derivedKeyHasher(GatewayProperties properties) {
        return new DerivedKeyHasher(properties.rateLimits().keyPepper());
    }

    @Bean
    @Primary
    public KeyResolver userOrIpKeyResolver(DerivedKeyHasher hasher) {
        return exchange -> exchange.getPrincipal()
                .filter(JwtAuthenticationToken.class::isInstance)
                .cast(JwtAuthenticationToken.class)
                .map(JwtAuthenticationToken::getName)
                .map(userId -> hasher.deriveKey("user", userId))
                .defaultIfEmpty(hasher.deriveKey("ip", resolveClientIp(exchange)));
    }

    @Bean
    public KeyResolver otpPhoneAndIpKeyResolver(DerivedKeyHasher hasher, ObjectMapper objectMapper) {
        return exchange -> {
            String ip = resolveClientIp(exchange);
            Object cachedBody = exchange.getAttribute(ServerWebExchangeUtils.CACHED_REQUEST_BODY_ATTR);
            String phone = extractPhone(cachedBody, objectMapper);
            String composite = phone != null ? phone + "|" + ip : ip;
            return Mono.just(hasher.deriveKey("otp", composite));
        };
    }

    @Bean
    public KeyResolver ipKeyResolver(DerivedKeyHasher hasher) {
        return exchange -> Mono.just(hasher.deriveKey("ip", resolveClientIp(exchange)));
    }

    @Bean
    public RedisRateLimiter otpSendRateLimiter(GatewayProperties p) {
        return limiter(p.rateLimits().otpSend());
    }

    @Bean
    public RedisRateLimiter otpVerifyRateLimiter(GatewayProperties p) {
        return limiter(p.rateLimits().otpVerify());
    }

    @Bean
    public RedisRateLimiter authRateLimiter(GatewayProperties p) {
        return limiter(p.rateLimits().auth());
    }

    @Bean
    @Primary
    public RedisRateLimiter searchRateLimiter(GatewayProperties p) {
        return limiter(p.rateLimits().search());
    }

    @Bean
    public RedisRateLimiter bookingRateLimiter(GatewayProperties p) {
        return limiter(p.rateLimits().booking());
    }

    @Bean
    public RedisRateLimiter reportRateLimiter(GatewayProperties p) {
        return limiter(p.rateLimits().report());
    }

    @Bean
    public RedisRateLimiter aiRateLimiter(GatewayProperties p) {
        return limiter(p.rateLimits().ai());
    }

    @Bean
    public RedisRateLimiter adminRateLimiter(GatewayProperties p) {
        return limiter(p.rateLimits().admin());
    }

    private RedisRateLimiter limiter(GatewayProperties.LimitSpec spec) {
        int replenish = Math.max(1, spec.replenishRate());
        int burst = Math.max(replenish, spec.burstCapacity());
        return new RedisRateLimiter(replenish, burst, 1);
    }

    private static String resolveClientIp(ServerWebExchange exchange) {
        String forwarded = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            // Take the first non-blank IP token forwarded by the trusted edge ALB/Ingress
            String first = forwarded.split(",")[0].trim();
            if (!first.isEmpty() && first.length() <= 64) {
                return first;
            }
        }
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        return remote != null && remote.getAddress() != null ? remote.getAddress().getHostAddress() : "unknown";
    }

    private static String extractPhone(Object cachedBody, ObjectMapper objectMapper) {
        if (cachedBody instanceof String bodyStr && !bodyStr.isBlank()) {
            try {
                JsonNode node = objectMapper.readTree(bodyStr);
                for (String field : new String[]{"phone", "phoneNumber", "mobile"}) {
                    JsonNode val = node.get(field);
                    if (val != null && val.isTextual() && !val.asText().isBlank()) {
                        return val.asText().trim();
                    }
                }
            } catch (Exception ignored) {
                // Invalid JSON falls back safely to IP-based limiting without leaking content
            }
        }
        return null;
    }
}
