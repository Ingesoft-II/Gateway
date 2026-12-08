package com.killerprotocol.gateway;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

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

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "gateway.rate-limit.solicitudes-general=120",
                "gateway.rate-limit.solicitudes-auth=10"
        })
@AutoConfigureWebTestClient
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class LimiteUsoTest {

    private static MockWebServer progreso;
    private static MockWebServer cuentas;
    private static RSAKey rsaKey;

    private static final AtomicInteger llamadasAuth = new AtomicInteger();
    private static final AtomicLong llamadasProgreso = new AtomicLong();
    private static final AtomicReference<RecordedRequest> ultimaPeticionProgreso = new AtomicReference<>();

    @Autowired
    private WebTestClient webTestClient;

    @BeforeAll
    static void levantarMocks() throws Exception {
        rsaKey = MockJwt.generarRsaKey();

        progreso = new MockWebServer();
        progreso.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                ultimaPeticionProgreso.set(request);
                llamadasProgreso.incrementAndGet();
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
                llamadasAuth.incrementAndGet();
                return new MockResponse()
                        .setResponseCode(200)
                        .setHeader(HttpHeaders.CONTENT_TYPE, "application/json")
                        .setBody("{\"challengeId\":\"c-1\",\"channel\":\"EMAIL\",\"expiresInSec\":300}");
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

    @Test
    void onceavaLlamadaAuthEnUnMinutoResponde429ConRetryAfter() {
        for (int i = 1; i <= 10; i++) {
            webTestClient.post().uri("/api/v1/auth/google")
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .bodyValue("{\"idToken\":\"dev:p-" + i + "@kp.test\"}")
                    .exchange()
                    .expectStatus().isOk();
        }
        assertThat(llamadasAuth.get()).isEqualTo(10);

        webTestClient.post().uri("/api/v1/auth/google")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .bodyValue("{\"idToken\":\"dev:p-11@kp.test\"}")
                .exchange()
                .expectStatus().isEqualTo(429)
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().value(HttpHeaders.RETRY_AFTER, retryAfter -> {
                    assertThat(Long.parseLong(retryAfter)).isPositive();
                })
                .expectBody()
                .jsonPath("$.status").isEqualTo(429)
                .jsonPath("$.title").isEqualTo("Demasiadas solicitudes")
                .jsonPath("$.instance").isEqualTo("/api/v1/auth/google");

        assertThat(llamadasAuth.get()).isEqualTo(10);
    }

    @Test
    void otraClaveNoSeVeAfectadaPorElLimite() {
        String tokenAgotado = MockJwt.jwt(rsaKey, "p-agotado", List.of("PLAYER"));
        String tokenIntacto = MockJwt.jwt(rsaKey, "p-intacto", List.of("PLAYER"));

        int aceptadas = 0;
        for (int i = 0; i < 120; i++) {
            int estado = webTestClient.get().uri("/api/v1/progress/me")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAgotado)
                    .exchange()
                    .returnResult(Void.class)
                    .getStatus()
                    .value();
            if (estado == 200) {
                aceptadas++;
            }
        }
        assertThat(aceptadas).isEqualTo(120);

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAgotado)
                .exchange()
                .expectStatus().isEqualTo(429)
                .expectHeader().exists(HttpHeaders.RETRY_AFTER)
                .expectBody().jsonPath("$.status").isEqualTo(429);

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenIntacto)
                .exchange()
                .expectStatus().isOk();

        assertThat(ultimaPeticionProgreso.get().getHeader("X-Player-Id")).isEqualTo("p-intacto");
    }

    @Test
    void limiteGeneralSeAplicaPorJugadorNoPorHeaderDelCliente() {
        String token = MockJwt.jwt(rsaKey, "p-unico", List.of("PLAYER"));

        for (int i = 0; i < 120; i++) {
            webTestClient.get().uri("/api/v1/progress/me")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .header("X-Player-Id", "p-otro-" + i)
                    .exchange()
                    .expectStatus().isOk();
        }

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header("X-Player-Id", "p-uno-mas")
                .exchange()
                .expectStatus().isEqualTo(429)
                .expectHeader().exists(HttpHeaders.RETRY_AFTER)
                .expectBody().jsonPath("$.status").isEqualTo(429);
    }

    @Test
    void limiteDeAuthNoComparteCubetaConElGeneral() {
        String token = MockJwt.jwt(rsaKey, "p-auth", List.of("PLAYER"));

        for (int i = 0; i < 10; i++) {
            webTestClient.post().uri("/api/v1/auth/refresh")
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .bodyValue("{\"refreshToken\":\"r-" + i + "\"}")
                    .exchange()
                    .expectStatus().isOk();
        }

        webTestClient.post().uri("/api/v1/auth/refresh")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .bodyValue("{\"refreshToken\":\"r-11\"}")
                .exchange()
                .expectStatus().isEqualTo(429);

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk();
    }
}
