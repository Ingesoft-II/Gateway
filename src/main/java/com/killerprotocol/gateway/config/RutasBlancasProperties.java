package com.killerprotocol.gateway.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "gateway.whitelist")
public record RutasBlancasProperties(List<String> rutas, List<String> bloqueadas) {

    public RutasBlancasProperties {
        rutas = rutas == null ? List.of() : List.copyOf(rutas);
        bloqueadas = bloqueadas == null ? List.of() : List.copyOf(bloqueadas);
    }
}