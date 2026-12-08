package com.killerprotocol.gateway.config;

import java.util.List;

import com.killerprotocol.gateway.error.ProblemErrorHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
@org.springframework.boot.context.properties.EnableConfigurationProperties(RutasBlancasProperties.class)
@Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE)
public class BlockInternalWebFilter implements WebFilter {

    private static final String INTERNAL_PREFIX = "/internal";
    private static final String ACTUATOR_PREFIX = "/actuator";
    private static final String ACTUATOR_HEALTH = "/actuator/health";

    private final RutasBlancasProperties rutasBlancas;

    public BlockInternalWebFilter(RutasBlancasProperties rutasBlancas) {
        this.rutasBlancas = rutasBlancas;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getURI().getRawPath();

        if (rutaProhibida(path)) {
            return ProblemErrorHandler.escribir(exchange, HttpStatus.NOT_FOUND);
        }
        return chain.filter(exchange);
    }

    private boolean rutaProhibida(String path) {
        if (path == null) {
            return false;
        }
        if (path.startsWith(INTERNAL_PREFIX)) {
            return true;
        }
        if (path.startsWith(ACTUATOR_PREFIX) && !path.startsWith(ACTUATOR_HEALTH)) {
            return true;
        }
        return !rutaPermitida(path);
    }

    private boolean rutaPermitida(String path) {
        List<String> permitidas = rutasBlancas.rutas();
        if (permitidas.isEmpty()) {
            return true;
        }
        for (String patron : permitidas) {
            if (coincide(path, patron)) {
                return true;
            }
        }
        return false;
    }

    private static boolean coincide(String path, String patron) {
        if (patron.endsWith("/**")) {
            String prefijo = patron.substring(0, patron.length() - 3);
            return path.startsWith(prefijo);
        }
        return path.equals(patron);
    }
}