package in.medchoice.gateway.exception;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.medchoice.gateway.util.HeaderConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

/**
 * Centralized reactive error handler ensuring standardized JSON responses without
 * leaking internal service names, stack traces, or exception messages.
 */
@Component
@Order(-2)
public class GlobalErrorWebExceptionHandler implements ErrorWebExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalErrorWebExceptionHandler.class);

    private final ObjectMapper objectMapper;

    public GlobalErrorWebExceptionHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        ServerHttpResponse response = exchange.getResponse();
        if (response.isCommitted()) {
            return Mono.error(ex);
        }

        String correlationId = resolveCorrelationId(exchange);
        HttpStatus status = mapStatus(ex);
        String code = mapCode(status);
        String safeMessage = mapSafeMessage(status);

        if (status.is5xxServerError()) {
            log.error("Gateway error [status={}, code={}, correlationId={}, path={}]",
                    status.value(), code, correlationId,
                    HeaderConstants.sanitizePath(exchange.getRequest().getPath().value()), ex);
        } else {
            log.warn("Gateway client error [status={}, code={}, correlationId={}, path={}]",
                    status.value(), code, correlationId,
                    HeaderConstants.sanitizePath(exchange.getRequest().getPath().value()));
        }

        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getHeaders().set(HeaderConstants.CORRELATION_ID, correlationId);
        if (status == HttpStatus.TOO_MANY_REQUESTS) {
            response.getHeaders().set("Retry-After", "1");
        }

        byte[] bytes = serialize(GatewayErrorResponse.of(code, safeMessage, correlationId));
        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }

    private HttpStatus mapStatus(Throwable ex) {
        if (ex instanceof AuthenticationException) {
            return HttpStatus.UNAUTHORIZED;
        }
        if (ex instanceof AccessDeniedException) {
            return HttpStatus.FORBIDDEN;
        }
        if (ex instanceof TimeoutException || isCause(ex, TimeoutException.class)
                || isCause(ex, io.netty.handler.timeout.ReadTimeoutException.class)) {
            return HttpStatus.GATEWAY_TIMEOUT;
        }
        if (ex instanceof ConnectException || isCause(ex, ConnectException.class)
                || isCause(ex, io.github.resilience4j.circuitbreaker.CallNotPermittedException.class)) {
            return HttpStatus.SERVICE_UNAVAILABLE;
        }
        if (ex instanceof ResponseStatusException rse) {
            HttpStatusCode sc = rse.getStatusCode();
            HttpStatus resolved = HttpStatus.resolve(sc.value());
            return resolved != null ? resolved : HttpStatus.BAD_GATEWAY;
        }
        return HttpStatus.BAD_GATEWAY;
    }

    private String mapCode(HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST -> "BAD_REQUEST";
            case UNAUTHORIZED -> "UNAUTHORIZED";
            case FORBIDDEN -> "FORBIDDEN";
            case NOT_FOUND -> "NOT_FOUND";
            case CONFLICT -> "CONFLICT";
            case UNPROCESSABLE_ENTITY -> "VALIDATION_FAILED";
            case TOO_MANY_REQUESTS -> "RATE_LIMIT_EXCEEDED";
            case BAD_GATEWAY -> "BAD_GATEWAY";
            case SERVICE_UNAVAILABLE -> "SERVICE_UNAVAILABLE";
            case GATEWAY_TIMEOUT -> "GATEWAY_TIMEOUT";
            default -> status.is5xxServerError() ? "SERVICE_UNAVAILABLE" : "BAD_REQUEST";
        };
    }

    private String mapSafeMessage(HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST -> "The request is malformed or contains invalid parameters";
            case UNAUTHORIZED -> "Authentication is required or the token is invalid";
            case FORBIDDEN -> "You do not have permission to access this resource";
            case NOT_FOUND -> "The requested resource was not found";
            case CONFLICT -> "The request conflicts with the current state of the resource";
            case UNPROCESSABLE_ENTITY -> "The request payload failed validation";
            case TOO_MANY_REQUESTS -> "Too many requests. Please slow down and try again";
            case BAD_GATEWAY -> "An upstream error occurred while processing the request";
            case SERVICE_UNAVAILABLE -> "The requested service is temporarily unavailable";
            case GATEWAY_TIMEOUT -> "The upstream service did not respond in time";
            default -> "The request could not be processed";
        };
    }

    private String resolveCorrelationId(ServerWebExchange exchange) {
        String existing = exchange.getAttribute(HeaderConstants.CORRELATION_ID);
        if (existing != null && !existing.isBlank()) {
            return existing;
        }
        String header = exchange.getRequest().getHeaders().getFirst(HeaderConstants.CORRELATION_ID);
        if (HeaderConstants.isValidCorrelationId(header)) {
            return header;
        }
        return UUID.randomUUID().toString();
    }

    private byte[] serialize(GatewayErrorResponse body) {
        try {
            return objectMapper.writeValueAsBytes(body);
        } catch (Exception e) {
            return ("{\"success\":false,\"error\":{\"code\":\"SERVICE_UNAVAILABLE\","
                    + "\"message\":\"The requested service is temporarily unavailable\",\"correlationId\":\""
                    + body.error().correlationId() + "\"},\"timestamp\":\"" + body.timestamp() + "\"}")
                    .getBytes(StandardCharsets.UTF_8);
        }
    }

    private boolean isCause(Throwable ex, Class<? extends Throwable> type) {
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
