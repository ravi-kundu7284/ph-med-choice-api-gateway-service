package in.medchoice.gateway;

import in.medchoice.gateway.config.CorsConfig;
import in.medchoice.gateway.config.GatewayProperties;
import in.medchoice.gateway.security.JwtRoleConverter;
import in.medchoice.gateway.util.DerivedKeyHasher;
import in.medchoice.gateway.util.HeaderConstants;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GatewayUnitTest {

    @Test
    void jwtRoleConverterExtractsOnlyApprovedRoles() {
        Instant now = Instant.now();
        Jwt jwt = new Jwt("tok", now, now.plusSeconds(60),
                Map.of("alg", "RS256"),
                Map.of("sub", "user-1",
                        "roles", List.of("PATIENT", "ROLE_LAB_ADMIN", "UNKNOWN_ROLE"),
                        "realm_access", Map.of("roles", List.of("collector"))));
        List<String> roles = JwtRoleConverter.extractRoleNames(jwt);
        assertEquals(List.of("PATIENT", "LAB_ADMIN", "COLLECTOR"), roles);
    }

    @Test
    void derivedKeyHasherNeverExposesRawPhoneOrIp() {
        DerivedKeyHasher hasher = new DerivedKeyHasher("super-secret-test-pepper-value-12345");
        String phone = "+919876543210";
        String key1 = hasher.deriveKey("otp", phone + "|10.0.0.1");
        String key2 = hasher.deriveKey("otp", phone + "|10.0.0.1");
        String key3 = hasher.deriveKey("otp", "+919876543211|10.0.0.1");

        assertEquals(key1, key2);
        assertNotEquals(key1, key3);
        assertFalse(key1.contains("9876543210"));
        assertFalse(key1.contains("10.0.0.1"));
        assertTrue(key1.startsWith("rl:otp:"));
        assertThrows(IllegalArgumentException.class, () -> new DerivedKeyHasher("   "));
    }

    @Test
    void headerSanitizationRedactsUuidsPhonesAndRejectsBadCorrelationIds() {
        String raw = "/api/v1/reports/550e8400-e29b-41d4-a716-446655440000/phone/+919876543210";
        String sanitized = HeaderConstants.sanitizePath(raw);
        assertEquals("/api/v1/reports/{uuid}/phone/{redacted}", sanitized);

        assertTrue(HeaderConstants.isValidCorrelationId("abc-123_XYZ:01"));
        assertFalse(HeaderConstants.isValidCorrelationId("bad\r\nheader"));
        assertFalse(HeaderConstants.isValidCorrelationId("a".repeat(80)));
    }

    @Test
    void corsRejectsWildcardOriginWhenCredentialsEnabled() {
        GatewayProperties props = new GatewayProperties(
                null, null,
                new GatewayProperties.Cors(List.of("*"), true),
                null, null,
                new GatewayProperties.Timeouts(Duration.ofSeconds(1), Duration.ofSeconds(2))
        );
        CorsConfig corsConfig = new CorsConfig();
        assertThrows(IllegalStateException.class, () -> corsConfig.corsConfigurationSource(props));
    }
}
