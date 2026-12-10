package com.killerprotocol.gateway.filter;

import java.util.ArrayList;
import java.util.List;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

public class IdentityHeadersFilter implements WebFilter {

    public static final String HEADER_PLAYER_ID = "X-Player-Id";
    public static final String HEADER_PLAYER_ROLES = "X-Player-Roles";
    public static final String HEADER_INTERNAL_TOKEN = "X-Internal-Token";

    private static final List<String> HEADERS_SENSIBLES = List.of(
            HEADER_PLAYER_ID, HEADER_PLAYER_ROLES, HEADER_INTERNAL_TOKEN);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerWebExchange.Builder exchangeBuilder = exchange.mutate();
        var request = exchange.getRequest().mutate();
        eliminarHeadersSensibles(request);

        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .filter(auth -> auth instanceof JwtAuthenticationToken)
                .cast(JwtAuthenticationToken.class)
                .flatMap(jwtAuth -> {
                    String playerId = jwtAuth.getToken().getSubject();
                    List<String> roles = extraerRoles(jwtAuth);

                    request.header(HEADER_PLAYER_ID, playerId);
                    if (!roles.isEmpty()) {
                        request.header(HEADER_PLAYER_ROLES, String.join(",", roles));
                    }
                    return chain.filter(exchangeBuilder.request(request.build()).build());
                })
                .switchIfEmpty(Mono.defer(() -> {
                    return chain.filter(exchangeBuilder.request(request.build()).build());
                }));
    }

    private static void eliminarHeadersSensibles(ServerHttpRequest.Builder request) {
        for (String header : HEADERS_SENSIBLES) {
            request.headers(h -> h.remove(header));
        }
    }

    private static List<String> extraerRoles(JwtAuthenticationToken jwtAuth) {
        Object rolesClaim = jwtAuth.getToken().getClaims().get("roles");
        if (rolesClaim instanceof List<?> lista) {
            List<String> roles = new ArrayList<>(lista.size());
            for (Object item : lista) {
                if (item != null) {
                    roles.add(String.valueOf(item));
                }
            }
            if (!roles.isEmpty()) {
                return roles;
            }
        }
        return jwtAuth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .toList();
    }
}