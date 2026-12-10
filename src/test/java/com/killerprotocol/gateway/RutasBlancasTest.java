package com.killerprotocol.gateway;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionLocator;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class RutasBlancasTest {

    @Autowired
    private RouteDefinitionLocator routeDefinitionLocator;

    @Test
    void estanDefinidasLasRutasDeLaSeccion4() {
        List<RouteDefinition> definiciones = routeDefinitionLocator.getRouteDefinitions()
                .collectList()
                .block();

        Set<String> rutas = definiciones.stream()
                .flatMap(definicion -> definicion.getPredicates().stream())
                .filter(predicado -> "Path".equals(predicado.getName()))
                .flatMap(predicado -> predicado.getArgs().values().stream())
                .flatMap(valor -> Arrays.stream(valor.split(",")))
                .map(String::trim)
                .collect(Collectors.toSet());

        assertThat(rutas).contains(
                "/api/v1/auth/google",
                "/api/v1/auth/2fa/verify",
                "/api/v1/auth/refresh",
                "/api/v1/auth/logout",
                "/api/v1/accounts/**",
                "/api/v1/social/**",
                "/api/v1/matchmaking/**",
                "/api/v1/progress/**",
                "/api/v1/shop/**",
                "/api/v1/moderation/**");

        assertThat(rutas).noneMatch(ruta -> ruta.startsWith("/internal") || ruta.startsWith("/actuator"));
    }
}