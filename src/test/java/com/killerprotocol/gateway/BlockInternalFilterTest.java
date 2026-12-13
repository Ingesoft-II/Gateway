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
class BlockInternalFilterTest {

    private static MockWebServer progreso;
    private static MockWebServer cuentas;
    private static RSAKey rsaKey;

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
                return new MockResponse().setResponseCode(204);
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
    void rutaInternaResponde404ProblemJson() {
        webTestClient.get().uri("/internal/v1/x")
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(404)
                .jsonPath("$.instance").isEqualTo("/internal/v1/x");
    }

    @Test
    void actuatorDistintoDeHealthResponde404ProblemJson() {
        webTestClient.get().uri("/actuator/env")
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.status").isEqualTo(404);
    }

    @Test
    void endpointInternoDeMatchmakingResponde404ProblemJson() {
        webTestClient.get().uri("/api/v1/players/p-1/rating")
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(404)
                .jsonPath("$.instance").isEqualTo("/api/v1/players/p-1/rating");
    }

    @Test
    void rutaFueraDeListaBlancaResponde404AntesDeAutenticarYLlevaRequestId() {
        webTestClient.get().uri("/api/v1/desconocida")
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists("X-Request-Id")
                .expectBody().jsonPath("$.status").isEqualTo(404);
    }

    @Test
    void rutaListadaNoSeBloqueaYLlegaAlDestino() {
        ultimaPeticionProgreso.set(null);

        webTestClient.get().uri("/api/v1/progress/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + MockJwt.jwt(rsaKey, "p-1", List.of("PLAYER")))
                .exchange()
                .expectStatus().isOk();

        assertThat(ultimaPeticionProgreso.get()).isNotNull();
        assertThat(ultimaPeticionProgreso.get().getPath()).isEqualTo("/api/v1/progress/me");
    }

    @Test
    void detallesDeUrlNoSorteanLaListaBlanca() {
        espera404("/API/V1/PLAYERS/P-1/RATING");
        espera404("//api//v1//players//p-1//rating//");
        espera404("/api/v1/players/p-1/rating?x=1");
        espera404("/api/v1/progressx/me");
        espera404("/actuator/healthx");
        espera404("/actuator");
    }

    @Test
    void requestTargetConDetallesDeUrlNoLlegaAlDestino() {
        ultimaPeticionProgreso.set(null);

        espera400SinLlegarAlDestino("/api/v1/players/p-1/rating;x=1");
        espera400SinLlegarAlDestino("/api/v1/progress/../players/p-1/rating");
        espera400SinLlegarAlDestino("/api/v1/./players/p-1/rating");
    }

    private void espera404(String uri) {
        webTestClient.get().uri(uri)
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.status").isEqualTo(404);
    }

    private void espera400SinLlegarAlDestino(String uri) {
        webTestClient.get().uri(uri)
                .exchange()
                .expectStatus().isBadRequest();

        assertThat(ultimaPeticionProgreso.get())
                .as("La petición con detalles de url no debe alcanzar al destino")
                .isNull();
    }
}