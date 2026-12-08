package com.killerprotocol.gateway;

import java.util.List;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class IdentidadHeadersTest {

    private static MockWebServer progreso;
    private static MockWebServer cuentas;
    private static RSAKey rsaKey;

    private static final AtomicReference<RecordedRequest> ultimaPeticionProgreso = new AtomicReference<>();
    private static final AtomicReference<RecordedRequest> ultimaPeticionCuentas = new AtomicReference<>();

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
                ultimaPeticionCuentas.set(request);
                if ("/.well-known/jwks.json".equals(request.getPath())) {
                    return new MockResponse()
                            .setResponseCode(200)
                            .setHeader(HttpHeaders.CONTENT_TYPE, "application/json")
                            .setBody(MockJwt.jwksJson(rsaKey));
                }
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
    void identidadFalsificadaPorClienteEsSobrescritaPorLaDelJwt() {
        ultimaPeticionProgreso.set(null);
        String tokenValido = MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER"));

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenValido)
                .header("X-Player-Id", "p-falso-malicioso")
                .exchange()
                .expectStatus().isOk();

        RecordedRequest request = ultimaPeticionProgreso.get();
        String playerIdRecibido = request.getHeader("X-Player-Id");

        assertThat(playerIdRecibido).isEqualTo("p-1");
        assertThat(playerIdRecibido).isNotEqualTo("p-falso-malicioso");
    }

    @Test
    void gatewayEliminaHeadersSensiblesDelCliente() {
        ultimaPeticionProgreso.set(null);
        String tokenValido = MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER", "MODERATOR"));

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenValido)
                .header("X-Player-Roles", "ROLE_FALSO")
                .header("X-Internal-Token", "secreto-falso")
                .exchange()
                .expectStatus().isOk();

        RecordedRequest request = ultimaPeticionProgreso.get();

        assertThat(request.getHeader("X-Player-Roles")).isEqualTo("PLAYER,MODERATOR");
        assertThat(request.getHeader("X-Internal-Token")).isNull();
    }

    @Test
    void gatewayInyectaRolesDelJwtEnRutasProtegidas() {
        ultimaPeticionProgreso.set(null);
        String tokenValido = MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER", "MODERATOR"));

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenValido)
                .exchange()
                .expectStatus().isOk();

        RecordedRequest request = ultimaPeticionProgreso.get();
        assertThat(request.getHeader("X-Player-Roles")).isEqualTo("PLAYER,MODERATOR");
    }

    @Test
    void rutaPublicaPasaSinJwtYLlegaSinPlayerId() {
        ultimaPeticionCuentas.set(null);

        webTestClient.post().uri("/api/v1/auth/google")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .bodyValue("{\"idToken\":\"dev:p-1@kp.test\"}")
                .exchange()
                .expectStatus().isOk();

        RecordedRequest request = ultimaPeticionCuentas.get();

        assertThat(request.getHeader("X-Player-Id")).isNull();
        assertThat(request.getHeader("X-Player-Roles")).isNull();
    }

    @Test
    void requestIdFilterRespetaXRequestIdDelCliente() {
        String requestIdCliente = "req-test-123";

        webTestClient.get().uri("/api/v1/progress/me")
                .header("X-Request-Id", requestIdCliente)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER")))
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value("X-Request-Id", id -> assertThat(id).isEqualTo(requestIdCliente));
    }

    @Test
    void requestIdFilterGeneraXRequestIdSiNoLlega() {
        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER")))
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value("X-Request-Id", id -> {
                    assertThat(id).isNotNull().isNotBlank();
                    assertThat(id).hasSizeGreaterThan(10);
                });
    }

    @Test
    void requestIdFilterRechazaXRequestIdInvalido() {
        String requestIdInvalido = "a".repeat(100);

        webTestClient.get().uri("/api/v1/progress/me")
                .header("X-Request-Id", requestIdInvalido)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER")))
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value("X-Request-Id", id -> {
                    assertThat(id).isNotEqualTo(requestIdInvalido);
                    assertThat(id).isNotBlank();
                });
    }
}