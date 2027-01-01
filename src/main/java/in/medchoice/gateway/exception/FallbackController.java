package in.medchoice.gateway.exception;

import in.medchoice.gateway.util.HeaderConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;
import java.util.concurrent.TimeoutException;

/**
 * In-process circuit-breaker fallback handler. Direct external access to /internal/**
 * is blocked by RequestValidationFilter and Spring Security.
 */
@RestController
@RequestMapping("/internal/fallback")
public class FallbackController {
    private static final Logger log = LoggerFactory.getLogger(FallbackController.class);

    @RequestMapping("/{service}")
    public Mono<ResponseEntity<GatewayErrorResponse>> fallback(@PathVariable String service,
                                                               ServerWebExchange exchange) {
        Throwable cause = exchange.getAttribute(ServerWebExchangeUtils.CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR);
        String correlationId = resolveCorrelationId(exchange);
        boolean isTimeout = isCause(cause, TimeoutException.class)
                || isCause(cause, io.netty.handler.timeout.ReadTimeoutException.class);

        HttpStatus status = isTimeout ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.SERVICE_UNAVAILABLE;
        String code = isTimeout ? "GATEWAY_TIMEOUT" : "SERVICE_UNAVAILABLE";
        String message = isTimeout
                ? "The upstream service did not respond in time"
                : "The requested service is temporarily unavailable";

        log.warn("Circuit breaker fallback triggered [serviceKey={}, status={}, correlationId={}]",
                service, status.value(), correlationId);

        return Mono.just(ResponseEntity.status(status)
                .header(HeaderConstants.CORRELATION_ID, correlationId)
                .body(GatewayErrorResponse.of(code, message, correlationId)));
    }

    private String resolveCorrelationId(ServerWebExchange exchange) {
        String existing = exchange.getAttribute(HeaderConstants.CORRELATION_ID);
        if (existing != null && !existing.isBlank()) {
            return existing;
        }
        return UUID.randomUUID().toString();
    }

    private static boolean isCause(Throwable ex, Class<? extends Throwable> type) {
        Throwable cursor = ex;
        int depth = 0;
        while (cursor != null && depth++ < 10) {
            if (type.isInstance(cursor)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
