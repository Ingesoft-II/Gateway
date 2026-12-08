package com.killerprotocol.gateway;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import com.killerprotocol.gateway.support.MockJwt;
import com.nimbusds.jose.jwk.RSAKey;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "gateway.rate-limit.enabled=false",
                "gateway.resiliencia.timeout=2s",
                "gateway.resiliencia.sliding-window-size=3",
                "gateway.resiliencia.minimum-number-of-calls=3",
                "gateway.resiliencia.failure-rate-threshold=50",
                "gateway.resiliencia.wait-duration-in-open-state=60s",
                "spring.cloud.circuitbreaker.resilience4j.disable-time-limiter=true"
        })
@AutoConfigureWebTestClient
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ResilienciaTest {

    private static MockWebServer progreso;
    private static MockWebServer cuentas;
    private static RSAKey rsaKey;

    private static final AtomicBoolean destinoLento = new AtomicBoolean();

    @Autowired
    private WebTestClient webTestClient;

    @BeforeAll
    static void levantarMocks() throws Exception {
        rsaKey = MockJwt.generarRsaKey();

        progreso = new MockWebServer();
        progreso.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                if (destinoLento.get()) {
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return new MockResponse()
                        .setResponseCode(200)
                        .setHeader(HttpHeaders.CONTENT_TYPE, "application/json")
                        .setBody("{\"playerId\":\"p-1\",\"rating\":1000}");
            }
        });
        progreso.start();

        cuentas = new MockWebServer();
        cuentas.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                if ("/.well-known/jwks.json".equals(request.getPath())) {
                    return new MockResponse()
                            .setResponseCode(200)
                            .setHeader(HttpHeaders.CONTENT_TYPE, "application/json")
                            .setBody(MockJwt.jwksJson(rsaKey));
                }
                return new MockResponse()
                        .setResponseCode(200)
                        .setHeader(HttpHeaders.CONTENT_TYPE, "application/json")
                        .setBody("{\"challengeId\":\"c-1\"}");
            }
        });
        cuentas.start();
    }

    @AfterAll
    static void apagarMocks() throws Exception {
        progreso.shutdown();
        cuentas.shutdown();
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("JWKS_URI", () -> cuentas.url("/.well-known/jwks.json").toString());
        registry.add("PROGRESO_URI", () -> "http://localhost:" + progreso.getPort());
        registry.add("CUENTAS_URI", () -> "http://localhost:" + cuentas.getPort());
    }

    private String token() {
        return MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER"));
    }

    @Test
    void destinoLentoResponde504ProblemJson() {
        destinoLento.set(true);
        try {
            webTestClient.get().uri("/api/v1/progress/me")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token())
                    .exchange()
                    .expectStatus().isEqualTo(504)
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                    .expectBody()
                    .jsonPath("$.status").isEqualTo(504)
                    .jsonPath("$.title").isEqualTo("Tiempo de espera agotado");
        } finally {
            destinoLento.set(false);
        }
    }

    @Test
    void destinoCaidoResponde503ProblemJson() throws Exception {
        progreso.shutdown();

        for (int i = 0; i < 3; i++) {
            webTestClient.get().uri("/api/v1/progress/me")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token())
                    .exchange()
                    .returnResult(Void.class)
                    .getStatus();
        }

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token())
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(503)
                .jsonPath("$.title").isEqualTo("Servicio no disponible");
    }
}