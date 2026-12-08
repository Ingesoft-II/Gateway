package com.killerprotocol.gateway.filter;

import java.util.List;

import com.killerprotocol.gateway.config.RutasBlancasProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;

class BlockInternalFilterUnitTest {

    private static final List<String> PERMITIDAS = List.of(
            "/api/v1/auth/google",
            "/api/v1/auth/2fa/verify",
            "/api/v1/auth/refresh",
            "/api/v1/auth/logout",
            "/api/v1/accounts/**",
            "/api/v1/social/**",
            "/api/v1/matchmaking/**",
            "/api/v1/progress/**",
            "/api/v1/shop/**",
            "/api/v1/moderation/**",
            "/actuator/health");
    private static final List<String> BLOQUEADAS = List.of(
            "/internal/**",
            "/api/v1/players/**",
            "/api/v1/servers/**",
            "/.well-known/**",
            "/v3/api-docs/**");

    private final BlockInternalFilter filtro =
            new BlockInternalFilter(new RutasBlancasProperties(PERMITIDAS, BLOQUEADAS));

    @Test
    void bloqueaRutasInternas() {
        assertThat(bloqueada("/internal/v1/x")).isTrue();
        assertThat(bloqueada("/internal")).isTrue();
        assertThat(bloqueada("/internal/v1/players/p-1/loadout")).isTrue();
    }

    @Test
    void bloqueaActuatorSalvoHealth() {
        assertThat(bloqueada("/actuator")).isTrue();
        assertThat(bloqueada("/actuator/env")).isTrue();
        assertThat(bloqueada("/actuator/healthx")).isTrue();
        assertThat(bloqueada("/actuator/health")).isFalse();
        assertThat(bloqueada("/actuator/health/")).isFalse();
    }

    @Test
    void bloqueaTodoLoQueNoEstaEnLaListaBlanca() {
        assertThat(bloqueada("/api/v1/players/p-1/rating")).isTrue();
        assertThat(bloqueada("/api/v1/servers/allocate")).isTrue();
        assertThat(bloqueada("/api/v1/desconocida")).isTrue();
        assertThat(bloqueada("/")).isTrue();
        assertThat(bloqueada("/v3/api-docs")).isTrue();
        assertThat(bloqueada("/.well-known/jwks.json")).isTrue();
    }

    @Test
    void dejaPasarRutasListadas() {
        assertThat(bloqueada("/api/v1/auth/google")).isFalse();
        assertThat(bloqueada("/api/v1/auth/logout")).isFalse();
        assertThat(bloqueada("/api/v1/accounts/me")).isFalse();
        assertThat(bloqueada("/api/v1/accounts")).isFalse();
        assertThat(bloqueada("/api/v1/matchmaking/tickets")).isFalse();
        assertThat(bloqueada("/api/v1/progress/me")).isFalse();
        assertThat(bloqueada("/api/v1/shop/catalog")).isFalse();
        assertThat(bloqueada("/api/v1/moderation/reports")).isFalse();
    }

    @Test
    void normalizaDetallesDeUrlAntesDeComparar() {
        assertThat(bloqueada("/API/V1/AUTH/GOOGLE")).isFalse();
        assertThat(bloqueada("/api/v1//accounts//me/")).isFalse();
        assertThat(bloqueada("/api/v1/accounts/me;x=1")).isFalse();

        assertThat(bloqueada("/API/V1/PLAYERS/P-1/RATING")).isTrue();
        assertThat(bloqueada("//api//v1//players//p-1//rating//")).isTrue();
    }

    @Test
    void bloqueaTravesiaDeDirectoriosYSegmentoActual() {
        assertThat(bloqueada("/api/v1/progress/../players/p-1/rating")).isTrue();
        assertThat(bloqueada("/api/v1/./players/p-1/rating")).isTrue();
    }

    @Test
    void elLimiteDeSegmentoEvitaPrefijosCruzados() {
        assertThat(bloqueada("/api/v1/progressx/me")).isTrue();
        assertThat(bloqueada("/api/v1/shopx/catalog")).isTrue();
        assertThat(bloqueada("/api/v1/accounts")).isFalse();
    }

    @Test
    void listaBlancaVaciaBloqueaTodo() {
        BlockInternalFilter estricto =
                new BlockInternalFilter(new RutasBlancasProperties(List.of(), List.of()));

        assertThat(bloqueada(estricto, "/api/v1/auth/google")).isTrue();
        assertThat(bloqueada(estricto, "/actuator/health")).isTrue();
    }

    @Test
    void respuestaDeBloqueoEsProblemJson404() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/internal/v1/x"));

        filtro.filter(exchange, cadenaNeutra()).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exchange.getResponse().getHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    void dejaPasarRutasListadasSinResponderNada() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/accounts/me"));

        filtro.filter(exchange, cadenaNeutra()).block();

        assertThat(exchange.getResponse().getStatusCode()).isNull();
    }

    @Test
    void normalizarRutaColapsaSegmentosVaciosYMarcaTravesia() {
        assertThat(BlockInternalFilter.normalizarRuta("/api/v1//accounts//me/"))
                .isEqualTo("/api/v1/accounts/me");
        assertThat(BlockInternalFilter.normalizarRuta(null)).isEmpty();
        assertThat(BlockInternalFilter.normalizarRuta("/api/v1/progress/../players")).isNull();
    }

    @Test
    void documentaLasRutasInternasDeclaradas() {
        assertThat(filtro.rutasBloqueadasDeclaradas())
                .contains("/internal/**", "/api/v1/players/**", "/api/v1/servers/**");
    }

    private boolean bloqueada(String uri) {
        return bloqueada(filtro, uri);
    }

    private boolean bloqueada(BlockInternalFilter filtroEvaluar, String uri) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(uri));
        filtroEvaluar.filter(exchange, cadenaNeutra()).block();
        return exchange.getResponse().getStatusCode() == HttpStatus.NOT_FOUND;
    }

    private static WebFilterChain cadenaNeutra() {
        return exchange -> Mono.empty();
    }
}