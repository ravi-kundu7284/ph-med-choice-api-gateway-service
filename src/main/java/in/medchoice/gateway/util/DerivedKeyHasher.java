package in.medchoice.gateway.util;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Produces keyed HMAC-SHA256 digests for Redis rate-limit keys so raw phone numbers,
 * IPs, or other sensitive identifiers are never stored in Redis or emitted in logs.
 */
public final class DerivedKeyHasher {
    private static final String ALGORITHM = "HmacSHA256";
    private final byte[] keyBytes;

    public DerivedKeyHasher(String pepper) {
        if (pepper == null || pepper.isBlank()) {
            throw new IllegalArgumentException("RATE_LIMIT_KEY_PEPPER must not be blank");
        }
        this.keyBytes = pepper.getBytes(StandardCharsets.UTF_8);
    }

    public String deriveKey(String namespace, String rawValue) {
        String normalized = rawValue == null ? "unknown" : rawValue.trim().toLowerCase();
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(keyBytes, ALGORITHM));
            byte[] digest = mac.doFinal((namespace + ":" + normalized).getBytes(StandardCharsets.UTF_8));
            // 16 bytes (128 bits) hex is collision-safe for rate limiting while keeping Redis keys compact
            return "rl:" + namespace + ":" + HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 rate-limit key", e);
        }
    }
}
