package com.killerprotocol.gateway.filter;

import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

public class RequestIdFilter implements WebFilter {

    public static final String HEADER_REQUEST_ID = "X-Request-Id";

    private static final Pattern VALIDO = Pattern.compile("[A-Za-z0-9-]{1,64}");

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String recibido = exchange.getRequest().getHeaders().getFirst(HEADER_REQUEST_ID);
        String requestId = esValido(recibido) ? recibido : UUID.randomUUID().toString();

        ServerWebExchange conRequestId = exchange.mutate()
                .request(exchange.getRequest().mutate()
                        .header(HEADER_REQUEST_ID, requestId)
                        .build())
                .build();
        conRequestId.getResponse().getHeaders().set(HEADER_REQUEST_ID, requestId);

        return chain.filter(conRequestId);
    }

    private static boolean esValido(String valor) {
        return valor != null && VALIDO.matcher(valor).matches();
    }
}