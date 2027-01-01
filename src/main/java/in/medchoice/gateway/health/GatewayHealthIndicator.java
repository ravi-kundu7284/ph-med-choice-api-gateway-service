package in.medchoice.gateway.health;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.ReactiveHealthIndicator;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.Map;

@Component("gateway")
public class GatewayHealthIndicator implements ReactiveHealthIndicator {
    private final CircuitBreakerRegistry circuitBreakerRegistry;

    public GatewayHealthIndicator(CircuitBreakerRegistry circuitBreakerRegistry) {
        this.circuitBreakerRegistry = circuitBreakerRegistry;
    }

    @Override
    public Mono<Health> health() {
        return Mono.fromSupplier(() -> {
            Map<String, String> breakers = new LinkedHashMap<>();
            boolean anyOpen = false;
            for (var cb : circuitBreakerRegistry.getAllCircuitBreakers()) {
                String state = cb.getState().name();
                breakers.put(cb.getName(), state);
                if ("OPEN".equals(state)) {
                    anyOpen = true;
                }
            }
            Health.Builder builder = Health.up()
                    .withDetail("gateway", "operational")
                    .withDetail("degraded", anyOpen)
                    .withDetail("circuitBreakers", breakers);
            return builder.build();
        });
    }
}
