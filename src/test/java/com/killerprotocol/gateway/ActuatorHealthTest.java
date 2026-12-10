package com.killerprotocol.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class ActuatorHealthTest {

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void actuatorHealthResponde200() {
        webTestClient.get().uri("/actuator/health")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value("Content-Type", contentType -> contentType.contains("json"))
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP");
    }
}