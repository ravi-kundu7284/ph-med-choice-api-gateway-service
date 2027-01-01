package in.medchoice.gateway.config;

import in.medchoice.gateway.util.HeaderConstants;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
public class CorsConfig {

    @Bean
    public CorsConfigurationSource corsConfigurationSource(GatewayProperties properties) {
        GatewayProperties.Cors corsProps = properties.cors();
        List<String> origins = corsProps.allowedOrigins() == null ? List.of()
                : corsProps.allowedOrigins().stream()
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .toList();

        if (corsProps.allowCredentials() && origins.stream().anyMatch("*"::equals)) {
            throw new IllegalStateException(
                    "Invalid CORS configuration: wildcard origin '*' is forbidden when allowCredentials=true");
        }

        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(origins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of(
                "Authorization",
                "Content-Type",
                "Accept",
                HeaderConstants.CORRELATION_ID,
                HeaderConstants.IDEMPOTENCY_KEY
        ));
        config.setExposedHeaders(List.of(
                HeaderConstants.CORRELATION_ID,
                "Retry-After",
                "X-RateLimit-Remaining"
        ));
        config.setAllowCredentials(corsProps.allowCredentials());
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
