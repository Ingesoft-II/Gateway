package com.killerprotocol.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class RutasNoListadasTest {

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void rutaDesconocidaResponde404ProblemJson() {
        webTestClient.get().uri("/api/v1/desconocida")
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(404)
                .jsonPath("$.title").isEqualTo("No encontrado")
                .jsonPath("$.instance").isEqualTo("/api/v1/desconocida");
    }

    @Test
    void rutaInternaResponde404ProblemJson() {
        webTestClient.get().uri("/internal/v1/players/p-1/loadout")
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(404);
    }

    @Test
    void actuatorDistintoDeHealthResponde404ProblemJson() {
        webTestClient.get().uri("/actuator/env")
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(404);
    }
}