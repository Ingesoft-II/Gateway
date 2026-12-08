package com.killerprotocol.gateway.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "gateway.rate-limit")
public record RateLimitProperties(
        boolean enabled,
        int solicitudesGeneral,
        int solicitudesAuth,
        Duration ventana,
        List<String> rutasCerradas,
        int maxClaves,
        Duration limpieza) {

    public RateLimitProperties {
        rutasCerradas = rutasCerradas == null ? List.of() : List.copyOf(rutasCerradas);
        ventana = ventana == null ? Duration.ofMinutes(1) : ventana;
        limpieza = limpieza == null ? Duration.ofMinutes(10) : limpieza;
    }
}
