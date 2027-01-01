package in.medchoice.gateway;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies distributed Redis-backed rate limiting returns HTTP 429 when burst
 * capacity is exceeded. Automatically skipped when Docker is unavailable locally.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RedisRateLimiterIntegrationTest {

    @Container
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7.2-alpine")
            .withExposedPorts(6379);

    private static final MockWebServer identityServer = new MockWebServer();

    @Autowired
    private WebTestClient webTestClient;

    static {
        try {
            identityServer.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        var gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        RSAPublicKey pub = (RSAPublicKey) gen.generateKeyPair().getPublic();
        String pem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(pub.getEncoded())
                + "\n-----END PUBLIC KEY-----";

        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("app.services.identity.uri", () -> identityServer.url("/").toString().replaceAll("/$", ""));
        registry.add("app.jwt.jwk-set-uri", () -> "");
        registry.add("app.jwt.public-key-pem", () -> pem);
        registry.add("app.rate-limits.enabled", () -> true);
        registry.add("app.rate-limits.key-pepper", () -> "redis-test-pepper-value-at-least-32-chars");
        registry.add("app.rate-limits.otp-send.replenish-rate", () -> 1);
        registry.add("app.rate-limits.otp-send.burst-capacity", () -> 2);
    }

    @AfterAll
    static void teardown() throws IOException {
        identityServer.shutdown();
    }

    @Test
    void exceedsOtpBurstLimitAndReturns429() {
        for (int i = 0; i < 6; i++) {
            identityServer.enqueue(new MockResponse().setResponseCode(200).setBody("{\"sent\":true}"));
        }

        boolean saw429 = false;
        for (int i = 0; i < 6; i++) {
            int status = webTestClient.post().uri("/api/v1/identity/auth/send-otp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{\"phone\":\"+919876543210\"}")
                    .exchange()
                    .returnResult(String.class)
                    .getStatus()
                    .value();
            if (status == 429) {
                saw429 = true;
                break;
            }
        }
        assertTrue(saw429, "Expected HTTP 429 when OTP burst limit is exceeded");
    }
}
