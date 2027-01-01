package in.medchoice.gateway.filters;

import in.medchoice.gateway.exception.GatewayErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.medchoice.gateway.util.HeaderConstants;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Rejects malformed, suspicious, or internal-only requests at the gateway edge
 * before they enter security routing or reach any downstream microservice.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class RequestValidationFilter implements WebFilter {
    private static final int MAX_PATH_LENGTH = 2048;
    private static final int MAX_HEADER_COUNT = 100;

    private final ObjectMapper objectMapper;

    public RequestValidationFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String rawPath = request.getURI().getRawPath();
        String path = request.getPath().value();
        String lowerRaw = rawPath == null ? "" : rawPath.toLowerCase(Locale.ROOT);

        if (path.length() > MAX_PATH_LENGTH
                || lowerRaw.contains("..")
                || lowerRaw.contains("%2e%2e")
                || lowerRaw.contains("%00")
                || lowerRaw.contains("\\")) {
            return writeError(exchange, HttpStatus.BAD_REQUEST, "BAD_REQUEST",
                    "The request path is malformed or contains disallowed characters");
        }
        if (request.getHeaders().size() > MAX_HEADER_COUNT) {
            return writeError(exchange, HttpStatus.BAD_REQUEST, "BAD_REQUEST",
                    "The request contains too many headers");
        }
        // Block external access to internal gateway endpoints (e.g. circuit-breaker fallbacks)
        if (path.startsWith("/internal/")) {
            return writeError(exchange, HttpStatus.NOT_FOUND, "NOT_FOUND",
                    "The requested resource was not found");
        }
        return chain.filter(exchange);
    }

    private Mono<Void> writeError(ServerWebExchange exchange, HttpStatus status, String code, String message) {
        ServerHttpResponse response = exchange.getResponse();
        String correlationId = String.valueOf(exchange.getAttributes()
                .getOrDefault(HeaderConstants.CORRELATION_ID, "unknown"));
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getHeaders().set(HeaderConstants.CORRELATION_ID, correlationId);
        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(GatewayErrorResponse.of(code, message, correlationId));
        } catch (Exception e) {
            bytes = ("{\"success\":false,\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message
                    + "\",\"correlationId\":\"" + correlationId + "\"}}").getBytes(StandardCharsets.UTF_8);
        }
        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }
}
