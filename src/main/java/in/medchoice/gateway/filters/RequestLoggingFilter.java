package in.medchoice.gateway.filters;

import in.medchoice.gateway.util.HeaderConstants;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Structured request access logging and Micrometer metrics.
 * Logs ONLY method, sanitized path, status, duration, correlationId, and route ID.
 * Never logs headers, query strings, bodies, tokens, OTPs, passwords, or PII.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 15)
public class RequestLoggingFilter implements WebFilter {
    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);

    private final MeterRegistry meterRegistry;

    public RequestLoggingFilter(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        long startNanos = System.nanoTime();
        String method = exchange.getRequest().getMethod().name();
        String sanitizedPath = HeaderConstants.sanitizePath(exchange.getRequest().getPath().value());

        return chain.filter(exchange).doFinally(signalType -> {
            long durationMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
            HttpStatusCode statusCode = exchange.getResponse().getStatusCode();
            int status = statusCode != null ? statusCode.value() : 0;
            Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
            String routeId = route != null ? route.getId() : "unmatched";
            String correlationId = String.valueOf(exchange.getAttributes()
                    .getOrDefault(HeaderConstants.CORRELATION_ID, "unknown"));

            Timer.builder("gateway.requests.duration")
                    .tag("method", method)
                    .tag("route", routeId)
                    .tag("status", String.valueOf(status))
                    .register(meterRegistry)
                    .record(Duration.ofMillis(durationMs));

            if (status == 429) {
                Counter.builder("gateway.rate_limit.rejected")
                        .tag("route", routeId)
                        .register(meterRegistry)
                        .increment();
            }
            if (status >= 400) {
                Counter.builder("gateway.requests.errors")
                        .tag("route", routeId)
                        .tag("status", String.valueOf(status))
                        .register(meterRegistry)
                        .increment();
            }

            log.info("method={} path={} status={} durationMs={} route={} correlationId={}",
                    method, sanitizedPath, status, durationMs, routeId, correlationId);
        });
    }
}
