package in.medchoice.gateway.exception;

import java.time.Instant;

public record GatewayErrorResponse(boolean success, ErrorDetail error, Instant timestamp) {
    public record ErrorDetail(String code, String message, String correlationId) {}

    public static GatewayErrorResponse of(String code, String message, String correlationId) {
        return new GatewayErrorResponse(false, new ErrorDetail(code, message, correlationId), Instant.now());
    }
}
