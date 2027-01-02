package in.medchoice.gateway.security;

import in.medchoice.gateway.util.HeaderConstants;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Removes ALL untrusted client-supplied identity headers and forwards ONLY
 * cryptographically verified claims extracted from the validated JWT.
 * Uses a writable HttpHeaders copy via ServerHttpRequestDecorator to avoid
 * UnsupportedOperationException on ReadOnlyHttpHeaders in reactive pipelines.
 */
@Component
public class IdentityHeaderSanitizerFilter implements GlobalFilter, Ordered {

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 20;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return exchange.getPrincipal()
                .filter(JwtAuthenticationToken.class::isInstance)
                .cast(JwtAuthenticationToken.class)
                .map(JwtAuthenticationToken::getToken)
                .map(jwt -> sanitizeAndInject(exchange, jwt))
                .defaultIfEmpty(stripUntrustedOnly(exchange))
                .flatMap(chain::filter);
    }

    private ServerWebExchange stripUntrustedOnly(ServerWebExchange exchange) {
        HttpHeaders sanitized = new HttpHeaders();
        sanitized.putAll(exchange.getRequest().getHeaders());
        HeaderConstants.UNTRUSTED_CLIENT_IDENTITY_HEADERS.forEach(sanitized::remove);
        sanitized.remove(HttpHeaders.ORIGIN);
        return wrap(exchange, sanitized);
    }

    private ServerWebExchange sanitizeAndInject(ServerWebExchange exchange, Jwt jwt) {
        List<String> roles = JwtRoleConverter.extractRoleNames(jwt);
        HttpHeaders sanitized = new HttpHeaders();
        sanitized.putAll(exchange.getRequest().getHeaders());
        HeaderConstants.UNTRUSTED_CLIENT_IDENTITY_HEADERS.forEach(sanitized::remove);
        sanitized.remove(HttpHeaders.ORIGIN);

        if (jwt.getSubject() != null && !jwt.getSubject().isBlank()) {
            sanitized.set(HeaderConstants.USER_ID, jwt.getSubject());
        }
        if (!roles.isEmpty()) {
            sanitized.set(HeaderConstants.USER_ROLE, roles.getFirst());
            sanitized.set(HeaderConstants.USER_ROLES, String.join(",", roles));
        }
        String partnerId = jwt.getClaimAsString("partner_id");
        if (partnerId != null && !partnerId.isBlank()) {
            sanitized.set(HeaderConstants.PARTNER_ID, partnerId);
        }
        String labId = jwt.getClaimAsString("lab_id");
        if (labId != null && !labId.isBlank()) {
            sanitized.set(HeaderConstants.LAB_ID, labId);
        }
        sanitized.set(HeaderConstants.AUTH_SOURCE, "medchoice-api-gateway");
        return wrap(exchange, sanitized);
    }

    private ServerWebExchange wrap(ServerWebExchange exchange, HttpHeaders writableHeaders) {
        ServerHttpRequest decorated = new ServerHttpRequestDecorator(exchange.getRequest()) {
            @Override
            public HttpHeaders getHeaders() {
                return writableHeaders;
            }
        };
        return exchange.mutate().request(decorated).build();
    }
}
