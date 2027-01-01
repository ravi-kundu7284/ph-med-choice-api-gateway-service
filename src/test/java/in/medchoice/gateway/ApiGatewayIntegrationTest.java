package in.medchoice.gateway;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import in.medchoice.gateway.util.HeaderConstants;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ApiGatewayIntegrationTest {

    private static final String ISSUER = "https://identity.medchoice.test";
    private static final String AUDIENCE = "medchoice-platform-test";

    private static final MockWebServer identityServer = new MockWebServer();
    private static final MockWebServer marketplaceServer = new MockWebServer();
    private static final MockWebServer reportServer = new MockWebServer();
    private static final MockWebServer aiServer = new MockWebServer();

    private static final KeyPair rsaPair = generateRsa();
    private static final KeyPair wrongRsaPair = generateRsa();

    @Autowired
    private WebTestClient webTestClient;

    static {
        try {
            identityServer.start();
            marketplaceServer.start();
            reportServer.start();
            aiServer.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("app.services.identity.uri", () -> identityServer.url("/").toString().replaceAll("/$", ""));
        registry.add("app.services.marketplace.uri", () -> marketplaceServer.url("/").toString().replaceAll("/$", ""));
        registry.add("app.services.report.uri", () -> reportServer.url("/").toString().replaceAll("/$", ""));
        registry.add("app.services.ai.uri", () -> aiServer.url("/").toString().replaceAll("/$", ""));
        registry.add("app.jwt.jwk-set-uri", () -> "");
        registry.add("app.jwt.public-key-pem", () -> toPem((RSAPublicKey) rsaPair.getPublic()));
    }

    @AfterAll
    static void shutdown() throws IOException {
        identityServer.shutdown();
        marketplaceServer.shutdown();
        reportServer.shutdown();
        aiServer.shutdown();
    }

    @BeforeEach
    void drainQueues() throws InterruptedException {
        drain(identityServer);
        drain(marketplaceServer);
        drain(reportServer);
        drain(aiServer);
    }

    private void drain(MockWebServer server) throws InterruptedException {
        while (server.takeRequest(10, TimeUnit.MILLISECONDS) != null) {
            // clear previous requests
        }
    }

    @Test
    void healthLivenessIsPublicAndUp() {
        webTestClient.get().uri("/actuator/health/liveness")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void publicOtpEndpointRoutesWithoutJwtAndForwardsCorrelationId() throws Exception {
        identityServer.enqueue(new MockResponse().setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("{\"sent\":true}"));

        webTestClient.post().uri("/api/v1/identity/auth/send-otp")
                .header(HeaderConstants.CORRELATION_ID, "corr-otp-1")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"phone\":\"+919876543210\"}")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HeaderConstants.CORRELATION_ID, "corr-otp-1")
                .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader().exists("Cache-Control");

        RecordedRequest recorded = identityServer.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(recorded);
        assertEquals("/api/v1/identity/auth/send-otp", recorded.getPath());
        assertEquals("corr-otp-1", recorded.getHeader(HeaderConstants.CORRELATION_ID));
    }

    @Test
    void protectedRoutesRejectMissingInvalidExpiredWrongIssuerAndWrongAudienceTokens() {
        // Missing token
        webTestClient.get().uri("/api/v1/orders/123")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.error.code").isEqualTo("UNAUTHORIZED");

        // Wrong signature
        String wrongSig = sign(wrongRsaPair, "u1", List.of("PATIENT"), ISSUER, AUDIENCE, 300);
        webTestClient.get().uri("/api/v1/orders/123")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongSig)
                .exchange()
                .expectStatus().isUnauthorized();

        // Expired token
        String expired = sign(rsaPair, "u1", List.of("PATIENT"), ISSUER, AUDIENCE, -120);
        webTestClient.get().uri("/api/v1/orders/123")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired)
                .exchange()
                .expectStatus().isUnauthorized();

        // Wrong issuer
        String wrongIss = sign(rsaPair, "u1", List.of("PATIENT"), "https://evil.example", AUDIENCE, 300);
        webTestClient.get().uri("/api/v1/orders/123")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongIss)
                .exchange()
                .expectStatus().isUnauthorized();

        // Wrong audience
        String wrongAud = sign(rsaPair, "u1", List.of("PATIENT"), ISSUER, "other-app", 300);
        webTestClient.get().uri("/api/v1/orders/123")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongAud)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void stripsSpoofedHeadersAndInjectsVerifiedIdentityToAllFourServices() throws Exception {
        String patientJwt = sign(rsaPair, "patient-42", List.of("PATIENT"), ISSUER, AUDIENCE, 300);
        String labAdminJwt = sign(rsaPair, "lab-admin-7", List.of("LAB_ADMIN"), ISSUER, AUDIENCE, 300);
        String collectorJwt = sign(rsaPair, "collector-9", List.of("COLLECTOR"), ISSUER, AUDIENCE, 300);

        identityServer.enqueue(new MockResponse().setResponseCode(200).setBody("{\"svc\":\"identity\"}"));
        marketplaceServer.enqueue(new MockResponse().setResponseCode(200).setBody("{\"svc\":\"marketplace\"}"));
        marketplaceServer.enqueue(new MockResponse().setResponseCode(200).setBody("{\"svc\":\"collections\"}"));
        reportServer.enqueue(new MockResponse().setResponseCode(200).setBody("{\"svc\":\"settlement\"}"));
        aiServer.enqueue(new MockResponse().setResponseCode(200).setBody("{\"svc\":\"ai\"}"));

        // 1. Identity with spoofed headers
        webTestClient.get().uri("/api/v1/identity/profile")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
                .header(HeaderConstants.USER_ID, "spoofed-admin")
                .header(HeaderConstants.USER_ROLE, "SUPER_ADMIN")
                .header(HeaderConstants.TENANT_ID, "evil-tenant")
                .exchange()
                .expectStatus().isOk();
        RecordedRequest idReq = identityServer.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("patient-42", idReq.getHeader(HeaderConstants.USER_ID));
        assertEquals("PATIENT", idReq.getHeader(HeaderConstants.USER_ROLE));
        assertEquals(null, idReq.getHeader(HeaderConstants.TENANT_ID));

        // 2. Marketplace
        webTestClient.get().uri("/api/v1/marketplace/tests")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
                .exchange()
                .expectStatus().isOk();
        assertEquals("/api/v1/marketplace/tests", marketplaceServer.takeRequest(2, TimeUnit.SECONDS).getPath());

        // 3. Collections allowed for COLLECTOR
        webTestClient.get().uri("/api/v1/collections/assigned")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + collectorJwt)
                .exchange()
                .expectStatus().isOk();
        assertEquals("/api/v1/collections/assigned", marketplaceServer.takeRequest(2, TimeUnit.SECONDS).getPath());

        // 4. Settlements allowed for LAB_ADMIN
        webTestClient.get().uri("/api/v1/settlements/batches")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + labAdminJwt)
                .exchange()
                .expectStatus().isOk();
        assertEquals("/api/v1/settlements/batches", reportServer.takeRequest(2, TimeUnit.SECONDS).getPath());

        // 5. AI service (FastAPI)
        webTestClient.post().uri("/api/v1/ai/summarize")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"reportId\":\"r1\"}")
                .exchange()
                .expectStatus().isOk();
        assertEquals("/api/v1/ai/summarize", aiServer.takeRequest(2, TimeUnit.SECONDS).getPath());
    }

    @Test
    void enforcesRoleBasedRouteRestrictions() {
        String patientJwt = sign(rsaPair, "patient-1", List.of("PATIENT"), ISSUER, AUDIENCE, 300);

        webTestClient.get().uri("/api/v1/settlements/batches")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.error.code").isEqualTo("FORBIDDEN");

        webTestClient.get().uri("/api/v1/collections/assigned")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
                .exchange()
                .expectStatus().isForbidden();

        webTestClient.get().uri("/api/v1/identity/admin/users")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void doesNotRetryNonIdempotentPaymentPostAndHandlesTimeoutWith504() throws Exception {
        String patientJwt = sign(rsaPair, "patient-pay", List.of("PATIENT"), ISSUER, AUDIENCE, 300);

        // Payment POST returning 503 must execute ONLY ONCE (no auto-retry)
        marketplaceServer.enqueue(new MockResponse().setResponseCode(503));
        webTestClient.post().uri("/api/v1/payments/charge")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"orderId\":\"o1\"}")
                .exchange()
                .expectStatus().isEqualTo(503);
        assertNotNull(marketplaceServer.takeRequest(2, TimeUnit.SECONDS));
        assertEquals(null, marketplaceServer.takeRequest(300, TimeUnit.MILLISECONDS));

        // Slow AI response triggers 504 GATEWAY_TIMEOUT before headers arrive
        aiServer.enqueue(new MockResponse().setHeadersDelay(2500, TimeUnit.MILLISECONDS).setBody("{\"slow\":true}"));
        webTestClient.get().uri("/api/v1/ai/status")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
                .exchange()
                .expectStatus().isEqualTo(504)
                .expectBody()
                .jsonPath("$.success").isEqualTo(false)
                .jsonPath("$.error.code").isEqualTo("GATEWAY_TIMEOUT");
    }

    @Test
    void rejectsMalformedPathsInternalRoutesAndUnapprovedCorsOrigins() {
        // Traversal rejected
        webTestClient.get().uri("/api/v1/marketplace/%2e%2e/secret")
                .exchange()
                .expectStatus().isBadRequest();

        // Internal fallback blocked externally
        webTestClient.get().uri("/internal/fallback/identity")
                .exchange()
                .expectStatus().isNotFound();

        // Invalid correlation ID replaced with generated UUID
        String invalidCorr = "bad header!@#$%value";
        webTestClient.get().uri("/actuator/health/liveness")
                .header(HeaderConstants.CORRELATION_ID, invalidCorr)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value(HeaderConstants.CORRELATION_ID, v -> assertNotEquals(invalidCorr, v));

        // Approved CORS origin succeeds
        webTestClient.options().uri("/api/v1/orders")
                .header(HttpHeaders.ORIGIN, "https://admin.medchoice.test")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://admin.medchoice.test");

        // Unapproved CORS origin rejected
        webTestClient.options().uri("/api/v1/orders")
                .header(HttpHeaders.ORIGIN, "https://evil.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .exchange()
                .expectStatus().isForbidden();
    }

    private static KeyPair generateRsa() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            return gen.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String toPem(RSAPublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }

    private static String sign(KeyPair pair, String subject, List<String> roles,
                               String issuer, String audience, long ttlSeconds) {
        try {
            Instant now = Instant.now();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(issuer)
                    .audience(audience)
                    .subject(subject)
                    .issueTime(Date.from(now.minusSeconds(5)))
                    .notBeforeTime(Date.from(now.minusSeconds(5)))
                    .expirationTime(Date.from(now.plusSeconds(ttlSeconds)))
                    .claim("roles", roles)
                    .build();
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
            jwt.sign(new RSASSASigner((RSAPrivateKey) pair.getPrivate()));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
