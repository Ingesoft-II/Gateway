package com.killerprotocol.gateway.config;

import com.killerprotocol.gateway.error.ProblemErrorHandler;
import com.killerprotocol.gateway.filter.BlockInternalFilter;
import com.killerprotocol.gateway.filter.CubetasTokens;
import com.killerprotocol.gateway.filter.IdentityHeadersFilter;
import com.killerprotocol.gateway.filter.LimiteRutas;
import com.killerprotocol.gateway.filter.RateLimitFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.web.cors.reactive.CorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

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

    @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri:killer-cuentas}")
    private String issuerUri;

    @Value("${spring.security.oauth2.resourceserver.jwt.audiences:killer-api}")
    private String audiences;

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http,
                                                         RateLimitProperties rateLimit,
                                                         CubetasTokens cubetas,
                                                         RutasBlancasProperties rutasBlancas,
                                                         CorsConfigurationSource corsConfigurationSource) {
        http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(problemAuthenticationEntryPoint())
                        .accessDeniedHandler(problemAccessDeniedHandler()))
                .authorizeExchange(exchange -> exchange
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .pathMatchers(RUTAS_PUBLICAS).permitAll()
                        .anyExchange().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint(problemAuthenticationEntryPoint())
                        .jwt(Customizer.withDefaults()))
                .addFilterBefore(new BlockInternalFilter(rutasBlancas),
                        SecurityWebFiltersOrder.AUTHENTICATION)
                .addFilterAfter(new IdentityHeadersFilter(),
                        SecurityWebFiltersOrder.AUTHORIZATION)
                .addFilterAfter(new RateLimitFilter(rateLimit, cubetas,
                                new LimiteRutas(rateLimit.rutasCerradas()), rutasBlancas),
                        SecurityWebFiltersOrder.AUTHORIZATION);
        return http.build();
    }

    @Bean
    public ReactiveJwtDecoder jwtDecoder() {
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withJwkSetUri(jwksUri).build();

        JwtIssuerValidator issuerValidator = new JwtIssuerValidator(issuerUri);
        JwtAudienceValidator audienceValidator = new JwtAudienceValidator(audiences);

        OAuth2TokenValidator<Jwt> combinedValidator = new DelegatingOAuth2TokenValidator(
                JwtValidators.createDefault(),
                issuerValidator,
                audienceValidator
        );

        decoder.setJwtValidator(combinedValidator);
        return decoder;
    }

    private static class DelegatingOAuth2TokenValidator implements OAuth2TokenValidator<Jwt> {
        private final List<OAuth2TokenValidator<Jwt>> validators;

        DelegatingOAuth2TokenValidator(OAuth2TokenValidator<Jwt>... validators) {
            this.validators = Arrays.asList(validators);
        }

        @Override
        public OAuth2TokenValidatorResult validate(Jwt token) {
            OAuth2TokenValidatorResult result = OAuth2TokenValidatorResult.success();
            for (OAuth2TokenValidator<Jwt> validator : validators) {
                OAuth2TokenValidatorResult validationResult = validator.validate(token);
                if (!validationResult.getErrors().isEmpty()) {
                    return validationResult;
                }
            }
            return result;
        }
    }

    private ServerAuthenticationEntryPoint problemAuthenticationEntryPoint() {
        return (exchange, authException) -> ProblemErrorHandler.escribir(exchange, HttpStatus.UNAUTHORIZED);
    }

    private org.springframework.security.web.server.authorization.ServerAccessDeniedHandler problemAccessDeniedHandler() {
        return (exchange, deniedException) -> ProblemErrorHandler.escribir(exchange, HttpStatus.FORBIDDEN);
    }
}