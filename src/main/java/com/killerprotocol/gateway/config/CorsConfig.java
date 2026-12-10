package com.killerprotocol.gateway.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

@Configuration
public class CorsConfig {

    private static final List<String> METODOS = List.of(
            HttpMethod.GET.name(),
            HttpMethod.POST.name(),
            HttpMethod.PUT.name(),
            HttpMethod.PATCH.name(),
            HttpMethod.DELETE.name(),
            HttpMethod.OPTIONS.name());

    private static final List<String> CABECERAS_PERMITIDAS = List.of(
            HttpHeaders.AUTHORIZATION,
            HttpHeaders.CONTENT_TYPE,
            "Idempotency-Key",
            "X-Request-Id");

    private final List<String> origenes;

    public CorsConfig(@Value("${gateway.cors.origenes}") String corsOrigenes) {
        this.origenes = normalizarOrigenes(corsOrigenes);
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();

        config.setAllowedOriginPatterns(origenes);
        config.setAllowedMethods(METODOS);
        config.setAllowedHeaders(CABECERAS_PERMITIDAS);
        config.setExposedHeaders(List.of("X-Request-Id"));
        config.setAllowCredentials(false);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public CorsWebFilter corsWebFilter(CorsConfigurationSource corsConfigurationSource) {
        return new CorsWebFilter(corsConfigurationSource);
    }

    static List<String> normalizarOrigenes(String corsOrigenes) {
        List<String> normalizados = new ArrayList<>();
        for (String crudo : corsOrigenes.split(",")) {
            String origen = crudo.trim();
            if (origen.isEmpty()) {
                continue;
            }
            if (!origen.contains("://")) {
                origen = "http://" + origen;
            }
            if (!normalizados.contains(origen)) {
                normalizados.add(origen);
            }
        }
        return List.copyOf(normalizados);
    }
}