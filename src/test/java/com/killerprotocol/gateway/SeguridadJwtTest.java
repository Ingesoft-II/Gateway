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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class SeguridadJwtTest {

    private static MockWebServer cuentas;
    private static RSAKey rsaKey;

    @Autowired
    private WebTestClient webTestClient;

    @BeforeAll
    static void levantarMockCuentas() throws Exception {
        rsaKey = MockJwt.generarRsaKey();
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
                return new MockResponse().setResponseCode(204);
            }
        });
        cuentas.start();
    }

    @AfterAll
    static void apagarMockCuentas() throws Exception {
        cuentas.shutdown();
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("JWKS_URI", () -> cuentas.url("/.well-known/jwks.json").toString());
        registry.add("CUENTAS_URI", () -> "http://localhost:" + cuentas.getPort());
    }

    @Test
    void sinTokenEnRutaProtegidaResponde401ProblemJson() {
        webTestClient.get().uri("/api/v1/progress/me")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().doesNotExist(HttpHeaders.WWW_AUTHENTICATE)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401)
                .jsonPath("$.title").isEqualTo("No autenticado")
                .jsonPath("$.instance").isEqualTo("/api/v1/progress/me");
    }

    @Test
    void tokenInvalidoEnRutaProtegidaResponde401ProblemJson() {
        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer no-es-un-jwt")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().doesNotExist(HttpHeaders.WWW_AUTHENTICATE)
                .expectBody().jsonPath("$.status").isEqualTo(401);
    }

    @Test
    void tokenFirmadoConClaveAjenaResponde401ProblemJson() {
        RSAKey otraLlave = MockJwt.generarRsaKey();
        String tokenAjeno = MockJwt.jwt(otraLlave, "p-1", List.of("PLAYER"));

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAjeno)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.status").isEqualTo(401);
    }

    @Test
    void conTokenValidoPasaLaAutorizacion() {
        String token = MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER"));

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().value(status ->
                        assertThat(status).isNotIn(401, 403));
    }

    @Test
    void rutaPublicaAuthGoogleNoPideToken() {
        webTestClient.post().uri("/api/v1/auth/google")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .bodyValue("{\"idToken\":\"dev:p-1@kp.test\"}")
                .exchange()
                .expectStatus().value(status ->
                        assertThat(status).isNotIn(401, 403));
    }

    @Test
    void actuatorHealthEsPublico() {
        webTestClient.get().uri("/actuator/health")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("UP");
    }
}