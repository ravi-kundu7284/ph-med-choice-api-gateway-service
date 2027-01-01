package in.medchoice.gateway.filters;

import in.medchoice.gateway.util.HeaderConstants;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Accepts a validated client X-Correlation-Id or generates a UUID, forwards it
 * to every downstream service, echoes it in the response, and exposes it for logging.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter implements WebFilter {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String incoming = exchange.getRequest().getHeaders().getFirst(HeaderConstants.CORRELATION_ID);
        String correlationId = HeaderConstants.isValidCorrelationId(incoming)
                ? incoming
                : UUID.randomUUID().toString();

        exchange.getAttributes().put(HeaderConstants.CORRELATION_ID, correlationId);
        exchange.getResponse().getHeaders().set(HeaderConstants.CORRELATION_ID, correlationId);

        ServerHttpRequest mutated = exchange.getRequest().mutate()
                .header(HeaderConstants.CORRELATION_ID, correlationId)
                .build();

        return chain.filter(exchange.mutate().request(mutated).build())
                .contextWrite(ctx -> ctx.put(HeaderConstants.CORRELATION_ID, correlationId))
                .doOnEach(signal -> {
                    if (signal.isOnNext() || signal.isOnComplete() || signal.isOnError()) {
                        MDC.put("correlationId", correlationId);
                    }
                })
                .doFinally(signalType -> MDC.remove("correlationId"));
    }
}
