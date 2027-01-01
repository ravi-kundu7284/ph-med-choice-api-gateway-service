package in.medchoice.gateway.util;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

public final class HeaderConstants {
    private HeaderConstants() {}

    public static final String CORRELATION_ID = "X-Correlation-Id";
    public static final String USER_ID = "X-User-Id";
    public static final String USER_ROLE = "X-Role";
    public static final String USER_ROLES = "X-Roles";
    public static final String PARTNER_ID = "X-Partner-Id";
    public static final String LAB_ID = "X-Lab-Id";
    public static final String TENANT_ID = "X-Tenant-Id";
    public static final String AUTH_SOURCE = "X-Auth-Source";
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    public static final String FORWARDED_USER = "X-Forwarded-User";
    public static final String FORWARDED_ROLE = "X-Forwarded-Role";

    /**
     * All identity/privilege headers that must NEVER be accepted from external clients.
     */
    public static final List<String> UNTRUSTED_CLIENT_IDENTITY_HEADERS = List.of(
            USER_ID,
            USER_ROLE,
            USER_ROLES,
            PARTNER_ID,
            LAB_ID,
            TENANT_ID,
            AUTH_SOURCE,
            FORWARDED_USER,
            FORWARDED_ROLE,
            "X-User-Email",
            "X-Auth-Scope",
            "X-Original-User",
            "X-Consumer-Id",
            "X-Consumer-Username"
    );

    public static final Set<String> SENSITIVE_HEADERS = Set.of(
            "authorization", "proxy-authorization", "cookie", "set-cookie", "x-api-key"
    );

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern PHONE_PATTERN = Pattern.compile("\\+?\\d{8,15}");
    private static final Pattern SAFE_CORRELATION_ID = Pattern.compile("[A-Za-z0-9._:-]{1,64}");

    public static boolean isValidCorrelationId(String value) {
        return value != null && SAFE_CORRELATION_ID.matcher(value).matches();
    }

    /**
     * Sanitizes request paths for logging by masking UUIDs and phone-like segments.
     */
    public static String sanitizePath(String path) {
        if (path == null || path.isBlank()) {
            return "/";
        }
        String sanitized = UUID_PATTERN.matcher(path).replaceAll("{uuid}");
        sanitized = PHONE_PATTERN.matcher(sanitized).replaceAll("{redacted}");
        return sanitized.length() > 200 ? sanitized.substring(0, 200) : sanitized;
    }
}
