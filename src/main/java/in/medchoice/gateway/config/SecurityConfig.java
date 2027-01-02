package in.medchoice.gateway.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.medchoice.gateway.exception.GatewayErrorResponse;
import in.medchoice.gateway.security.JwtRoleConverter;
import in.medchoice.gateway.security.PublicEndpointConfig;
import in.medchoice.gateway.util.HeaderConstants;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableReactiveMethodSecurity;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Configuration
@EnableWebFluxSecurity
@EnableReactiveMethodSecurity
public class SecurityConfig {

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http,
                                                         ReactiveJwtDecoder jwtDecoder,
                                                         GatewayProperties properties,
                                                         ObjectMapper objectMapper) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .cors(Customizer.withDefaults())
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((exchange, e) -> writeJsonError(
                                exchange, objectMapper, HttpStatus.UNAUTHORIZED,
                                "UNAUTHORIZED", "Authentication is required or the token is invalid"))
                        .accessDeniedHandler((exchange, e) -> writeJsonError(
                                exchange, objectMapper, HttpStatus.FORBIDDEN,
                                "FORBIDDEN", "You do not have permission to access this resource")))
                .authorizeExchange(auth -> {
                    auth.pathMatchers("/internal/**").denyAll();
                    auth.pathMatchers(HttpMethod.OPTIONS, "/**").permitAll();

                    PublicEndpointConfig.PUBLIC_POST_PATHS
                            .forEach(p -> auth.pathMatchers(HttpMethod.POST, p).permitAll());
                    PublicEndpointConfig.PUBLIC_GET_PATHS
                            .forEach(p -> auth.pathMatchers(HttpMethod.GET, p).permitAll());

                    if (properties.openApi().publicAccess()) {
                        PublicEndpointConfig.SWAGGER_PATHS.forEach(p -> auth.pathMatchers(p).permitAll());
                    } else {
                        PublicEndpointConfig.SWAGGER_PATHS
                                .forEach(p -> auth.pathMatchers(p).hasAnyRole("ADMIN", "SUPER_ADMIN"));
                    }

                    auth.pathMatchers("/actuator/**").hasAnyRole("ADMIN", "SUPER_ADMIN");

                    // Coarse role-based route restrictions (fine-grained ownership stays in backend services)
                    auth.pathMatchers(
                            "/api/v1/identity/admin/**",
                            "/api/v1/marketplace/admin/**",
                            "/api/v1/ai/admin/**"
                    ).hasAnyRole("ADMIN", "SUPER_ADMIN");

                    auth.pathMatchers("/api/v1/settlements/**")
                            .hasAnyRole("ADMIN", "SUPER_ADMIN", "FINANCE_OPS", "LAB_ADMIN", "PARTNER");

                    auth.pathMatchers("/api/v1/collections/**")
                            .hasAnyRole("COLLECTOR", "LAB_ADMIN", "LAB_STAFF", "SUPPORT_AGENT", "ADMIN", "SUPER_ADMIN");

                    auth.pathMatchers("/api/v1/reports/**")
                            .hasAnyRole("PATIENT", "CUSTOMER", "PARTNER", "FINANCE_OPS", "COLLECTOR", "LAB_ADMIN", "LAB_STAFF", "SUPPORT_AGENT", "ADMIN", "SUPER_ADMIN");

                    auth.anyExchange().authenticated();
                })
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint((exchange, e) -> writeJsonError(
                                exchange, objectMapper, HttpStatus.UNAUTHORIZED,
                                "UNAUTHORIZED", "Authentication is required or the token is invalid"))
                        .jwt(jwt -> jwt
                                .jwtDecoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtAuthenticationConverter())))
                .build();
    }

    @Bean
    public ReactiveJwtAuthenticationConverter jwtAuthenticationConverter() {
        ReactiveJwtAuthenticationConverter converter = new ReactiveJwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new JwtRoleConverter());
        return converter;
    }

    private static Mono<Void> writeJsonError(ServerWebExchange exchange, ObjectMapper objectMapper,
                                             HttpStatus status, String code, String message) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.empty();
        }
        String correlationId = String.valueOf(exchange.getAttributes()
                .getOrDefault(HeaderConstants.CORRELATION_ID, UUID.randomUUID().toString()));
        exchange.getResponse().setStatusCode(status);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        exchange.getResponse().getHeaders().set(HeaderConstants.CORRELATION_ID, correlationId);
        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(GatewayErrorResponse.of(code, message, correlationId));
        } catch (Exception e) {
            bytes = ("{\"success\":false,\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message
                    + "\",\"correlationId\":\"" + correlationId + "\"}}").getBytes(StandardCharsets.UTF_8);
        }
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(bytes);
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }
}
