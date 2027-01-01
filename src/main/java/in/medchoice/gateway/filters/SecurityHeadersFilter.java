package in.medchoice.gateway.filters;

import in.medchoice.gateway.security.PublicEndpointConfig;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Adds hardening HTTP security headers to all gateway responses and enforces
 * Cache-Control: no-store on authentication, payment, report, settlement, and AI routes.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class SecurityHeadersFilter implements WebFilter {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        HttpHeaders headers = exchange.getResponse().getHeaders();

        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Referrer-Policy", "strict-origin-when-cross-origin");
        headers.set("X-Frame-Options", "DENY");
        headers.set("Permissions-Policy", "geolocation=(), microphone=(), camera=()");
        if (!path.startsWith("/swagger-ui") && !path.startsWith("/webjars/")) {
            headers.set("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
        }
        if (requiresNoStore(path)) {
            headers.set("Cache-Control", "no-store, no-cache, must-revalidate, private");
            headers.set("Pragma", "no-cache");
        }
        return chain.filter(exchange);
    }

    private boolean requiresNoStore(String path) {
        for (String prefix : PublicEndpointConfig.NO_STORE_PATH_PREFIXES) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
