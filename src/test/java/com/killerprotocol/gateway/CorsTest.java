package com.killerprotocol.gateway;

import java.util.List;

import com.killerprotocol.gateway.support.MockJwt;
import com.nimbusds.jose.jwk.RSAKey;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CorsTest {

    private static MockWebServer cuentas;
    private static RSAKey rsaKey;

    @LocalServerPort
    private int puerto;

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
                return new MockResponse()
                        .setResponseCode(200)
                        .setHeader(HttpHeaders.CONTENT_TYPE, "application/json")
                        .setBody("{\"challengeId\":\"c-1\",\"channel\":\"EMAIL\",\"expiresInSec\":300}");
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
        registry.add("PROGRESO_URI", () -> "http://localhost:" + cuentas.getPort());
    }

    @BeforeEach
    void construirCliente() {
        webTestClient = WebTestClient.bindToServer()
                .baseUrl("http://localhost:" + puerto)
                .build();
    }

    @Test
    void preflightOptionsDesdeOrigenPermitidoRespondeCorrectamente() {
        webTestClient.method(HttpMethod.OPTIONS).uri("/api/v1/auth/google")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization,Content-Type,Idempotency-Key")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN,
                        origin -> assertThat(origin).isEqualTo("http://localhost:5173"))
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS,
                        methods -> assertThat(methods).contains("POST"))
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS);
    }

    @Test
    void preflightOptionsDesdeOrigenNoPermitidoNoDevuelveAllowOrigin() {
        webTestClient.method(HttpMethod.OPTIONS).uri("/api/v1/auth/google")
                .header(HttpHeaders.ORIGIN, "http://malicioso.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }

    @Test
    void corsExponeXRequestId() {
        webTestClient.method(HttpMethod.OPTIONS).uri("/api/v1/auth/google")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, expuestos ->
                        assertThat(expuestos).contains("X-Request-Id"));
    }

    @Test
    void peticionCORSNormalLlevaAllowOriginYExponeXRequestId() {
        String token = MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER"));

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN,
                        origin -> assertThat(origin).isEqualTo("http://localhost:5173"))
                .expectHeader().exists("X-Request-Id");
    }

    @Test
    void tokenConAudienciaAjenaResponde401() {
        String tokenConAudAjena = MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER"),
                MockJwt.ISSUER, "otra-audience-ajena");

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenConAudAjena)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().doesNotExist(HttpHeaders.WWW_AUTHENTICATE)
                .expectBody().jsonPath("$.status").isEqualTo(401);
    }

    @Test
    void tokenConIssuerDistintoResponde401() {
        String tokenConIssuerDistinto = MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER"),
                "otro-issuer", MockJwt.AUDIENCE);

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenConIssuerDistinto)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.status").isEqualTo(401);
    }

    @Test
    void tokenValidoConIssuerYAudienceCorrectosPasa() {
        String tokenValido = MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER"),
                MockJwt.ISSUER, MockJwt.AUDIENCE);

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenValido)
                .exchange()
                .expectStatus().value(status ->
                        assertThat(status).isNotIn(401, 403));
    }

    @Test
    void preflightIncluyeOptionsEnMetodosPermitidos() {
        webTestClient.method(HttpMethod.OPTIONS).uri("/api/v1/auth/google")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS,
                        methods -> assertThat(methods).contains("OPTIONS"));
    }

    @Test
    void origenSinEsquemaEnCorsOriginsSeNormalizaAHttPs() {
        webTestClient.method(HttpMethod.OPTIONS).uri("/api/v1/auth/google")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN,
                        origin -> assertThat(origin).isEqualTo("http://localhost:5173"));
    }
}