package com.killerprotocol.gateway.filter;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

import com.killerprotocol.gateway.config.ResilienciaProperties;
import com.killerprotocol.gateway.error.ProblemErrorHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

public class TimeoutFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(TimeoutFilter.class);

    private final Duration timeout;

    public TimeoutFilter(ResilienciaProperties propiedades) {
        this.timeout = propiedades.timeout();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        return chain.filter(exchange)
                .timeout(timeout)
                .onErrorResume(TimeoutException.class, error -> {
                    log.warn("Tiempo de espera agotado hacia el destino: {} {}",
                            exchange.getRequest().getMethod(),
                            exchange.getRequest().getURI().getPath());
                    return ProblemErrorHandler.escribir(exchange, HttpStatus.GATEWAY_TIMEOUT);
                });
    }
}