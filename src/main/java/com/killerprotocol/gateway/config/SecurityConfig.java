package com.killerprotocol.gateway.config;

import com.killerprotocol.gateway.error.ProblemErrorHandler;
import com.killerprotocol.gateway.filter.CubetasTokens;
import com.killerprotocol.gateway.filter.IdentityHeadersFilter;
import com.killerprotocol.gateway.filter.LimiteRutas;
import com.killerprotocol.gateway.filter.RateLimitFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import reactor.core.publisher.Mono;

@Configuration
@EnableWebFluxSecurity
@EnableConfigurationProperties(RateLimitProperties.class)
public class SecurityConfig {

    private static final String[] RUTAS_PUBLICAS = {
            "/api/v1/auth/google",
            "/api/v1/auth/2fa/verify",
            "/api/v1/auth/refresh",
            "/actuator/health",
            "/fallback"
    };

    @Value("${JWKS_URI:http://localhost:8081/.well-known/jwks.json}")
    private String jwksUri;

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http,
                                                         RateLimitProperties rateLimit,
                                                         CubetasTokens cubetas,
                                                         RutasBlancasProperties rutasBlancas) {
        http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(Customizer.withDefaults())
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(problemAuthenticationEntryPoint()))
                .authorizeExchange(exchange -> exchange
                        .pathMatchers(RUTAS_PUBLICAS).permitAll()
                        .anyExchange().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint(problemAuthenticationEntryPoint())
                        .jwt(Customizer.withDefaults()))
                .addFilterAfter(new IdentityHeadersFilter(),
                        SecurityWebFiltersOrder.AUTHORIZATION)
                .addFilterAfter(new RateLimitFilter(rateLimit, cubetas,
                                new LimiteRutas(rateLimit.rutasCerradas()), rutasBlancas),
                        SecurityWebFiltersOrder.AUTHORIZATION);
        return http.build();
    }

    @Bean
    public ReactiveJwtDecoder jwtDecoder() {
        return NimbusReactiveJwtDecoder.withJwkSetUri(jwksUri).build();
    }

    private ServerAuthenticationEntryPoint problemAuthenticationEntryPoint() {
        return (exchange, authException) ->
                ProblemErrorHandler.escribir(exchange, HttpStatus.UNAUTHORIZED)
                        .onErrorResume(error -> Mono.error(authException));
    }
}