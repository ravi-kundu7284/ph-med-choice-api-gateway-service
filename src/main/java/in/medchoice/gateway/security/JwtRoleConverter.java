package in.medchoice.gateway.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Extracts approved MedChoice roles from JWT claims (supports "roles", "role",
 * and "realm_access.roles") and maps them to Spring Security ROLE_* authorities.
 */
public class JwtRoleConverter implements Converter<Jwt, Flux<GrantedAuthority>> {
    public static final Set<String> APPROVED_ROLES = Set.of(
            "PATIENT",
            "CUSTOMER",
            "PARTNER",
            "FINANCE_OPS",
            "COLLECTOR",
            "LAB_ADMIN",
            "LAB_STAFF",
            "SUPPORT_AGENT",
            "ADMIN",
            "SUPER_ADMIN"
    );

    @Override
    public Flux<GrantedAuthority> convert(Jwt jwt) {
        return Flux.fromIterable(extractAuthorities(jwt));
    }

    public static List<String> extractRoleNames(Jwt jwt) {
        Set<String> result = new LinkedHashSet<>();
        Object rolesClaim = jwt.getClaims().get("roles");
        if (rolesClaim instanceof Collection<?> collection) {
            for (Object item : collection) {
                addIfApproved(result, item);
            }
        }
        String singleRole = jwt.getClaimAsString("role");
        if (singleRole != null) {
            addIfApproved(result, singleRole);
        }
        Object realmAccess = jwt.getClaims().get("realm_access");
        if (realmAccess instanceof Map<?, ?> map && map.get("roles") instanceof Collection<?> realmRoles) {
            for (Object item : realmRoles) {
                addIfApproved(result, item);
            }
        }
        return new ArrayList<>(result);
    }

    public static List<GrantedAuthority> extractAuthorities(Jwt jwt) {
        return extractRoleNames(jwt).stream()
                .map(r -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + r))
                .toList();
    }

    private static void addIfApproved(Set<String> target, Object raw) {
        if (raw == null) return;
        String normalized = raw.toString().trim().toUpperCase(Locale.ROOT);
        if (normalized.startsWith("ROLE_")) {
            normalized = normalized.substring(5);
        }
        if (APPROVED_ROLES.contains(normalized)) {
            target.add(normalized);
        }
    }
}
